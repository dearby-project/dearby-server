package io.wid.dearby.adaptor.importing

// 일하는 곳이 아닌 펀드 · 특수목적회사를 이름으로 가린다(가져오기에서 뺀다). 상장사(OpenDART)와 공정위 소속회사에는 사모투자합자회사 ·
// 유동화전문회사 · 리츠 · PFV 같은 껍데기 회사가 섞여 있다. 업종 코드(induty_code)는 신탁업(한국토지신탁 같은 실제 회사)과 집합투자업이
// 한 코드(642)에 섞이고 공정위 응답에는 업종 칸이 없어 쓰지 않는다. 이름은 회사 형태를 뗀 표시 이름(companyName)을 받는다
object FundOrganizations {

    private const val NUMBER = "(?:\\d+|[일이삼사오육칠팔구십]+)"

    private val KEYWORDS = listOf(
        "사모투자", "사모부동산", "일반사모", "사모주식", "투자조합", "유동화전문", "부동산투자회사", "부동산공모투자", "투융자회사",
        "피에프브이", "PFV", "선박투자", "프로젝트금융", "프로젝트투자금융", "투자목적회사", "문화산업전문회사", "기업인수목적",
    )

    // 리츠는 끝말일 때만(리츠운용은 자산운용사, 리츠칼튼은 호텔). 회차 · 차수 이름(제3호, 1호, 제삼차)과 스팩(기업인수목적 이름)도 끝말로 본다
    private val PATTERNS = listOf(
        Regex("사모.*(?:투자|펀드)"),
        Regex("리츠$"),
        Regex("제$NUMBER(?:호(?:의$NUMBER)?|차)$"),
        Regex("\\d호$"),
        Regex("스팩(?:\\d+호)?$|\\d+호스팩$"),
    )

    fun matches(displayName: String): Boolean {
        val name = displayName.filterNot(Char::isWhitespace)
        return KEYWORDS.any { name.contains(it, ignoreCase = true) } || PATTERNS.any { it.containsMatchIn(name) }
    }
}
