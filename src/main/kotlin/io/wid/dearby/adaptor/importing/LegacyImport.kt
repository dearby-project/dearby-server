package io.wid.dearby.adaptor.importing

import io.wid.dearby.adaptor.logo.ImageInspector
import io.wid.dearby.application.legacyimport.LegacyDecisions
import io.wid.dearby.application.legacyimport.LegacyExport
import io.wid.dearby.application.legacyimport.LegacyImage
import io.wid.dearby.application.legacyimport.LegacyImportService
import io.wid.dearby.application.legacyimport.LegacyLine
import io.wid.dearby.application.legacyimport.LegacyOutcome
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import tools.jackson.databind.DatabindException
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import tools.jackson.databind.node.ObjectNode
import java.nio.file.Files
import java.nio.file.Path

// 옛 Dearby 가져오기(#238, docs/import-legacy.md)의 파일 쪽: scripts/legacy_export.py가 만든 legacy.json과 그 옆 images/ 폴더,
// 사람이 쓴 결정 파일을 읽어 LegacyImportService에 넘기고 결과를 로그와 결과 파일로 남긴다.
// 로그에는 개수 한 줄과 사람이 볼 줄(사람 확인 · 기준에 걸려 뺀 것)만 적고 전체는 결과 파일에 둔다
@Component
class LegacyImport(private val legacyImportService: LegacyImportService, private val jsonMapper: JsonMapper) {

    private val log = LoggerFactory.getLogger(javaClass)

    fun run(file: Path, decisionsFile: Path?, reportFile: Path?, apply: Boolean) {
        val export = jsonMapper.readValue(RecordFiles.text(file), LegacyExport::class.java)
        val decisions = decisionsFile?.let(::decisions) ?: LegacyDecisions()
        val imageFolder = file.resolveSibling("images")
        val report = legacyImportService.run(export, decisions, { image(imageFolder.resolve(it)) }, apply)
        reportFile?.let { jsonMapper.writerWithDefaultPrettyPrinter().writeValue(it.toFile(), report) }
        log.info("Import legacy {}: {}", if (apply) "done" else "preview (nothing written)", report.summary())
        listOf("organization" to report.organizations, "program" to report.programs, "activity" to report.activities)
            .forEach { (kind, lines) -> lines.filter { it.outcome in REPORTED }.forEach { logLine(kind, it) } }
        // 합치기는 지울 것과 만들 것을 줄마다 적는다(#240). 이미 합친 것(EXISTING)은 적지 않는다
        report.deleted.forEach {
            log.info("Import legacy DELETED activity {} \"{}\" {}: {}", it.legacyId, it.name, it.id, it.detail)
        }
        report.merges.filter { it.outcome != LegacyOutcome.EXISTING }.forEach {
            log.info("Import legacy {} merge {} \"{}\": {}", it.outcome, it.legacyIds, it.name, it.detail)
            it.notes.forEach { note -> log.info("Import legacy merge \"{}\" note: {}", it.name, note) }
        }
    }

    // 결정 파일은 사람이 쓰므로 모르는 칸(오타)이 있으면 멈춘다: 조용히 지나가면 빼려던 항목이 그대로 들어간다.
    // "_"로 시작하는 칸(_comment · _note)은 메모라 읽기 전에 뺀다
    private fun decisions(path: Path): LegacyDecisions {
        val tree = jsonMapper.readTree(RecordFiles.text(path))
        withoutNotes(tree)
        return try {
            jsonMapper.rebuild().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build()
                .treeToValue(tree, LegacyDecisions::class.java)
        } catch (e: DatabindException) {
            throw IllegalArgumentException("decisions file $path: ${e.originalMessage}", e)
        }
    }

    private fun withoutNotes(node: JsonNode) {
        if (node is ObjectNode) node.propertyNames().filter { it.startsWith("_") }.forEach(node::remove)
        node.values().forEach(::withoutNotes)
    }

    private fun logLine(kind: String, line: LegacyLine) =
        log.info("Import legacy {} {} {} \"{}\": {}", line.outcome, kind, line.legacyId, line.name, line.detail)

    // 비트맵(png · jpeg · webp)만 받는다. 크기는 파일 머리에서 읽는다
    private fun image(path: Path): LegacyImage? {
        if (!Files.isRegularFile(path)) return null
        val bytes = Files.readAllBytes(path)
        val image = ImageInspector.inspect(bytes)?.takeUnless { it.vector } ?: return null
        return LegacyImage(bytes, image.contentType, image.extension, image.width.toInt(), image.height.toInt())
    }

    private companion object {
        val REPORTED = setOf(LegacyOutcome.REVIEW, LegacyOutcome.EXCLUDED)
    }
}
