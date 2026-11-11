package io.wid.dearby.adaptor.logo

import io.wid.dearby.application.organization.logo.FoundLogo
import io.wid.dearby.application.organization.logo.LogoFindResult
import io.wid.dearby.application.organization.logo.LogoMethod
import io.wid.dearby.application.organization.logo.LogoOutcome
import io.wid.dearby.application.organization.logo.LogoShape
import io.wid.dearby.application.organization.logo.LogoTarget
import io.wid.dearby.application.organization.required.LogoFinder
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.slf4j.LoggerFactory
import tools.jackson.databind.json.JsonMapper
import java.io.ByteArrayInputStream
import java.io.IOException
import java.net.URI
import java.util.concurrent.ConcurrentHashMap

// 조직 홈페이지에서 로고 찾기(#176, docs/api/organization.md "로고 자동 받기"). 후보 순서(사용자 결정):
// 1 상징 · CI 쪽(첫 화면에서 글자가 학교상징 · 교표 · 심볼 · CI · 브랜드 등인 링크 하나를 같은 사이트 안에서 따라간 쪽)의 교표 · 심볼 · 로고 이미지,
// 2 머리 로고(header · nav · banner · logo 류 안의 img 가운데 alt · class · id · 파일 이름에 logo · 로고 · 조직 이름이 든 것),
// 3 웹 앱 manifest의 192px 이상 아이콘, apple-touch-icon(180px 이상). favicon(rel=icon · /favicon.ico)은 저화질이라 쓰지 않는다.
// 같은 차례 안에서는 SVG를 앞에 둔다. 정사각이면 아이콘, 가로로 길면 가로 로고로 쓰고(ImageInspector) 모양마다 처음 맞는 것을 쓴다.
// 홈페이지는 같은 사이트(그 도메인이나 그 하위 호스트)에서만 읽고, 다른 도메인으로 옮겨졌으면 멈춘다(MOVED). 이미지는 CDN 호스트도 받되 그 호스트의
// robots를 본다. 사이트마다 요청은 MAX_REQUESTS번까지다
class WebsiteLogoFinder(private val http: SafeHttp, private val agent: String) : LogoFinder {

    private val log = LoggerFactory.getLogger(javaClass)
    private val robots = ConcurrentHashMap<String, Robots>()
    private val jsonMapper = JsonMapper.builder().build()

    private class Candidate(val url: URI, val method: LogoMethod, val minSize: Int? = null)

    private inner class Visit(val target: LogoTarget) {
        var requests = 0

        fun get(url: URI, maxBytes: Int, accept: String): SafeHttp.Response? {
            if (requests >= MAX_REQUESTS || !robotsFor(url).allows(pathOf(url))) return null
            requests++
            return http.get(url, maxBytes, accept).takeIf { it.status == OK }
        }
    }

    override fun find(target: LogoTarget): LogoFindResult = try {
        search(Visit(target))
    } catch (e: IOException) {
        log.info("Logo fetch {}: {}", target.homepageDomain, e.message)
        LogoFindResult(
            if (e is SafeHttp.Blocked &&
                "robots" in e.message.orEmpty()
            ) {
                LogoOutcome.ROBOTS
            } else {
                LogoOutcome.ERROR
            },
        )
    }

    private fun search(visit: Visit): LogoFindResult {
        val domain = visit.target.homepageDomain
        val home = URI("https://$domain/")
        if (!robotsFor(home).allows("/")) return LogoFindResult(LogoOutcome.ROBOTS)
        val page = visit.get(home, HTML_MAX, HTML) ?: return LogoFindResult(LogoOutcome.ERROR)
        if (!sameSite(page.url.host, domain)) return LogoFindResult(LogoOutcome.MOVED)
        val document = parse(page)
        val candidates = symbolCandidates(visit, document, domain) + headerCandidates(document, visit.target.name) +
            iconCandidates(visit, document)
        return pick(visit, candidates.distinctBy { it.url })
    }

    // 후보를 차례로 받아 모양마다 처음 맞는 것을 쓴다(둘 다 찾으면 멈춘다)
    private fun pick(visit: Visit, candidates: List<Candidate>): LogoFindResult {
        val found = mutableMapOf<LogoShape, FoundLogo>()
        candidates.asSequence()
            .takeWhile { found.size < LogoShape.entries.size }
            .mapNotNull { fetchImage(visit, it) }
            .forEach { found.putIfAbsent(it.shape, it) }
        val outcome = if (found.isEmpty()) LogoOutcome.NONE else LogoOutcome.FOUND
        return LogoFindResult(outcome, found[LogoShape.ICON], found[LogoShape.WIDE])
    }

    // 1: 상징 · CI 쪽 링크 하나를 따라가 교표 · 심볼 · 로고 이미지를 모은다
    private fun symbolCandidates(visit: Visit, document: Document, domain: String): List<Candidate> {
        val link = document.select("a[href]").firstOrNull { anchor ->
            val text = anchor.text().trim().lowercase()
            text.isNotEmpty() && text.length <= LINK_TEXT_MAX && SYMBOL_LINKS.any { it in text }
        }?.absUrl("href")?.let(::uriOrNull)?.takeIf { sameSite(it.host, domain) } ?: return emptyList()
        val page = visit.get(link, HTML_MAX, HTML) ?: return emptyList()
        return images(parse(page).select("img")) { element ->
            listOf(element.attr("alt"), element.attr("src"), element.className()).any { text ->
                SYMBOL_IMAGES.any { it in text.lowercase() }
            }
        }.map { Candidate(it, LogoMethod.CI_PAGE) }
    }

    // 2: 머리 로고
    private fun headerCandidates(document: Document, name: String): List<Candidate> {
        val scope = document.select("header, nav, [role=banner], #header, .header, [class*=logo], [id*=logo]")
        val keys = LOGO_WORDS + name.lowercase()
        return images(scope.select("img")) { element ->
            listOf(
                element.attr("alt"),
                element.className(),
                element.id(),
                element.attr("src"),
                element.parent()?.className().orEmpty(),
            )
                .any { text -> keys.any { it in text.lowercase() } }
        }.map { Candidate(it, LogoMethod.HEADER) }
    }

    // 3: manifest 아이콘(192 이상, 큰 것부터)과 apple-touch-icon(180 이상)
    private fun iconCandidates(visit: Visit, document: Document): List<Candidate> {
        val manifest = document.selectFirst("link[rel~=(?i)manifest][href]")?.absUrl("href")?.let(::uriOrNull)
            ?.let { url ->
                visit.get(url, MANIFEST_MAX, "application/manifest+json, application/json")?.let { url to it }
            }
            ?.let { (url, response) -> manifestIcons(url, response.body) }.orEmpty()
        val touch = document.select("link[rel~=(?i)apple-touch-icon(-precomposed)?][href]")
            .sortedByDescending { sizeOf(it.attr("sizes")) ?: 0 }
            .mapNotNull { element ->
                element.absUrl("href").let(::uriOrNull)?.let { Candidate(it, LogoMethod.APPLE_TOUCH, TOUCH_MIN) }
            }
        return manifest + touch
    }

    private fun manifestIcons(base: URI, body: ByteArray): List<Candidate> = try {
        jsonMapper.readTree(body)["icons"]?.values().orEmpty()
            .mapNotNull { icon ->
                val size = icon["sizes"]?.asString()?.split(' ')?.mapNotNull(::sizeOf)?.maxOrNull() ?: 0
                val src = icon["src"]?.asString() ?: return@mapNotNull null
                if (size < MANIFEST_MIN && icon["type"]?.asString() != "image/svg+xml") return@mapNotNull null
                size to base.resolve(src.trim())
            }
            .sortedByDescending { it.first }
            .map { Candidate(it.second, LogoMethod.MANIFEST, MANIFEST_MIN) }
    } catch (_: Exception) {
        emptyList()
    }

    // 이미지를 받아 검사한다. 비트맵 아이콘은 그 후보의 최소 크기(manifest 192 · apple-touch 180)도 본다
    private fun fetchImage(visit: Visit, candidate: Candidate): FoundLogo? {
        val response = try {
            visit.get(candidate.url, IMAGE_MAX, IMAGES)
        } catch (e: IOException) {
            log.info("Logo image {}: {}", candidate.url, e.message)
            null
        } ?: return null
        val image = ImageInspector.inspect(response.body) ?: return null
        val shape = ImageInspector.shapeOf(image) ?: return null
        if (!image.vector && candidate.minSize != null &&
            minOf(image.width, image.height) < candidate.minSize
        ) {
            return null
        }
        return FoundLogo(
            shape,
            response.body,
            image.contentType,
            image.extension,
            response.url.toString(),
            candidate.method,
        )
    }

    // img의 주소(src · data-src · srcset의 가장 큰 것)를 SVG 먼저 모은다
    private fun images(elements: List<Element>, accept: (Element) -> Boolean): List<URI> = elements.filter(accept)
        .mapNotNull { element ->
            val srcset = element.attr("abs:srcset").split(',').map {
                it.trim().substringBefore(' ')
            }.lastOrNull { it.isNotEmpty() }
            listOf(element.absUrl("src"), element.absUrl("data-src"), srcset.orEmpty()).firstOrNull { it.isNotBlank() }
                ?.let(::uriOrNull)
        }
        .sortedByDescending { it.path.orEmpty().lowercase().endsWith(".svg") }

    private fun robotsFor(url: URI): Robots = robots.computeIfAbsent(url.host.lowercase()) { host ->
        try {
            val response = http.get(URI("https://$host/robots.txt"), ROBOTS_MAX, "text/plain")
            when (response.status) {
                OK -> Robots.parse(String(response.body, Charsets.UTF_8), agent).also { parsed ->
                    parsed.crawlDelaySeconds?.let { http.delay(host, it) }
                }

                in CLIENT_ERRORS -> Robots.ALLOW_ALL

                else -> Robots.DENY_ALL
            }
        } catch (e: IOException) {
            log.info("Logo robots {}: {}", host, e.message)
            Robots.DENY_ALL
        }
    }

    private fun parse(response: SafeHttp.Response): Document =
        Jsoup.parse(ByteArrayInputStream(response.body), null, response.url.toString())

    private fun sameSite(host: String?, domain: String) = host != null && (
        host == domain || host.endsWith(".$domain") ||
            domain.endsWith(".$host")
        )

    private fun pathOf(url: URI) = url.rawPath.ifEmpty { "/" } + url.rawQuery?.let { "?$it" }.orEmpty()

    private fun uriOrNull(text: String): URI? = runCatching { URI(text.trim()) }.getOrNull()
        ?.takeIf { it.scheme in listOf("http", "https") && it.host != null }

    private fun sizeOf(text: String): Int? = text.lowercase().split('x').takeIf {
        it.size == 2
    }?.mapNotNull(String::toIntOrNull)
        ?.takeIf { it.size == 2 }?.min()

    private companion object {
        const val OK = 200
        val CLIENT_ERRORS = 400..499
        const val MAX_REQUESTS = 10
        const val HTML_MAX = 2 * 1024 * 1024
        const val MANIFEST_MAX = 256 * 1024
        const val IMAGE_MAX = 2 * 1024 * 1024
        const val ROBOTS_MAX = 512 * 1024
        const val MANIFEST_MIN = 192
        const val TOUCH_MIN = 180
        const val LINK_TEXT_MAX = 20
        const val HTML = "text/html,application/xhtml+xml"
        const val IMAGES = "image/svg+xml,image/png,image/webp,image/jpeg"
        val SYMBOL_LINKS = listOf(
            "학교상징", "학교 상징", "상징", "교표", "심볼", "엠블럼", "ui", "ci", "bi", "브랜드", "로고", "미디어 키트", "press kit", "media kit",
        )
        val SYMBOL_IMAGES = listOf("교표", "심볼", "상징", "emblem", "symbol", "logo", "로고", "ci", "bi")
        val LOGO_WORDS = listOf("logo", "로고")
    }
}
