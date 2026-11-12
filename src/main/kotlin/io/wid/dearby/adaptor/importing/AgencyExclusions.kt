package io.wid.dearby.adaptor.importing

import java.text.Normalizer

// 행정표준코드에서 차수 · 폐지 · 학교로 거른 뒤의 행 하나(OrganizationSources.agencyRows). fullName은 위 기관 이름까지 붙은 이름이라 로그에만 쓴다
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

// 정부기관에서 조직이 아닌 행을 뺀다(#216, docs/api/organization.md "가져오기"). 2026-11-12 사용자 결정으로 직위 행, 활동이 끝났는데 원본에 사용으로
// 남은 기구, 학교 출처와 겹치는 기관을 뺀다. 가져오기(agencies)는 이 행을 넣지 않고, 정리 모드(README "정부기관 정리")는 같은 원본 · 같은 규칙으로
// 이미 들어간 것을 지운다. 위 기관이 빠지면 그 아래도 뺀다. 위 기관부터 보려고 차수 순으로 본다(원본에 상위 연결이 도는 행이 있어 거슬러 오르지 않는다)
object AgencyExclusions {

    // 판정 순서: 위 기관 제외 → 제외 코드 → 학교 겹침 → 직위
    enum class Reason { UNDER_EXCLUDED, EXCLUDED_CODE, SCHOOL_DUPLICATE, POSITION }

    // rows는 원본 전체(직위 아래 하위 행을 찾는다), candidates는 차수 · 폐지 · 학교로 거른 행이다. schoolCodes는 이미 들어간 학교의 NEIS 학교코드,
    // schoolNames는 확인된 학교 본체 이름(DB에서 읽는다. 그래서 정부기관은 universities · schools 뒤에 가져온다)
    fun split(
        rows: List<Map<String, String>>,
        candidates: List<AgencyRow>,
        schoolCodes: Set<String>,
        schoolNames: Set<String>,
    ): AgencyRows {
        val c = ImportColumns.Agency
        val parents = rows.filter { it.first(c.STATUS) != c.CLOSED }
            .mapNotNullTo(HashSet()) { row -> row.first(c.PARENT_CODE)?.takeIf { it != row.first(c.CODE) } }
        val outcomes = HashMap<String, Reason?>()
        val kept = mutableListOf<AgencyRow>()
        val excluded = mutableListOf<Pair<AgencyRow, Reason>>()
        candidates.sortedBy { it.depth }.forEach { row ->
            val parent = row.parentCode
            // 위 기관이 폐지 · 차수 · 학교로 빠졌으면 지금까지처럼 넣지 않는다(정리 대상도 아니다). 위 기관의 차수가 같거나 더 깊게 적힌 행도
            // 여기서 빠진다(2026-11-12 원본의 차수 2 이하에는 없다)
            if (parent != null && parent !in outcomes) return@forEach
            val reason = when {
                parent != null && outcomes[parent] != null -> Reason.UNDER_EXCLUDED

                row.code in EXCLUDED_CODES -> Reason.EXCLUDED_CODE

                // 코드는 NEIS 학교코드로만 견준다. 교육부 학교코드 0000001~0000005는 대통령 · 국무총리 · 입법부 · 사법부 · 시도 기관코드와 값이 같다
                row.code in schoolCodes || Normalizer.normalize(row.name, Normalizer.Form.NFC) in schoolNames ->
                    Reason.SCHOOL_DUPLICATE

                isPosition(row) && row.code !in parents -> Reason.POSITION

                else -> null
            }
            outcomes[row.code] = reason
            if (reason == null) kept += row else excluded += row to reason
        }
        return AgencyRows(kept, excluded)
    }

    // 직위: 원본 분류가 중분류 기관장 · 위원이나 소분류 부기관장이거나 이름 끝이 직위다. 이름은 분류가 비었거나(국가보훈부 · 헌법조직 · 부교육감 3곳)
    // 위 기관 분류를 그대로 달았거나(인천 보좌관 · 수석) 계급(차관(급) · 실장(급))만 적힌 직위를 잡는다. 원본에 폐지되지 않은 하위 행이 달린 직위
    // (대통령비서실 총무비서관 · 국무총리비서실장 · 국무조정실 차장 등)는 남긴다(사용자 결정). 분류가 기관장으로 잘못 적힌 국회기록원도 이것으로 남는다
    private fun isPosition(row: AgencyRow): Boolean {
        val c = ImportColumns.Agency
        return row.source.first(c.MIDDLE_TYPE) in POSITION_MIDDLE_TYPES ||
            row.source.first(c.SMALL_TYPE) == DEPUTY_HEAD ||
            POSITION_NAME.containsMatchIn(row.name)
    }

    // 2022 대통령직인수위원회. 활동이 끝났는데 원본에 사용으로 남아 있다. 아래 24행도 함께 빠진다
    private val EXCLUDED_CODES = setOf("1790634")
    private val POSITION_MIDDLE_TYPES = setOf("기관장", "위원")
    private const val DEPUTY_HEAD = "부기관장"

    // 끝의 숫자는 상임위원2 · 장관정책보좌관3 같은 번호다. 차장 앞 "주"는 공영주차장(차수 3 아래 사업소)을 피한다. 대변인 · 감사관 · 감찰관 ·
    // 기획조정관 같은 보좌기관과 …본부장 · …단장(원본에 본부 · 단 행이 따로 없다)은 부서로 보고 넣지 않았다. 차수 2까지 원본으로 확인했고 max-depth를 올리면 다시 본다
    private val POSITION_NAME = Regex(
        "(?:장관|차관|차관보|감찰관보|청장|(?<!주)차장|총장|처장|교육감|위원장|상임위원|보좌관|비서관|실장|부시장|부지사|수석|대사|당선인)\\d*$",
    )
}
