package io.wid.dearby.adaptor.logo

import io.wid.dearby.application.organization.logo.LogoShape
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayInputStream
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory

// 받은 이미지 검사(#176 로고 자동 받기). 비트맵(PNG · JPEG · WebP)은 풀지 않고 머리에서 크기만 읽는다(큰 그림을 메모리에 풀지 않게).
// SVG는 고치지 않고 위험한 것이 있으면 버린다: script · foreignObject · iframe · embed · object · animate · set, 처리 지시문, on으로 시작하는
// 속성, javascript: 주소, #(같은 문서) · data:image/(png · jpeg · webp · gif)가 아닌 href, url( · @import · 이스케이프를 쓰는 style. 모양은 가로세로비로 정한다: 0.8~1.25면 정사각 아이콘
// (비트맵은 짧은 변 180px 이상), 1.4 이상이면 가로 로고(비트맵은 높이 40px · 너비 160px 이상), 그 사이와 작은 것은 버린다. SVG는 크기 제한이 없다
@Suppress("MagicNumber") // 이미지 형식의 머리 바이트 위치와 표지 값이다
object ImageInspector {

    class Image(
        val contentType: String,
        val extension: String,
        val width: Double,
        val height: Double,
        val vector: Boolean,
    )

    fun inspect(bytes: ByteArray): Image? = when {
        startsWith(bytes, PNG) -> png(bytes)
        startsWith(bytes, JPEG) -> jpeg(bytes)
        bytes.size > WEBP_HEADER && String(bytes, 0, 4) == "RIFF" && String(bytes, 8, 4) == "WEBP" -> webp(bytes)
        looksLikeSvg(bytes) -> svg(bytes)
        else -> null
    }

    fun shapeOf(image: Image): LogoShape? {
        val ratio = image.width / image.height
        val bigIcon = image.vector || minOf(image.width, image.height) >= ICON_MIN
        val bigWide = image.vector || (image.height >= WIDE_MIN_HEIGHT && image.width >= WIDE_MIN_WIDTH)
        return when {
            ratio in SQUARE && bigIcon -> LogoShape.ICON
            ratio >= WIDE_RATIO && bigWide -> LogoShape.WIDE
            else -> null
        }
    }

    private fun png(bytes: ByteArray): Image? {
        if (bytes.size < PNG_HEADER) return null
        return Image("image/png", "png", int32(bytes, 16).toDouble(), int32(bytes, 20).toDouble(), false)
    }

    // SOF 표지(C0~CF, C4 · C8 · CC 빼고)에서 높이 · 너비를 읽는다
    private fun jpeg(bytes: ByteArray): Image? {
        var index = 2
        var image: Image? = null
        while (image == null && index + 9 < bytes.size && bytes[index].toInt() and 0xFF == 0xFF) {
            val marker = bytes[index + 1].toInt() and 0xFF
            if (marker in 0xC0..0xCF && marker !in listOf(0xC4, 0xC8, 0xCC)) {
                image =
                    Image(
                        "image/jpeg",
                        "jpg",
                        int16(bytes, index + 7).toDouble(),
                        int16(bytes, index + 5).toDouble(),
                        false,
                    )
            }
            index += 2 + int16(bytes, index + 2)
        }
        return image
    }

    private fun webp(bytes: ByteArray): Image? {
        val (width, height) = when (String(bytes, 12, 4)) {
            "VP8 " -> (int16le(bytes, 26) and 0x3FFF) to (int16le(bytes, 28) and 0x3FFF)

            "VP8L" -> {
                val bits = int32le(bytes, 21)
                ((bits and 0x3FFF) + 1) to (((bits shr 14) and 0x3FFF) + 1)
            }

            "VP8X" -> (int24le(bytes, 24) + 1) to (int24le(bytes, 27) + 1)

            else -> return null
        }
        return Image("image/webp", "webp", width.toDouble(), height.toDouble(), false)
    }

    private fun looksLikeSvg(bytes: ByteArray): Boolean {
        val head = String(bytes, 0, minOf(bytes.size, SNIFF), Charsets.UTF_8).removePrefix("\uFEFF").trimStart()
        return head.startsWith("<") && "<svg" in head
    }

    private fun svg(bytes: ByteArray): Image? {
        val document = try {
            DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = true
                setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
                setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
                isExpandEntityReferences = false
            }.newDocumentBuilder().parse(ByteArrayInputStream(bytes))
        } catch (_: Exception) {
            return null
        }
        val root = document.documentElement
        if (root.localName != "svg" || !safe(document)) return null
        val viewBox = root.getAttribute("viewBox").trim().split(Regex("[\\s,]+")).mapNotNull(String::toDoubleOrNull)
        val (width, height) = if (viewBox.size == VIEW_BOX) {
            viewBox[2] to viewBox[3]
        } else {
            (length(root.getAttribute("width")) ?: return null) to (length(root.getAttribute("height")) ?: return null)
        }
        if (width <= 0 || height <= 0) return null
        return Image("image/svg+xml", "svg", width, height, true)
    }

    // 문서의 모든 노드를 돌며(재귀 없이) 처리 지시문(xml-stylesheet 등)과 위험한 요소 · 속성 · 스타일이 하나라도 있으면 false
    private fun safe(document: Document): Boolean {
        val pending = ArrayDeque<Node>().apply { add(document) }
        while (pending.isNotEmpty()) {
            val node = pending.removeLast()
            val unsafe = when (node.nodeType) {
                Node.PROCESSING_INSTRUCTION_NODE, Node.ENTITY_REFERENCE_NODE -> true
                Node.ELEMENT_NODE -> unsafeElement(node as Element)
                else -> false
            }
            if (unsafe) return false
            val children = node.childNodes
            for (index in 0 until children.length) pending.add(children.item(index))
        }
        return true
    }

    private fun unsafeElement(element: Element): Boolean {
        val name = element.localName?.lowercase()
        val style = name == "style" && unsafeCss(element.textContent)
        val attributes = (0 until element.attributes.length).map(element.attributes::item).any { attribute ->
            val attributeName = (attribute.localName ?: attribute.nodeName).lowercase()
            // 브라우저는 주소의 공백 · 제어 문자를 지우므로 지운 뒤 본다(java&#9;script:)
            val value = attribute.nodeValue.lowercase().filterNot { it.isWhitespace() || it.isISOControl() }
            attributeName.startsWith("on") || "javascript:" in value ||
                (attributeName == "href" && !(value.startsWith("#") || SAFE_DATA.containsMatchIn(value))) ||
                (attributeName == "style" && unsafeCss(value))
        }
        return name in UNSAFE_ELEMENTS || style || attributes
    }

    // 바깥 주소 · 가져오기 · 이스케이프(\75 rl( 같은 우회)가 든 CSS
    private fun unsafeCss(css: String): Boolean {
        val lower = css.lowercase()
        return "url(" in lower || "@import" in lower || '\\' in lower
    }

    private fun length(text: String) = text.trim().removeSuffix("px").toDoubleOrNull()

    private fun startsWith(bytes: ByteArray, prefix: ByteArray) =
        bytes.size >= prefix.size && prefix.indices.all { bytes[it] == prefix[it] }

    private fun int32(b: ByteArray, i: Int) =
        (b[i].toInt() and 0xFF shl 24) or (b[i + 1].toInt() and 0xFF shl 16) or (b[i + 2].toInt() and 0xFF shl 8) or
            (b[i + 3].toInt() and 0xFF)

    private fun int16(b: ByteArray, i: Int) = (b[i].toInt() and 0xFF shl 8) or (b[i + 1].toInt() and 0xFF)

    private fun int16le(b: ByteArray, i: Int) = (b[i].toInt() and 0xFF) or (b[i + 1].toInt() and 0xFF shl 8)

    private fun int24le(b: ByteArray, i: Int) = int16le(b, i) or (b[i + 2].toInt() and 0xFF shl 16)

    private fun int32le(b: ByteArray, i: Int) = int24le(b, i) or (b[i + 3].toInt() and 0xFF shl 24)

    private val PNG = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte())
    private val JPEG = byteArrayOf(0xFF.toByte(), 0xD8.toByte())

    // animate · set은 속성(href)을 바꿀 수 있다
    private val UNSAFE_ELEMENTS = setOf("script", "foreignobject", "iframe", "embed", "object", "animate", "set")
    private val SAFE_DATA = Regex("^data:image/(png|jpeg|webp|gif)[;,]")
    private val SQUARE = 0.8..1.25
    private const val WIDE_RATIO = 1.4
    private const val ICON_MIN = 180.0
    private const val WIDE_MIN_HEIGHT = 40.0
    private const val WIDE_MIN_WIDTH = 160.0
    private const val PNG_HEADER = 24
    private const val WEBP_HEADER = 30
    private const val SNIFF = 512
    private const val VIEW_BOX = 4
}
