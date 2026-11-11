package io.wid.dearby.adaptor.importing

import io.wid.dearby.domain.organization.Coordinates
import io.wid.dearby.domain.organization.OrganizationAttributes
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.net.URI
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.file.Files
import java.nio.file.Path

// 가져오기 파일 읽기(#176): CSV · XLSX(공공데이터포털 파일 데이터)와 JSON · XML(API 응답을 저장한 것)을 열 이름 → 값의 행으로 읽는다
// (XLSX · XML은 OtherFormats).
// CSV는 첫 줄이 열 이름이고 큰따옴표 규칙(RFC 4180)을 따른다. 글자 코드는 UTF-8(BOM 있어도 됨)이고 UTF-8로 읽히지 않으면 CP949로 읽는다
// (공공데이터포털 파일은 CP949가 많다). JSON은 응답 안의 객체 배열 가운데 가장 긴 것을 행으로 본다: 공공데이터포털
// response.body.items.item, NEIS {"schoolInfo":[{head},{row:[…]}]}, 맨 위 배열이 모두 이렇게 읽힌다. 값은 앞뒤 공백을 지운 글자다
object RecordFiles {

    private val jsonMapper = JsonMapper.builder().build()

    // 확장자로 형식을 고른다: .json · .xml · .xlsx, 그 밖은 CSV
    fun read(path: Path): List<Map<String, String>> = when (path.toString().substringAfterLast('.').lowercase()) {
        "json" -> json(text(path))
        "xml" -> OtherFormats.xml(Files.readAllBytes(path))
        "xlsx" -> OtherFormats.xlsx(Files.readAllBytes(path))
        else -> csv(text(path))
    }

    // 여러 파일(API 응답을 쪽마다 저장한 것 등)을 이어 읽는다
    fun read(paths: List<String>): List<Map<String, String>> = paths.flatMap { read(Path.of(it)) }

    fun json(text: String): List<Map<String, String>> = json(jsonMapper.readTree(text.removePrefix("\uFEFF")))

    fun json(root: JsonNode): List<Map<String, String>> =
        objectArrays(root).maxByOrNull { it.size() }?.values()?.map(::flat).orEmpty()

    // 평평한 객체 하나를 칸 이름 → 글자로(null은 빈 글자)
    fun flat(node: JsonNode): Map<String, String> =
        node.properties().associate { (key, value) -> key to (if (value.isNull) "" else value.asString().trim()) }

    fun tree(text: String): JsonNode = jsonMapper.readTree(text)

    // 객체 하나뿐인 item(공공데이터포털은 한 건이면 배열이 아니라 객체다)도 배열로 본다
    private fun objectArrays(node: JsonNode): List<JsonNode> = when {
        isRowArray(node) -> listOf(node)
        node.isObject && node["item"]?.isObject == true -> listOf(jsonMapper.createArrayNode().add(node["item"]))
        node.isContainer -> node.values().flatMap(::objectArrays)
        else -> emptyList()
    }

    // 비지 않았고 모든 원소가 안에 배열 · 객체가 없는 객체인 배열
    private fun isRowArray(node: JsonNode) =
        node.isArray && node.size() > 0 && node.values().all { it.isObject && it.values().none(JsonNode::isContainer) }

    fun text(path: Path): String {
        val bytes = Files.readAllBytes(path)
        val body = if (bytes.take(UTF8_BOM.size) == UTF8_BOM) bytes.copyOfRange(UTF8_BOM.size, bytes.size) else bytes
        return try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(body))
                .toString()
        } catch (_: CharacterCodingException) {
            String(body, Charset.forName("x-windows-949"))
        }
    }

    fun csv(text: String): List<Map<String, String>> {
        val lines = csvRows(text).filter { row -> row.any { it.isNotBlank() } }
        val header = lines.firstOrNull()?.map(String::trim) ?: return emptyList()
        return lines.drop(1).map { cells ->
            header.indices.associate { header[it] to cells.getOrElse(it) { "" }.trim() }
        }
    }

    // 한 글자씩 읽으며 따옴표 안의 쉼표 · 줄바꿈은 값으로 둔다. 따옴표 안의 ""는 따옴표 하나다
    private fun csvRows(text: String): List<List<String>> {
        val reader = CsvReader()
        var index = 0
        while (index < text.length) {
            index += reader.accept(text[index], text.getOrNull(index + 1))
        }
        return reader.finish()
    }

    private class CsvReader {
        private val rows = mutableListOf<List<String>>()
        private var row = mutableListOf<String>()
        private val cell = StringBuilder()
        private var quoted = false

        // 읽은 글자 수(따옴표 두 개 · CRLF는 2)
        fun accept(c: Char, next: Char?): Int = if (quoted) quotedChar(c, next) else plainChar(c, next)

        private fun quotedChar(c: Char, next: Char?): Int {
            if (c != '"') {
                cell.append(c)
            } else if (next == '"') {
                cell.append('"')
                return 2
            } else {
                quoted = false
            }
            return 1
        }

        private fun plainChar(c: Char, next: Char?): Int {
            when (c) {
                '"' -> if (cell.isEmpty()) quoted = true else cell.append(c)
                ',' -> endCell()
                '\r', '\n' -> endRow()
                else -> cell.append(c)
            }
            return if (c == '\r' && next == '\n') 2 else 1
        }

        fun finish(): List<List<String>> {
            if (cell.isNotEmpty() || row.isNotEmpty()) endRow()
            return rows
        }

        private fun endCell() {
            row += cell.toString()
            cell.clear()
        }

        private fun endRow() {
            endCell()
            rows += row
            row = mutableListOf()
        }
    }

    private val UTF8_BOM = listOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
}

// 행에서 열 이름 후보 가운데 처음으로 값이 있는 것(열 이름은 출처 문서 기준이고 확인되지 않은 것은 후보를 여럿 둔다, ImportColumns)
fun Map<String, String>.first(names: List<String>): String? =
    names.firstNotNullOfOrNull { this[it]?.takeIf(String::isNotBlank) }

// 홈페이지 주소(스킴이 없을 수 있다)를 저장할 도메인으로: 호스트만 소문자로, 앞의 www.는 뗀다(Brandfetch는 등록 도메인을 받는다).
// 도메인 형식에 맞지 않으면 null
fun homepageDomainOf(url: String?): String? {
    val trimmed = url?.trim()?.takeIf { it.isNotEmpty() && it != "-" } ?: return null
    val host = runCatching { URI(if ("://" in trimmed) trimmed else "http://$trimmed").host }.getOrNull() ?: return null
    val domain = OrganizationAttributes.normalizeDomain(host)?.removePrefix("www.") ?: return null
    return domain.takeIf { it.length <= OrganizationAttributes.DOMAIN_MAX_LENGTH && DOMAIN.matches(it) }
}

private val DOMAIN = Regex("^([a-z0-9]([a-z0-9-]*[a-z0-9])?\\.)+[a-z][a-z0-9-]*[a-z0-9]$")

// 위도 · 경도 글자를 숫자로. 비었거나 범위 밖이면 null(한쪽만 있으면 둘 다 버린다)
fun coordinatesOf(latitude: String?, longitude: String?): Coordinates? {
    val lat = latitude?.toDoubleOrNull() ?: return null
    val lng = longitude?.toDoubleOrNull() ?: return null
    // 0, 0은 좌표가 빈 행으로 본다
    if (lat == 0.0 && lng == 0.0) return null
    return runCatching { Coordinates(lat, lng) }.getOrNull()
}
