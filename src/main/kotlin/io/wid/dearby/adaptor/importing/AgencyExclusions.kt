package io.wid.dearby.adaptor.importing

import java.text.Normalizer

// 행정표준코드에서 폐지 · 학교로 거른 뒤의 행 하나(OrganizationSources.agencyRows). depth는 원본 차수(gap_no), fullName은 위 기관 이름까지 붙은
// 이름이라 로그에만 쓴다. 넣을 행(AgencyRows.kept)의 parentCode는 직위를 건너뛴 상위다(시도교육청은 시도, OrganizationSources.underProvinces)
data class AgencyRow(
    val code: String,
    val name: String,
    val fullName: String,
    val depth: Int,
    val parentCode: String?,
    val source: Map<String, String>,
)

// 넣을 행과 이번 규칙으로 뺀 행(이유와 함께). 정리 모드는 뺀 행을 지운다
class AgencyRows(val kept: List<AgencyRow>, val excluded: List<Pair<AgencyRow, AgencyExclusions.Reason>>)

// 정부기관에서 조직이 아닌 행을 뺀다(#216, docs/api/organization.md "가져오기"). 2026-11-12 사용자 결정: 직위는 조직이 아니라 모두 빼고(직급은 따로 둔다),
// 직위 아래의 실제 단위(실 · 과 · 팀 · 단 · 담당관 등)는 가장 가까운 직위가 아닌 상위로 올려 잇는다(국세청 차장 › 국세외수입징수기획과 → 국세청 › …).
// 끝난 기구 · 직렬 이름 행(제외 코드)과 학교 출처와 겹치는 기관도 빼고, 그 아래도 함께 뺀다. 가져오기(agencies)는 이 행을 넣지 않고, 정리 모드
// (README "정부기관 정리")는 같은 원본 · 같은 규칙으로 이미 들어간 것을 지운다. 차수는 직위를 건너뛴 상위 연결로 센다. 위 기관부터 보려고 원본 차수 순으로
// 본다(원본에 상위 연결이 도는 행이 있어 거슬러 오르지 않는다)
object AgencyExclusions {

    // 판정 순서: 위 기관 제외 → 제외 코드 → 학교 겹침 → 직위
    enum class Reason { UNDER_EXCLUDED, EXCLUDED_CODE, SCHOOL_DUPLICATE, POSITION }

    // 본 행의 결과. depth는 직위를 건너뛴 차수(직위는 그 자리에 조직이 있었다면의 차수), linkedTo는 직위 아래 행을 올려 이을 상위
    private sealed interface Outcome
    private data class Kept(val depth: Int) : Outcome
    private data class Position(val linkedTo: String?, val depth: Int) : Outcome
    private data class Excluded(val depth: Int) : Outcome

    // rows는 원본 전체(기관장 행을 찾는다), candidates는 폐지 · 학교로 거른 행(모든 차수)이다. schoolCodes는 이미 들어간 학교의 NEIS 학교코드,
    // schoolNames는 가져온 확인된 학교 본체 이름(DB에서 읽는다. 그래서 정부기관은 universities · schools 뒤에 가져온다)
    fun split(
        rows: List<Map<String, String>>,
        candidates: List<AgencyRow>,
        maxDepth: Int,
        schoolCodes: Set<String>,
        schoolNames: Set<String>,
    ): AgencyRows {
        val c = ImportColumns.Agency
        // 폐지되지 않은 기관장 행이 아래에 있는 기관. 분류가 기관장으로 잘못 적힌 실제 기관(국회 국회기록원 › 국회기록원장)을 직위에서 뺀다
        val institutions = rows.filter { it.first(c.STATUS) != c.CLOSED && it.first(c.MIDDLE_TYPE) == HEAD }
            .mapNotNullTo(HashSet()) { row -> row.first(c.PARENT_CODE)?.takeIf { it != row.first(c.CODE) } }
        val outcomes = HashMap<String, Outcome>()
        val kept = mutableListOf<AgencyRow>()
        val excluded = mutableListOf<Pair<AgencyRow, Reason>>()
        candidates.sortedBy { it.depth }.forEach { row ->
            // 위 기관이 폐지 · 학교 · 차수로 빠졌으면(위 기관 차수가 같거나 더 깊게 적힌 행도) 지금까지처럼 넣지 않는다(정리 대상도 아니다).
            // 최상위 직위 아래도 올려 이을 곳이 없어 넣지 않는다(2026-11-12 원본에는 없다)
            val above = row.parentCode?.let { outcomes[it] ?: return@forEach }
            if (above is Position && above.linkedTo == null) return@forEach
            val depth = depthUnder(above)
            if (depth > maxDepth) return@forEach
            val reason = reasonOf(row, above, institutions, schoolCodes, schoolNames)
            val linkedTo = if (above is Position) above.linkedTo else row.parentCode
            outcomes[row.code] = when (reason) {
                null -> Kept(depth).also { kept += row.copy(parentCode = linkedTo) }
                Reason.POSITION -> Position(linkedTo, depth)
                else -> Excluded(depth)
            }
            if (reason != null) excluded += row to reason
        }
        return AgencyRows(kept, excluded)
    }

    // 직위 아래 행은 직위 자리의 차수를 이어받는다(직위를 건너뛰고 센다)
    private fun depthUnder(above: Outcome?): Int = when (above) {
        null -> 1
        is Position -> above.depth
        is Kept -> above.depth + 1
        is Excluded -> above.depth + 1
    }

    private fun reasonOf(
        row: AgencyRow,
        above: Outcome?,
        institutions: Set<String>,
        schoolCodes: Set<String>,
        schoolNames: Set<String>,
    ): Reason? = when {
        above is Excluded -> Reason.UNDER_EXCLUDED

        row.code in EXCLUDED_CODES -> Reason.EXCLUDED_CODE

        // 코드는 NEIS 학교코드로만 견준다. 교육부 학교코드 0000001~0000005는 대통령 · 국무총리 · 입법부 · 사법부 · 시도 기관코드와 값이 같다
        row.code in schoolCodes || Normalizer.normalize(row.name, Normalizer.Form.NFC) in schoolNames ->
            Reason.SCHOOL_DUPLICATE

        isPosition(row) && row.code !in institutions -> Reason.POSITION

        else -> null
    }

    // 직위: 원본 분류가 중분류 기관장 · 위원이나 소분류 부기관장이거나 이름 끝이 직위다. 이름은 분류가 비었거나(국가보훈부 · 헌법조직 · 부교육감 3곳)
    // 위 기관 분류를 그대로 달았거나(인천 보좌관 · 수석) 계급(차관(급) · 실장(급))이나 단위(단(보조))만 적힌 직위를 잡는다
    private fun isPosition(row: AgencyRow): Boolean {
        val c = ImportColumns.Agency
        return row.source.first(c.MIDDLE_TYPE) in POSITION_MIDDLE_TYPES ||
            row.source.first(c.SMALL_TYPE) == DEPUTY_HEAD ||
            POSITION_NAME.containsMatchIn(row.name)
    }

    // 한시 기구(활동이 끝났거나 끝나는데 원본에 사용으로 남았다, 아래도 함께 빠진다): 1790634 2022 대통령직인수위원회 · 1813265 제20대대통령취임행사위원회 ·
    // 9300314 세종특별자치시교육감직인수위원회(교육감 아래에서 올려 이으면 새로 들어온다) · 8000330 충청북도 · 8750729 경상북도 교육감직인수위원회 ·
    // 6310753 울산광역시 · 5690499 세종특별자치시 · 6271647 대구광역시 시장직인수위원회. 실제 단위가 아닌 행: 1282003 공소청 검사(직렬 이름),
    // 1342095 교육부 국립각급학교 · 1342107 공립각급학교(학교를 묶은 자리)
    private val EXCLUDED_CODES = setOf(
        "1790634", "1813265", "9300314", "8000330", "8750729", "6310753", "5690499", "6271647",
        "1282003", "1342095", "1342107",
    )
    private const val HEAD = "기관장"
    private val POSITION_MIDDLE_TYPES = setOf(HEAD, "위원")
    private const val DEPUTY_HEAD = "부기관장"

    // 끝의 숫자는 상임위원2 · 장관정책보좌관3 같은 번호다. 차장 앞 "주"는 공영주차장(사업소)을 피한다. …본부장 · …단장 · …실장처럼 단위를 대신하는
    // 장 행도 직위로 본다(사용자 결정). 대변인 · 감사관 · 감찰관 · 감독관 · 기획조정관 같은 보좌기관과 특별검사는 넣지 않았다.
    // 직위 아래로 올려 잇는 범위까지 원본으로 확인했고(차수 2) max-depth를 올리면 다시 본다
    private val POSITION_NAME = Regex(
        "(?:장관|차관|차관보|감찰관보|청장|(?<!주)차장|총장|처장|교육감|위원장|상임위원|보좌관|비서관|실장|부시장|부지사|수석|대사|당선인|" +
            "본부장|단장|특보|관장)\\d*$",
    )
}
