package io.wid.dearby.adaptor.geocoding

import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientException
import org.springframework.web.util.UriBuilder
import tools.jackson.core.JacksonException
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

// 행정안전부 도로명주소 개발자센터(business.juso.go.kr)의 검색 API(addrLinkApi)와 좌표제공 API(addrCoordApi). 승인키는 API마다 따로다.
// 검색은 도로명 · 지번 · 건물명을 받고 좌표를 주지 않는다. 좌표는 검색 결과의 행정구역코드 · 도로명코드 · 건물번호로 좌표제공 API에서
// UTM-K(건물 출입구)로 받아 WGS84로 바꾼다(UtmK). 응답이 오류 코드면 검색어 탓(결과 없음)과 키 · 서버 탓(JusoFailedException)을 나눈다
internal class JusoClient(private val http: RestClient, private val properties: PlaceProperties) {

    private val json = JsonMapper.builder().build()

    // 검색 결과(전체 개수와 이 쪽의 주소). 키가 없으면 부르지 않는다(부르는 쪽이 확인)
    fun search(keyword: String, size: Int): JusoResult {
        val key = properties.jusoSearch ?: throw JusoFailedException("no search key")
        val cleaned = keyword.replace(FORBIDDEN, " ").trim()
        if (cleaned.length < MIN_KEYWORD_LENGTH) return JusoResult(0, emptyList())
        val results = call("/addrlink/addrLinkApi.do") {
            it.queryParam("confmKey", key)
                .queryParam("currentPage", 1)
                .queryParam("countPerPage", size)
                .queryParam("keyword", cleaned)
                .queryParam("resultType", "json")
        } ?: return JusoResult(0, emptyList())
        val items = results.path("juso").toList().mapNotNull(::addressOf)
        return JusoResult(results.path("common").path("totalCount").asString("0").toIntOrNull() ?: items.size, items)
    }

    // 그 주소 건물 출입구의 WGS84 (위도, 경도). 좌표 키가 없거나 좌표가 없으면 null
    fun coordinates(address: JusoAddress): Pair<Double, Double>? {
        val key = properties.jusoCoord ?: return null
        val results = call("/addrlink/addrCoordApi.do") {
            it.queryParam("confmKey", key)
                .queryParam("admCd", address.admCd)
                .queryParam("rnMgtSn", address.rnMgtSn)
                .queryParam("udrtYn", address.udrtYn)
                .queryParam("buldMnnm", address.buldMnnm)
                .queryParam("buldSlno", address.buldSlno)
                .queryParam("resultType", "json")
        } ?: return null
        val first = results.path("juso").firstOrNull() ?: return null
        val x = first.path("entX").asString("").toDoubleOrNull() ?: return null
        val y = first.path("entY").asString("").toDoubleOrNull() ?: return null
        return UtmK.toWgs84(x, y)
    }

    // results 노드. 검색어 탓의 오류 코드면 null(결과 없음), 키 · 서버 탓이면 JusoFailedException
    private fun call(path: String, params: (UriBuilder) -> UriBuilder): JsonNode? {
        val body = try {
            http.get().uri(properties.jusoBaseUrl + path) { params(it).build() }.retrieve().body(String::class.java)
        } catch (e: RestClientException) {
            throw JusoFailedException("request failed: ${e.javaClass.simpleName}", e)
        } ?: throw JusoFailedException("empty body")
        val results = try {
            json.readTree(body).path("results")
        } catch (e: JacksonException) {
            throw JusoFailedException("unreadable body", e)
        }
        val code = results.path("common").path("errorCode").asString("")
        return when {
            code == OK -> results
            code in QUERY_ERRORS -> null
            else -> throw JusoFailedException("error $code ${results.path("common").path("errorMessage").asString("")}")
        }
    }

    private fun addressOf(node: JsonNode): JusoAddress? {
        fun text(name: String) = node.path(name).asString("").trim().ifEmpty { null }
        return JusoAddress(
            road = text("roadAddrPart1") ?: text("roadAddr") ?: return null,
            jibun = text("jibunAddr"),
            building = text("bdNm"),
            admCd = text("admCd").orEmpty(),
            rnMgtSn = text("rnMgtSn").orEmpty(),
            udrtYn = text("udrtYn") ?: "0",
            buldMnnm = text("buldMnnm").orEmpty(),
            buldSlno = text("buldSlno") ?: "0",
        )
    }

    private companion object {
        const val OK = "0"
        const val MIN_KEYWORD_LENGTH = 2

        // 검색어 탓의 오류: 검색어 없음 · 상세히 · 두 글자 이상 · 특수문자 · 너무 김 · 쓸 수 없는 낱말 · 검색 범위 초과
        val QUERY_ERRORS = setOf("E0005", "E0006", "E0008", "E0009", "E0010", "E0011", "E0012", "E0013", "E0015")

        // 검색 API가 받지 않는 특수문자(SQL 예약 문자 등). 빈칸으로 바꾼다
        val FORBIDDEN = Regex("[%=<>\\[\\]'\";\\\\]")
    }
}

// 검색 결과 주소 하나. road는 참고항목(괄호의 동 이름) 없는 도로명주소, building은 건물명. 나머지는 좌표제공 API에 넘기는 칸이다
internal data class JusoAddress(
    val road: String,
    val jibun: String?,
    val building: String?,
    val admCd: String,
    val rnMgtSn: String,
    val udrtYn: String,
    val buldMnnm: String,
    val buldSlno: String,
)

internal data class JusoResult(val totalCount: Int, val items: List<JusoAddress>)

internal class JusoFailedException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)
