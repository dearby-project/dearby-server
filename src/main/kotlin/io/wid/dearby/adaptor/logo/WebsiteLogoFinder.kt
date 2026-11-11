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
// robots를 본다(리다이렉트로 옮겨 간 곳도). 사이트마다 요청은 리다이렉트를 세어 MAX_REQUESTS번까지다(robots.txt 받기는 호스트마다 한 번이라 따로).
// https로 연결하지 못하면 http로 한 번 더 해 본다(인증서가 어긋난 학교 · 기관 사이트가 있다). 예외를 던지지 않고 결과로 돌려준다
class WebsiteLogoFinder(private val http: SafeHttp, private val agent: String) : LogoFinder {

    private val log = LoggerFactory.getLogger(javaClass)
    private val robots = ConcurrentHashMap<String, Robots>()
    private val jsonMapper = JsonMapper.builder().build()

    private class Candidate(val url: URI, val method: LogoMethod, val minSize: Int? = null)

    private class Denied(message: String) : IOException(message)

    private inner class Visit(val target: LogoTarget) {
        var requests = 0

        // 200이 아니면 null. 요청 수를 넘거나 robots가 막으면 Denied
        fun get(url: URI, maxBytes: Int, accept: String): SafeHttp.Response? = http.get(url, maxBytes, accept) { hop ->
            if (requests >= MAX_REQUESTS) throw Denied("Request budget")
            if (!robotsFor(hop).allows(pathOf(hop))) throw Denied("robots: $hop")
            requests++
        }.takeIf { it.status == OK }

        fun getOrNull(url: URI, maxBytes: Int, accept: String): SafeHttp.Response? = try {
            get(url, maxBytes, accept)
        } catch (e: IOException) {
            log.info("Logo fetch {}: {}", url, e.message)
            null
        }
    }

    @Suppress("TooGenericExceptionCaught") // 한 사이트의 어떤 실패(잘못된 HTML · 주소, 깊은 SVG 등)도 실행 전체를 멈추지 않게
    override fun find(target: LogoTarget): LogoFindResult = try {
        search(Visit(target))
    } catch (e: Denied) {
        log.info("Logo fetch {}: {}", target.homepageDomain, e.message)
        LogoFindResult(LogoOutcome.ROBOTS)
    } catch (e: Exception) {
        log.info("Logo fetch {}: {} {}", target.homepageDomain, e.javaClass.simpleName, e.message)
        LogoFindResult(LogoOutcome.ERROR)
    } catch (e: StackOverflowError) {
        log.info("Logo fetch {}: {}", target.homepageDomain, e.javaClass.simpleName)
        LogoFindResult(LogoOutcome.ERROR)
    }

    private fun search(visit: Visit): LogoFindResult {
        val domain = visit.target.homepageDomain
        val page = homepage(visit, domain) ?: return LogoFindResult(LogoOutcome.ERROR)
        if (!sameSite(page.url.host, domain)) return LogoFindResult(LogoOutcome.MOVED)
        val document = parse(page)
        val candidates = sequence {
            yieldAll(symbolCandidates(visit, document, domain))
            yieldAll(headerCandidates(document, visit.target.name))
            yieldAll(iconCandidates(visit, document))
        }
        return pick(visit, candidates.distinctBy { it.url })
    }

    // https 첫 화면, 연결하지 못하면(robots 막기 · 크기 넘침은 빼고) http
    private fun homepage(visit: Visit, domain: String): SafeHttp.Response? = try {
        visit.get(URI("https://$domain/"), HTML_MAX, HTML)
    } catch (e: Denied) {
        throw e
    } catch (e: SafeHttp.Blocked) {
        throw e
    } catch (e: IOException) {
        log.info("Logo fetch https://{}/: {}, trying http", domain, e.javaClass.simpleName)
        visit.get(URI("http://$domain/"), HTML_MAX, HTML)
    }

    // 후보를 차례로 받아 모양마다 처음 맞는 것을 쓴다(둘 다 찾으면 멈춘다. 뒤 후보의 manifest는 그때까지 받지 않는다)
    private fun pick(visit: Visit, candidates: Sequence<Candidate>): LogoFindResult {
        val found = mutableMapOf<LogoShape, FoundLogo>()
        candidates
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
            text.isNotEmpty() && text.length <= LINK_TEXT_MAX && SYMBOL_LINKS.containsMatchIn(text)
        }?.absUrl("href")?.let(::uriOrNull)?.takeIf { sameSite(it.host, domain) } ?: return emptyList()
        val page = visit.getOrNull(link, HTML_MAX, HTML) ?: return emptyList()
        return images(parse(page).select("img")) { element ->
            listOf(element.attr("alt"), element.attr("src"), element.className()).any { text ->
                SYMBOL_IMAGES.containsMatchIn(text.lowercase())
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
                visit.getOrNull(url, MANIFEST_MAX, "application/manifest+json, application/json")?.let { url to it }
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
        val response = visit.getOrNull(candidate.url, IMAGE_MAX, IMAGES) ?: return null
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

    // img의 주소를 SVG 먼저 모은다: 늦게 불러오는 data-src, srcset의 마지막(대개 가장 큰 것), src 순(src는 자리표시 그림일 수 있다)
    private fun images(elements: List<Element>, accept: (Element) -> Boolean): List<URI> = elements.filter(accept)
        .mapNotNull { element ->
            val srcset = element.attr("abs:srcset").split(',').map {
                it.trim().substringBefore(' ')
            }.lastOrNull { it.isNotEmpty() }
            listOf(element.absUrl("data-src"), srcset.orEmpty(), element.absUrl("src")).firstOrNull { it.isNotBlank() }
                ?.let(::uriOrNull)
        }
        .sortedByDescending { it.path.orEmpty().lowercase().endsWith(".svg") }

    // 호스트마다 한 번 받는다: https, 연결하지 못하면 http. 4xx면 모두 허용, 5xx면 모두 막기, 둘 다 연결하지 못하면 IOException(그 사이트는 ERROR)
    private fun robotsFor(url: URI): Robots {
        val host = url.host.lowercase()
        robots[host]?.let { return it }
        val response = try {
            http.get(URI("https://$host/robots.txt"), ROBOTS_MAX, "text/plain")
        } catch (e: SafeHttp.Blocked) {
            throw e
        } catch (_: IOException) {
            http.get(URI("http://$host/robots.txt"), ROBOTS_MAX, "text/plain")
        }
        val parsed = when (response.status) {
            OK -> Robots.parse(String(response.body, Charsets.UTF_8), agent).also { result ->
                result.crawlDelaySeconds?.let { http.delay(host, it) }
            }

            in CLIENT_ERRORS -> Robots.ALLOW_ALL

            else -> Robots.DENY_ALL
        }
        robots[host] = parsed
        return parsed
    }

    private fun parse(response: SafeHttp.Response): Document =
        Jsoup.parse(ByteArrayInputStream(response.body), null, response.url.toString())

    // 그 도메인이나 그 하위 호스트(www. 붙고 떼고는 같은 사이트)
    private fun sameSite(host: String?, domain: String): Boolean {
        val base = domain.removePrefix("www.")
        return host != null && (host == base || host.endsWith(".$base"))
    }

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

        // 영문 짧은 낱말(ui · ci · bi)은 다른 낱말 안에서 잡히지 않게(guide · science · mobile) 앞뒤가 영문자가 아닐 때만
        val SYMBOL_LINKS =
            Regex("학교\\s?상징|상징|교표|심볼|엠블럼|브랜드|로고|미디어\\s?키트|press kit|media kit|(?<![a-z])(ui|ci|bi)(?![a-z])")
        val SYMBOL_IMAGES = Regex("교표|심볼|상징|로고|emblem|symbol|logo|(?<![a-z])(ci|bi)(?![a-z])")
        val LOGO_WORDS = listOf("logo", "로고")
    }
}
