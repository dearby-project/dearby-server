package io.wid.dearby.domain.organization

// 주소의 지역(#212): "시도 약칭 + 시군구"(서울 중랑구 · 경기 수원시 장안구 · 전남광주 북구), 세종은 "세종"만. 같은 이름의 학교를
// 가르려고 응답할 때 계산하고 저장하지 않는다(docs/api/organization.md "지역"). 첫 낱말이 아래 표의 시도 표기가 아니면(외국 주소 · 시군구부터
// 쓴 주소 · 붙여 쓴 주소) 모른다(null). 시도 다음 낱말이 시 · 군 · 구로 끝나면 시군구이고, 시 다음이 구로 끝나면 일반구까지 붙인다.
// 행정구역이 바뀌면 표를 고친다: 2026-11-12 데이터에 강원도 · 강원특별자치도, 전라북도 · 전북특별자치도, 광주광역시 · 전라남도 ·
// 전남광주통합특별시가 섞여 있어 새 이름의 약칭으로 모은다(같은 곳이 두 지역으로 보이지 않게). "광주시"는 경기도 광주시와 헷갈려 넣지 않았다
object Regions {

    private val ABBREVIATIONS: Map<String, String> = mapOf(
        "서울" to "서울특별시 서울시 서울",
        "부산" to "부산광역시 부산시 부산",
        "대구" to "대구광역시 대구시 대구",
        "인천" to "인천광역시 인천시 인천",
        "대전" to "대전광역시 대전시 대전",
        "울산" to "울산광역시 울산시 울산",
        "세종" to "세종특별자치시 세종시 세종",
        "전남광주" to "전남광주통합특별시 광주광역시 광주 전라남도 전남",
        "경기" to "경기도 경기",
        "강원" to "강원특별자치도 강원도 강원",
        "충북" to "충청북도 충북",
        "충남" to "충청남도 충남",
        "전북" to "전북특별자치도 전라북도 전라특별자치도 전북",
        "경북" to "경상북도 경북",
        "경남" to "경상남도 경남",
        "제주" to "제주특별자치도 제주도 제주",
    ).flatMap { (abbreviation, names) -> names.split(' ').map { it to abbreviation } }.toMap()

    private const val SEJONG = "세종"
    private val LEADING_NOTE = Regex("^\\([^)]*\\)\\s*") // "(본교) 서울특별시 …"
    private val WHITESPACE = Regex("\\s+")

    fun of(address: String?): String? {
        val words = address?.replace(LEADING_NOTE, "")?.trim()?.split(WHITESPACE) ?: return null
        val province = ABBREVIATIONS[words.first()] ?: return null
        if (province == SEJONG) return province
        val city = words.getOrNull(1)?.takeIf { it.endsWith('시') || it.endsWith('군') || it.endsWith('구') }
        val district = words.getOrNull(2)?.takeIf { city?.endsWith('시') == true && it.endsWith('구') }
        return listOfNotNull(province, city, district).joinToString(" ")
    }
}
