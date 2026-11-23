package io.wid.dearby.domain.region

import java.text.Normalizer

// 지역: 시도 약칭과 시군구(세종 · 시군구를 못 읽은 주소는 시도만)
data class Region(val province: String, val city: String?) {
    // 응답 · 목록 조건(region)의 글자: "충북 청주시", 시도만이면 "충북"
    val label: String get() = listOfNotNull(province, city).joinToString(" ")
}

// 주소의 지역(#212): "시도 약칭 + 시군구"(서울 중랑구 · 경기 수원시 · 전남광주 북구), 세종은 "세종"만. 같은 이름의 학교를
// 가르려고 응답할 때 계산한다(docs/api/organization.md "지역"). 첫 낱말이 아래 표의 시도 표기가 아니면(외국 주소 · 시군구부터
// 쓴 주소 · 붙여 쓴 주소) 모른다(null). 시도 다음 낱말이 시 · 군 · 구로 끝나면 시군구이고 아니면 시도만이다. 일반구(수원시 장안구)는 붙이지 않는다:
// 원본 주소에 일반구를 적은 곳과 안 적은 곳이 섞여 같은 시가 두 꼴로 보이고, 시군구까지만으로도 같은 이름의 학교가 모두 갈린다.
// 행정구역이 바뀌면 표를 고친다: 2026-11-12 데이터에 강원도 · 강원특별자치도, 전라북도 · 전북특별자치도, 광주광역시 · 전라남도 ·
// 전남광주통합특별시가 섞여 있어 새 이름의 약칭으로 모은다(같은 곳이 두 지역으로 보이지 않게). "광주시"는 경기도 광주시와 헷갈려 넣지 않았다.
// 검색 · 목록 조건(#228)은 저장한 지역(organizations.region_province · region_city, forSearch)을 본다. 표나 규칙을 고치면
// 저장한 지역을 다시 채우는 마이그레이션을 더한다(OrganizationRegionFill과 같은 일).
// 조직과 활동 장소(#106, codeOfPlace)가 함께 쓴다. 시도 약칭이 지역 API의 시 · 도 코드다(docs/api/region-field.md)
object Regions {

    // 시도 약칭과 주소의 시도 표기. 적은 순서가 지역 목록의 순서다(#106, 시안 ⑦-RL). 시안은 광주와 전남을 따로 17개로 셌고
    // 여기서는 둘을 전남광주로 모았으므로 16개이고 시안의 광주 자리에 둔다
    private val NAMES: Map<String, String> = mapOf(
        "서울" to "서울특별시 서울시 서울",
        "경기" to "경기도 경기",
        "인천" to "인천광역시 인천시 인천",
        "부산" to "부산광역시 부산시 부산",
        "대구" to "대구광역시 대구시 대구",
        "전남광주" to "전남광주통합특별시 광주광역시 광주 전라남도 전남",
        "대전" to "대전광역시 대전시 대전",
        "울산" to "울산광역시 울산시 울산",
        "세종" to "세종특별자치시 세종시 세종",
        "강원" to "강원특별자치도 강원도 강원",
        "충북" to "충청북도 충북",
        "충남" to "충청남도 충남",
        "전북" to "전북특별자치도 전라북도 전라특별자치도 전북",
        "경북" to "경상북도 경북",
        "경남" to "경상남도 경남",
        "제주" to "제주특별자치도 제주도 제주",
    )

    // 시 · 도 코드(약칭 그대로)와 지역 목록의 순서
    val CODES: List<String> = NAMES.keys.toList()

    private val ABBREVIATIONS: Map<String, String> =
        NAMES.flatMap { (abbreviation, names) -> names.split(' ').map { it to abbreviation } }.toMap()

    // 검색어 낱말과 목록 조건이 받는 시도 표기: 주소의 표기에 약칭 자체를 더한다(전남광주는 주소에 쓰지 않아 위 표에 없다)
    private val PROVINCES = ABBREVIATIONS + ABBREVIATIONS.values.associateWith { it }

    private const val SEJONG = "세종"
    private const val MIN_NAME_PREFIX_LENGTH = 3
    private val CITY_SUFFIXES = listOf("시", "군", "구")
    private val LEADING_NOTE = Regex("^\\([^)]*\\)\\s*") // "(본교) 서울특별시 …"
    private val WHITESPACE = Regex("\\s+")

    // 정부기관 이름 앞의 시도 표기(#228): 세 글자 이상만 본다(충청북도교육청 · 서울시립과학관 · 제주도서관). 두 글자 약칭은
    // 대구경북경제자유구역청처럼 여러 시도를 묶은 이름에도 붙어 있어 보지 않는다
    private val NAME_PREFIXES = ABBREVIATIONS.keys.filter { it.length >= MIN_NAME_PREFIX_LENGTH }

    fun of(address: String?): Region? {
        val words = address?.replace(LEADING_NOTE, "")?.trim()?.split(WHITESPACE) ?: return null
        val province = ABBREVIATIONS[words.first()] ?: return null
        if (province == SEJONG) return Region(province, null)
        val city = words.getOrNull(1)?.takeIf { word -> CITY_SUFFIXES.any(word::endsWith) }
        return Region(province, city)
    }

    // 도로명에서 읽고, 못 읽으면 지번에서 읽는다
    fun of(road: String?, lot: String?): Region? = of(road) ?: of(lot)

    // 활동 장소의 시 · 도 코드(#106): 주소 · 짧은 꼴 · 이름 차례로 첫 낱말(앞의 괄호 메모는 지운다)이 시도 표기(약칭 "전남광주" 포함)인
    // 첫 것. 모두 못 읽으면 null이다("온라인", 시도 없이 쓴 "성남 분당구"). 장소의 기본값이고 저장소 · 채우기 마이그레이션도 같은 값을 쓴다
    fun codeOfPlace(address: String?, short: String?, name: String?): String? =
        regionOfPlace(address, short, name)?.province

    // 활동 장소의 지역(지역 색인, 2026-11-23): codeOfPlace가 시 · 도를 읽은 칸에서 둘째 낱말이 시 · 군 · 구로 끝나면 그 시 · 군 · 구까지
    // ("서울특별시 관악구 …" → 서울 관악구, 짧은 꼴 "전남광주 북구" → 전남광주 북구). 세종은 시 · 도만, 둘째 낱말이 시 · 군 · 구가 아니면
    // 시 · 도만이다("경기 판교 캠퍼스" → 경기). 시 · 도를 읽은 칸의 시 · 군 · 구만 쓴다(다른 칸의 것과 섞지 않는다)
    fun regionOfPlace(address: String?, short: String?, name: String?): Region? =
        listOfNotNull(address, short, name).firstNotNullOfOrNull { text ->
            val words = text.replace(LEADING_NOTE, "").trim().split(WHITESPACE)
            provinceOf(words.first())?.let { province ->
                val city = words.getOrNull(1)?.takeIf { province != SEJONG && CITY_SUFFIXES.any(it::endsWith) }
                Region(province, city)
            }
        }

    // 시 · 군 · 구가 없는 시 · 도(세종)인지. 정규화가 시 · 군 · 구를 찾으러 바깥 API를 부르지 않게 한다
    fun hasCities(province: String): Boolean = province != SEJONG

    // 검색 · 목록 조건이 보는 지역(#228): 주소의 지역이고, 주소가 없는 정부기관은 이름 앞의 시도 표기로 시도만(충청북도교육청 → 충북).
    // 정부기관은 원본에 주소가 없다. 응답의 region은 주소의 지역 그대로다(이름에서 읽은 시도는 싣지 않는다).
    // 저장 칸의 값이고 저장소와 채우기 마이그레이션이 원본 값으로 부른다(도메인 객체를 만들지 않아 검증 오류로 멈추지 않는다)
    fun forSearch(name: String, government: Boolean, road: String?, lot: String?): Region? = when {
        road != null || lot != null -> of(road, lot)
        government -> NAME_PREFIXES.firstOrNull(name::startsWith)?.let { Region(ABBREVIATIONS.getValue(it), null) }
        else -> null
    }

    // 검색어 낱말이 시도 표기(정식 이름 · 약칭 · 옛 이름)면 그 약칭
    fun provinceOf(word: String): String? = PROVINCES[word]

    // 검색어 낱말이 시군구라면 될 수 있는 이름: 그대로와 시 · 군 · 구를 붙인 것("청주" → 청주시 · 청주군 · 청주구).
    // 한 글자는 보지 않는다("중"이 중구가 되지 않게). 실제 시군구인지는 저장한 지역에서 찾는다
    fun cityCandidates(word: String): List<String> =
        if (word.length < 2) emptyList() else listOf(word) + CITY_SUFFIXES.map { word + it }

    // 목록 조건 region의 값: 응답 region의 글자("충북" · "충북 청주시"). 시도는 표의 어느 표기든 받아 약칭으로 맞춘다.
    // 낱말이 셋 이상이거나 시도가 표에 없으면 null
    fun parse(value: String): Region? {
        val words = Normalizer.normalize(value, Normalizer.Form.NFC).trim().split(WHITESPACE)
        if (words.size > 2) return null
        val province = PROVINCES[words.first()] ?: return null
        return Region(province, words.getOrNull(1))
    }
}
