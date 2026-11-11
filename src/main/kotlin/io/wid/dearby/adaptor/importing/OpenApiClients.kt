package io.wid.dearby.adaptor.importing

import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientException
import org.springframework.web.client.RestClientResponseException
import java.io.ByteArrayInputStream
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.time.Instant
import java.util.zip.ZipInputStream
import javax.xml.stream.XMLInputFactory
import javax.xml.stream.XMLStreamConstants

// 가져오기의 바깥 호출(#176): NEIS 학교기본정보와 OpenDART(고유번호 · 기업개황). 파일을 주지 않았을 때만 부르고 키는 환경 변수로 받는다
// (NEIS_API_KEY · OPENDART_API_KEY, 비밀이라 로그에 남기지 않는다). OpenDART 인증키는 약관상 제3자에게 쓰게 하지 않는다.
// 이 코드는 바깥 호출 없이 만들어 실제 응답으로 돌려 보지 않았다(PR 본문 "실제 데이터로 돌리기")
@Component
class OpenApiClients(
    restClientBuilder: RestClient.Builder,
    @param:Value("\${NEIS_API_KEY:}") private val neisApiKey: String,
    @param:Value("\${OPENDART_API_KEY:}") private val openDartApiKey: String,
) {

    private val log = LoggerFactory.getLogger(javaClass)
    private val restClient = restClientBuilder.build()

    // NEIS 학교기본정보 전부(쪽마다 1000개, 빈 쪽 · INFO-200(자료 없음)에서 멈춘다)
    fun neisSchools(): List<Map<String, String>> {
        require(neisApiKey.isNotBlank()) { "NEIS_API_KEY or dearby.import.file is required for schools" }
        val rows = mutableListOf<Map<String, String>>()
        var page = 0
        do {
            page++
            val pageRows = neisPage(page)
            rows += pageRows
        } while (pageRows.size == NEIS_PAGE)
        log.info("Import schools: fetched {} NEIS rows in {} pages", rows.size, page)
        return rows
    }

    // NEIS 한 쪽. 키 오류 · 트래픽 초과도 HTTP 200에 RESULT 코드로 온다: INFO-000(정상)이면 행, INFO-200(자료 없음)이면 빈 목록,
    // 그 밖이면 멈춘다
    private fun neisPage(page: Int): List<Map<String, String>> {
        val body = fetch(
            "NEIS",
            "https://open.neis.go.kr/hub/schoolInfo?KEY={key}&Type=json&pIndex={page}&pSize={size}",
            String::class.java,
            neisApiKey,
            page,
            NEIS_PAGE,
        ).orEmpty()
        return when (val code = RecordFiles.tree(body).findValue("RESULT")?.get("CODE")?.asString()) {
            "INFO-000" -> RecordFiles.json(body)
            "INFO-200" -> emptyList()
            else -> error("NEIS result $code on page $page")
        }
    }

    // 상장사(종목 코드가 있는 고유번호)의 기업개황. corpCodeFile은 corpCode.xml 응답(ZIP) 또는 그 안의 XML,
    // companiesDir은 기업개황 JSON을 corp_code.json으로 두는 폴더다: 있으면 읽고, 없으면 API로 받아 거기 저장한다(하루 한도를 넘겨도
    // 다음 날 이어 받게, 받은 지 30일이 지난 것은 다시 받는다). 요청 제한 초과(status 020, 개발 가이드는 "일반적으로 20,000건 이상"이라고만 적었다)면 받은 데까지만 쓴다
    fun dartCompanies(corpCodeFile: String?, companiesDir: String?): List<Map<String, String>> {
        val listed = listedCorpCodes(corpCodeFile?.let { Files.readAllBytes(Path.of(it)) } ?: downloadCorpCodes())
        check(listed.isNotEmpty()) { "No listed corp codes in corpCode.xml (an error response?)" }
        log.info("Import companies: {} listed corp codes", listed.size)
        val dir = companiesDir?.let(Path::of)?.also(Files::createDirectories)
        val companies = mutableListOf<Map<String, String>>()
        var fetched = 0
        for (corpCode in listed) {
            val cached = dir?.resolve("$corpCode.json")?.takeIf(::fresh)
            val text = cached?.let(Files::readString) ?: run {
                requireKey()
                fetched++
                fetch(
                    "OpenDART company",
                    "https://opendart.fss.or.kr/api/company.json?crtfc_key={key}&corp_code={code}",
                    String::class.java,
                    openDartApiKey,
                    corpCode,
                ).orEmpty()
            }
            // 기업개황 응답에는 corp_code가 없다(요청 인자에만 있다)
            val json = flat(text) + (ImportColumns.DartCompany.CORP_CODE to corpCode)
            when (json[ImportColumns.DartCompany.STATUS]) {
                "000" -> {
                    companies += json
                    if (cached == null) dir?.resolve("$corpCode.json")?.let { Files.writeString(it, text) }
                }

                "020" -> {
                    log.warn("Import companies: OpenDART daily limit reached after {} calls", fetched)
                    break
                }

                "013" -> log.warn("Import companies: {} has no company data", corpCode)

                // 키 · IP 문제(010 · 011 · 012 · 901 등)는 회사마다 같으므로 바로 멈춘다
                else -> error("OpenDART status ${json[ImportColumns.DartCompany.STATUS]} for $corpCode")
            }
        }
        log.info("Import companies: {} companies ({} fetched from OpenDART)", companies.size, fetched)
        return companies
    }

    private fun downloadCorpCodes(): ByteArray {
        requireKey()
        return fetch(
            "OpenDART corpCode",
            "https://opendart.fss.or.kr/api/corpCode.xml?crtfc_key={key}",
            ByteArray::class.java,
            openDartApiKey,
        ) ?: error("Empty corpCode.xml response")
    }

    // ZIP이면 안의 첫 파일(CORPCODE.xml)을 읽는다
    private fun listedCorpCodes(bytes: ByteArray): List<String> {
        val zipped = bytes.size > 2 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()
        val xml = if (zipped) {
            ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
                checkNotNull(zip.nextEntry) { "Empty corpCode zip" }
                zip.readBytes()
            }
        } else {
            bytes
        }
        return corpCodeRows(xml).filter { it.getValue("stock_code").isNotEmpty() }.map { it.getValue("corp_code") }
    }

    // <list>마다 corp_code와 stock_code(상장사만 종목 코드가 있다). 외부 엔티티는 읽지 않는다
    private fun corpCodeRows(xml: ByteArray): List<Map<String, String>> {
        val reader = XMLInputFactory.newFactory().apply {
            setProperty(XMLInputFactory.SUPPORT_DTD, false)
            setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false)
        }.createXMLStreamReader(ByteArrayInputStream(xml))
        val rows = mutableListOf<Map<String, String>>()
        var row = mutableMapOf<String, String>()
        var element: String? = null
        while (reader.hasNext()) {
            when (reader.next()) {
                XMLStreamConstants.START_ELEMENT -> element = reader.localName.also {
                    if (it == "list") row = mutableMapOf("corp_code" to "", "stock_code" to "")
                }

                XMLStreamConstants.CHARACTERS ->
                    element?.takeIf { it in row }?.let { row[it] = row.getValue(it) + reader.text.trim() }

                XMLStreamConstants.END_ELEMENT -> {
                    if (reader.localName == "list" && row["corp_code"].orEmpty().isNotEmpty()) rows += row
                    element = null
                }
            }
        }
        return rows
    }

    // 기업개황 응답은 평평한 객체 하나다
    private fun flat(text: String): Map<String, String> = RecordFiles.flat(RecordFiles.tree(text))

    // 키가 주소에 들어가므로 RestClient 예외(메시지에 주소 전체가 든다)를 상태만 담은 예외로 바꾼다
    @Suppress("SwallowedException") // 원래 예외를 남기면 키가 로그에 찍힌다
    private fun <T : Any> fetch(name: String, uri: String, type: Class<T>, vararg variables: Any): T? = try {
        restClient.get().uri(uri, *variables).retrieve().body(type)
    } catch (e: RestClientResponseException) {
        error("$name request failed: HTTP ${e.statusCode.value()}")
    } catch (e: RestClientException) {
        error("$name request failed: ${e.javaClass.simpleName}")
    }

    // 받은 지 CACHE_DAYS일이 지난 기업개황은 다시 받는다(시장 이동 · 주소 · 홈페이지가 바뀐다)
    private fun fresh(path: Path) = Files.exists(path) &&
        Files.getLastModifiedTime(path).toInstant().isAfter(Instant.now().minus(Duration.ofDays(CACHE_DAYS)))

    private fun requireKey() = require(openDartApiKey.isNotBlank()) {
        "OPENDART_API_KEY is required to fetch from OpenDART (or pass dearby.import.file and dearby.import.companies-dir)"
    }

    private companion object {
        const val NEIS_PAGE = 1000
        const val CACHE_DAYS = 30L
    }
}
