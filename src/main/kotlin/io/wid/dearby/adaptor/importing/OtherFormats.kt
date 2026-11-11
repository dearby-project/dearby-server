package io.wid.dearby.adaptor.importing

import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.stream.XMLInputFactory
import javax.xml.stream.XMLStreamConstants
import javax.xml.stream.XMLStreamReader

// XLSX(교육부 대학 좌표 · 대학알리미 학과정보 파일)와 XML(공정위 · 행정표준코드 API 응답을 저장한 것)을 열 이름 → 값의 행으로 읽는다(#176).
// 라이브러리 없이 필요한 만큼만 읽는다: XLSX는 첫 시트의 첫 줄이 열 이름이고 공유 문자열 · 인라인 문자열 · 숫자 칸을 글자로 읽는다(서식 · 수식은 보지 않는다).
// XML은 자식이 모두 글자 요소인 요소를 행으로 보고, 같은 이름의 행 가운데 가장 많은 것을 쓴다(공공데이터포털 item 등). DTD · 외부 엔티티는 읽지 않는다
object OtherFormats {

    fun xlsx(bytes: ByteArray): List<Map<String, String>> {
        val entries = mutableMapOf<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            generateSequence { zip.nextEntry }.forEach { entries[it.name] = zip.readBytes() }
        }
        val strings = entries["xl/sharedStrings.xml"]?.let(::sharedStrings).orEmpty()
        val sheet = entries.keys.filter { SHEET.matches(it) }.minByOrNull { SHEET.find(it)!!.groupValues[1].toInt() }
            ?: error("No worksheet in xlsx")
        val rows = sheetRows(entries.getValue(sheet), strings)
        val header = rows.firstOrNull()?.map(String::trim) ?: return emptyList()
        return rows.drop(1).filter { row -> row.any { it.isNotBlank() } }
            .map { cells -> header.indices.associate { header[it] to cells.getOrElse(it) { "" }.trim() } }
    }

    // <si>마다 그 안의 <t>를 이어 붙인다(서식이 다른 조각 <r><t>도)
    private fun sharedStrings(xml: ByteArray): List<String> {
        val reader = reader(xml)
        val strings = mutableListOf<String>()
        val current = StringBuilder()
        var inText = false
        while (reader.hasNext()) {
            when (reader.next()) {
                XMLStreamConstants.START_ELEMENT -> inText = reader.localName == "t"

                XMLStreamConstants.CHARACTERS -> if (inText) current.append(reader.text)

                XMLStreamConstants.END_ELEMENT -> when (reader.localName) {
                    "t" -> inText = false
                    "si" -> strings += current.toString().also { current.clear() }
                }
            }
        }
        return strings
    }

    private fun sheetRows(xml: ByteArray, strings: List<String>): List<List<String>> {
        val reader = reader(xml)
        val rows = mutableListOf<List<String>>()
        var row = mutableMapOf<Int, String>()
        var column = 0
        var type: String? = null
        val value = StringBuilder()
        while (reader.hasNext()) {
            when (reader.next()) {
                XMLStreamConstants.START_ELEMENT -> when (reader.localName) {
                    "row" -> row = mutableMapOf()

                    "c" -> {
                        column = columnIndex(reader.getAttributeValue(null, "r").orEmpty(), row.size)
                        type = reader.getAttributeValue(null, "t")
                        value.clear()
                    }
                }

                XMLStreamConstants.CHARACTERS -> value.append(reader.text)

                XMLStreamConstants.END_ELEMENT -> when (reader.localName) {
                    "c" -> row[column] =
                        if (type == "s") strings.getOrElse(value.toString().trim().toInt()) { "" } else value.toString()

                    "row" -> rows += (0..(row.keys.maxOrNull() ?: -1)).map { row[it].orEmpty() }
                }
            }
        }
        return rows
    }

    // 칸 주소(A1, AB12)의 열 번호(0부터). 주소가 없으면 그 줄의 다음 칸
    private fun columnIndex(reference: String, next: Int): Int {
        val letters = reference.takeWhile(Char::isLetter)
        if (letters.isEmpty()) return next
        return letters.fold(0) { index, c -> index * ALPHABET + (c.uppercaseChar() - 'A' + 1) } - 1
    }

    fun xml(bytes: ByteArray): List<Map<String, String>> {
        val factory = DocumentBuilderFactory.newInstance().apply {
            setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            isExpandEntityReferences = false
        }
        val root = factory.newDocumentBuilder().parse(ByteArrayInputStream(bytes)).documentElement
        val groups = mutableMapOf<String, MutableList<Map<String, String>>>()
        collectRows(root, groups)
        return groups.values.maxByOrNull { it.size }.orEmpty()
    }

    private fun collectRows(element: Element, groups: MutableMap<String, MutableList<Map<String, String>>>) {
        val children = childElements(element)
        if (children.isNotEmpty() && children.all { childElements(it).isEmpty() }) {
            groups.getOrPut(element.tagName) { mutableListOf() } +=
                children.associate { it.tagName to it.textContent.trim() }
            return
        }
        children.forEach { collectRows(it, groups) }
    }

    private fun childElements(element: Element): List<Element> =
        (0 until element.childNodes.length).map(element.childNodes::item).filter { it.nodeType == Node.ELEMENT_NODE }
            .map { it as Element }

    private fun reader(xml: ByteArray): XMLStreamReader = XMLInputFactory.newFactory().apply {
        setProperty(XMLInputFactory.SUPPORT_DTD, false)
        setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false)
    }.createXMLStreamReader(ByteArrayInputStream(xml))

    private val SHEET = Regex("^xl/worksheets/sheet(\\d+)\\.xml$")
    private const val ALPHABET = 26
}
