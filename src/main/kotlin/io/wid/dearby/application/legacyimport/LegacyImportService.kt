package io.wid.dearby.application.legacyimport

import io.wid.dearby.application.activity.required.ActivityRepository
import io.wid.dearby.application.legacyimport.required.LegacyImportStore
import io.wid.dearby.application.organization.required.OrganizationRepository
import io.wid.dearby.application.program.required.ProgramRepository
import io.wid.dearby.application.tag.required.TagRepository
import io.wid.dearby.application.upload.required.ObjectStorage
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.activity.Activity
import io.wid.dearby.domain.activity.cleaned
import io.wid.dearby.domain.organization.Organization
import io.wid.dearby.domain.organization.OrganizationAttributes
import io.wid.dearby.domain.organization.OrganizationId
import io.wid.dearby.domain.organization.OrganizationKind
import io.wid.dearby.domain.program.Program
import io.wid.dearby.domain.program.ProgramId
import io.wid.dearby.domain.program.ProgramImage
import io.wid.dearby.domain.program.ProgramKind
import io.wid.dearby.domain.tag.Tag
import io.wid.dearby.domain.tag.TagId
import org.springframework.stereotype.Service
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionTemplate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

// 옛 Dearby 운영 DB에서 뽑은 조직 · 프로그램 · 활동 가져오기(#238, docs/import-legacy.md).
// 미리 보기와 적용이 같은 일을 한다: 트랜잭션 하나에서 모두 만들어 보고 미리 보기는 되돌린다. 적용은 미리 보기로 올릴 이미지를 먼저 알아내
// 트랜잭션 밖에서 저장소에 올린 뒤 같은 일을 다시 하고 커밋한다(계층 잠금을 쥔 채 저장소를 부르지 않는다).
// 만들기만 한다: 이미 있는 프로그램 · 활동(같은 조직 · 프로그램의 같은 이름)은 그대로 두므로 다시 돌려도 겹치지 않고 사람이 고친 값을 덮지 않는다.
// 맞춘 기존 조직은 이름 · 상위 · 종류를 바꾸지 않고 로고와 색만 비어 있을 때 채운다.
// 서비스(ProgramService 등)를 거치지 않고 저장소를 쓴다: 서비스의 업로드 붙이기는 트랜잭션 밖에서만 돌고 권한 있는 사용자가 필요하다.
// 그래서 서비스가 보던 것 가운데 "프로그램의 조직은 확인된 조직"을 여기서 지킨다(후보는 확인된 조직뿐이고 새 조직은 확인된 조직이다)
@Service
class LegacyImportService(
    private val organizationRepository: OrganizationRepository,
    private val programRepository: ProgramRepository,
    private val activityRepository: ActivityRepository,
    private val tagRepository: TagRepository,
    private val legacyImportStore: LegacyImportStore,
    private val objectStorage: ObjectStorage,
    private val transactionTemplate: TransactionTemplate,
) {

    // 행마다 savepoint를 둔다: 한 행이 규칙에 걸려도 그 행만 사람 확인으로 돌리고 나머지는 이어진다
    private val rowTemplate = TransactionTemplate(transactionTemplate.transactionManager!!).apply {
        propagationBehavior = TransactionDefinition.PROPAGATION_NESTED
    }

    // images는 입력 폴더의 이미지 파일을 이름으로 읽는다(없거나 읽을 수 없으면 null)
    fun run(
        export: LegacyExport,
        decisions: LegacyDecisions,
        images: (String) -> LegacyImage?,
        apply: Boolean,
    ): LegacyImportReport {
        val preview = transactionTemplate.execute { status ->
            status.setRollbackOnly()
            Run(export, decisions, images, applying = false).execute()
        }!!
        if (!apply) return preview.report
        check(preview.uploads.isEmpty() || objectStorage.publicUrl("") != null) {
            "File storage is not configured: ${preview.uploads.size} images to upload"
        }
        preview.uploads.forEach { (key, image) -> objectStorage.put(key, image.bytes, image.contentType) }
        return transactionTemplate.execute { Run(export, decisions, images, applying = true).execute() }!!.report
    }

    private class Result(val report: LegacyImportReport, val uploads: Map<String, LegacyImage>)

    private sealed interface Resolution

    private data class Resolved(val id: OrganizationId) : Resolution

    private data class Group(val kind: OrganizationKind) : Resolution

    private data class Review(val reason: String) : Resolution

    // 한 번의 실행(트랜잭션 하나)
    private inner class Run(
        private val export: LegacyExport,
        private val decisions: LegacyDecisions,
        private val images: (String) -> LegacyImage?,
        private val applying: Boolean,
    ) {
        private val now = OffsetDateTime.now(ZoneOffset.UTC)
        private val legacyOrganizations = export.organizations.associateBy { it.id }
        private val organizationDecisions = decisions.organizations.associateBy { it.legacyId }
        private val matcher by lazy { LegacyOrganizationMatcher(legacyImportStore.findVerifiedOrganizations()) }
        private val tagIds by lazy {
            tagRepository.findAll().associateTo(mutableMapOf()) { it.name.lowercase() to it.id }
        }

        private val resolutions = mutableMapOf<Long, Resolution>()
        private val programIds = mutableMapOf<Long, ProgramId>()
        private val organizationLines = mutableListOf<LegacyLine>()
        private val createdTags = mutableListOf<String>()
        private val uploads = mutableMapOf<String, LegacyImage>()
        private var schedules = 0
        private var hierarchyLocked = false

        fun execute(): Result {
            val importable = export.activities.filter { verdict(it) == null }.groupBy { it.programId }
            val programs = export.programs.map { program(it, hidden = importable[it.id] == null) }
            val activities = export.activities.map(::activity)
            export.organizations.filter { it.id !in resolutions }.forEach {
                val group = organizationDecisions[it.id]?.group
                val detail = if (group != null) "묶음 조직($group)이라 만들지 않음" else "가져올 프로그램이 없음"
                organizationLines += LegacyLine(it.id, it.name, LegacyOutcome.SKIPPED, null, detail)
            }
            val report = LegacyImportReport(
                applied = applying,
                organizations = organizationLines.sortedBy { it.legacyId },
                programs = programs,
                activities = activities,
                schedules = schedules,
                tags = createdTags,
                images = uploads.keys.toList(),
            )
            return Result(report, uploads)
        }

        // 옛 조직의 새 조직. create가 false면 맞추기만 하고(맞춘 조직의 옛 상위: 로고를 이어 쓰게 맞춰 두되 빈 상위를 만들지는 않는다)
        // 못 맞추면 null이다
        private fun resolve(legacyId: Long, create: Boolean): Resolution? {
            resolutions[legacyId]?.let { return it }
            val legacy = legacyOrganizations.getValue(legacyId)
            val decision = organizationDecisions[legacyId]
            val kind = groupKind(legacy)
            val pinned = decision?.organizationId
            val resolution = when {
                decision?.group != null -> Group(decision.group)

                pinned != null -> when (organizationRepository.findById(pinned)?.verified) {
                    true -> matched(legacy, pinned, "결정 파일에서 고름")
                    else -> review(legacy, "결정 파일의 조직이 없거나 미확인: $pinned")
                }

                else -> when (val match = matcher.match(legacy.name, kind)) {
                    is LegacyOrganizationMatcher.Found -> matched(legacy, match.id, match.rule)

                    is LegacyOrganizationMatcher.Ambiguous -> review(legacy, match.reason)

                    LegacyOrganizationMatcher.None -> if (create) {
                        create(
                            legacy,
                            decision?.kind ?: kind,
                            decision?.parentId,
                        )
                    } else {
                        null
                    }
                }
            }
            resolution?.let { resolutions[legacyId] = it }
            return resolution
        }

        // 옛 상위 사슬에서 가장 가까운 묶음 조직의 종류
        private fun groupKind(legacy: LegacyOrganization): OrganizationKind? =
            generateSequence(legacy.parentId?.let(legacyOrganizations::get)) {
                it.parentId?.let(legacyOrganizations::get)
            }
                .firstNotNullOfOrNull { organizationDecisions[it.id]?.group }

        private fun matched(legacy: LegacyOrganization, id: OrganizationId, rule: String): Resolution {
            legacy.parentId?.let { resolve(it, create = false) }
            organizationLines +=
                LegacyLine(legacy.id, legacy.name, LegacyOutcome.EXISTING, id, rule, fillLogo(legacy, id))
            return Resolved(id)
        }

        private fun review(legacy: LegacyOrganization, reason: String): Resolution {
            organizationLines += LegacyLine(legacy.id, legacy.name, LegacyOutcome.REVIEW, null, reason)
            return Review(reason)
        }

        // 새 조직. 상위 조직은 결정 파일이 고른 조직이고, 없으면 옛 상위 조직을 찾거나 만든 것이다.
        // 조직 만들기 API와 같은 규칙을 지난다(Organization.create · moveUnder: 상위는 확인된 조직)
        private fun create(
            legacy: LegacyOrganization,
            kind: OrganizationKind?,
            pinnedParent: OrganizationId?,
        ): Resolution {
            val parentId = pinnedParent ?: when (val parent = legacy.parentId?.let { resolve(it, create = true) }) {
                is Review -> return review(legacy, "상위 조직이 사람 확인: ${parent.reason}")
                is Resolved -> parent.id
                is Group, null -> null
            }
            if (!hierarchyLocked) {
                organizationRepository.lockHierarchy()
                hierarchyLocked = true
            }
            val organization = try {
                Organization.create(UUID.randomUUID(), legacy.name, null, null, null, null)
                    .moveUnder(parentId, parentPath(parentId))
                    .describe(OrganizationAttributes(kind = kind))
            } catch (e: InvalidInputException) {
                return review(legacy, "조직을 만들 수 없음: ${e.message}")
            }
            organizationRepository.create(organization, now, null)
            val detail = listOfNotNull(kind?.let { "종류 $it" }, parentId?.let { "상위 $it" }).joinToString(" · ")
            organizationLines += LegacyLine(
                legacy.id,
                legacy.name,
                LegacyOutcome.CREATED,
                organization.id.takeIf { applying },
                detail.ifEmpty { null },
                fillLogo(legacy, organization.id),
            )
            return Resolved(organization.id)
        }

        // 최상위부터 그 조직까지(Organization.moveUnder가 본다). 없는 조직이면 빈 사슬이고 저장할 때 걸린다
        private fun parentPath(parentId: OrganizationId?): List<Organization> {
            if (parentId == null) return emptyList()
            val rows = organizationRepository.findWithAncestors(listOf(parentId)).associateBy { it.id }
            return generateSequence(rows[parentId]) { it.parentId?.let(rows::get) }.take(rows.size).toList().reversed()
        }

        // 옛 로고와 색을 비어 있는 조직에만 넣는다. 올릴 파일은 uploads에 적는다
        private fun fillLogo(legacy: LegacyOrganization, id: OrganizationId): List<String> {
            val file =
                legacy.logoFile?.takeUnless { legacy.id in decisions.noImages.organizations } ?: return emptyList()
            val current = organizationRepository.findForUpdate(id) ?: return emptyList()
            if (current.logoUrl != null) return emptyList()
            val image = images(file) ?: return listOf("로고 파일을 읽지 못함: $file")
            val key = key("organization-logos", "organization-logo", legacy.id, image)
            val color = current.brandColor ?: legacy.brandColor?.takeIf(BRAND_COLOR::matches)
            organizationRepository.update(current.edit(current.name, urlOf(key), color, current.initial))
            uploads[key] = image
            return listOf("로고를 채움")
        }

        private fun program(legacy: LegacyProgram, hidden: Boolean): LegacyLine {
            fun line(outcome: LegacyOutcome, detail: String?) =
                LegacyLine(legacy.id, legacy.name, outcome, null, detail)
            val decision = decisions.programs.find { it.legacyId == legacy.id }
            return when {
                decision?.exclude != null -> line(LegacyOutcome.EXCLUDED, decision.exclude)

                decision?.review != null -> line(LegacyOutcome.REVIEW, decision.review)

                else -> when (val organization = resolve(legacy.organizationId, create = true)) {
                    is Resolved -> programIn(legacy, organization.id, hidden)
                    is Review -> line(LegacyOutcome.SKIPPED, "조직이 사람 확인: ${organization.reason}")
                    is Group, null -> line(LegacyOutcome.REVIEW, "묶음 조직에 딸린 프로그램")
                }
            }
        }

        // 그 조직에 같은 이름의 프로그램이 있으면 그대로 두고 없으면 만든다. 규칙에 걸리면 그 프로그램만 사람 확인으로 돌린다
        private fun programIn(legacy: LegacyProgram, organizationId: OrganizationId, hidden: Boolean): LegacyLine {
            val existing = legacyImportStore.findProgramId(organizationId, cleaned(legacy.name))
            val notes = mutableListOf<String>()
            val pending = mutableMapOf<String, LegacyImage>()
            val (outcome, id, detail) = try {
                when (existing) {
                    null -> {
                        val program = newProgram(legacy, organizationId, hidden, pending, notes)
                        rowTemplate.executeWithoutResult { programRepository.create(program, now) }
                        uploads += pending
                        val detail = "가져올 활동이 없어 숨김".takeIf { program.hiddenAt != null }
                        Triple(LegacyOutcome.CREATED, program.id, detail)
                    }

                    else -> Triple(LegacyOutcome.EXISTING, existing, null)
                }
            } catch (e: InvalidInputException) {
                Triple(LegacyOutcome.REVIEW, null, "프로그램을 만들 수 없음: ${e.message}")
            } catch (e: ConflictException) {
                Triple(LegacyOutcome.REVIEW, null, "프로그램을 만들 수 없음: ${e.message}")
            }
            id?.let { programIds[legacy.id] = it }
            val shown = id?.takeIf { applying || outcome == LegacyOutcome.EXISTING }
            return LegacyLine(legacy.id, legacy.name, outcome, shown, detail, notes.takeIf { id != null }.orEmpty())
        }

        private fun newProgram(
            legacy: LegacyProgram,
            organizationId: OrganizationId,
            hidden: Boolean,
            pending: MutableMap<String, LegacyImage>,
            notes: MutableList<String>,
        ): Program {
            val program = Program.create(
                id = UUID.randomUUID(),
                organizationId = organizationId,
                name = legacy.name,
                kind = ProgramKind.entries.find { it.name == legacy.category }
                    ?: ProgramKind.OTHER.also { notes += "종류를 몰라 기타로: ${legacy.category}" },
                description = null,
                brandColor = legacy.brandColor?.takeIf(BRAND_COLOR::matches),
                cover = legacy.coverFile?.takeIf { legacy.coverEnabled != false }
                    ?.let { image(it, "program-covers", "program-cover", legacy.id, pending, notes) },
                logo = legacy.logoFile?.let { image(it, "program-logos", "program-logo", legacy.id, pending, notes) },
                websiteUrl = legacy.websiteUrl?.takeIf { it.isNotBlank() }?.let {
                    it.takeIf(::isWebsiteUrl) ?: null.also { _ -> notes += "공식 사이트 주소를 옮기지 않음: $it" }
                },
                tagIds = tags(legacy.tags, notes),
            )
            return if (hidden && !decisions.publishEmptyPrograms) program.hide(now) else program
        }

        // 이름으로 태그를 찾고 없으면 만든다(붙인 순서 그대로, 겹친 이름은 한 번). 프로그램의 savepoint 밖에서 만든다
        private fun tags(names: List<String>, notes: MutableList<String>): List<TagId> {
            val ids = names.mapNotNull { name ->
                try {
                    val tag = Tag.create(UUID.randomUUID(), name)
                    tagIds.getOrPut(tag.name.lowercase()) {
                        tagRepository.create(tag, now)
                        createdTags += tag.name
                        tag.id
                    }
                } catch (e: InvalidInputException) {
                    notes += "태그 \"$name\" 옮기지 않음(${e.message})"
                    null
                }
            }.distinct()
            if (ids.size > Program.MAX_TAG_COUNT) notes += "태그가 ${ids.size}개라 앞의 ${Program.MAX_TAG_COUNT}개만 붙임"
            return ids.take(Program.MAX_TAG_COUNT)
        }

        private fun image(
            file: String,
            path: String,
            name: String,
            legacyId: Long,
            pending: MutableMap<String, LegacyImage>,
            notes: MutableList<String>,
        ): ProgramImage? {
            if (legacyId in decisions.noImages.programs) return null
            val image = images(file) ?: return null.also { notes += "이미지 파일을 읽지 못함: $file" }
            val key = key(path, name, legacyId, image)
            pending[key] = image
            return ProgramImage(urlOf(key), image.width, image.height)
        }

        private fun activity(legacy: LegacyActivity): LegacyLine {
            fun line(outcome: LegacyOutcome, id: UUID?, detail: String?, notes: List<String> = emptyList()) =
                LegacyLine(legacy.id, legacy.name, outcome, id, detail, notes)
            val verdict = verdict(legacy)
            val programId = programIds[legacy.programId]
            val existing = programId?.let { legacyImportStore.findActivityId(it, cleaned(legacy.name)) }
            return when {
                verdict != null -> line(verdict.first, null, verdict.second)
                programId == null -> line(LegacyOutcome.SKIPPED, null, "프로그램을 가져오지 않음")
                existing != null -> line(LegacyOutcome.EXISTING, existing, null)
                else -> createActivity(legacy, programId)
            }
        }

        // 규칙에 걸리면 그 활동만 사람 확인으로 돌린다
        private fun createActivity(legacy: LegacyActivity, programId: ProgramId): LegacyLine {
            val mapped = try {
                LegacyActivityMapping.map(legacy)
            } catch (e: InvalidInputException) {
                return LegacyLine(legacy.id, legacy.name, LegacyOutcome.REVIEW, null, "활동을 옮길 수 없음: ${e.message}")
            }
            val (id, detail) = try {
                val activity = Activity.create(
                    id = UUID.randomUUID(),
                    programId = programId,
                    name = legacy.name,
                    recruitment = mapped.recruitment,
                    period = mapped.period,
                    place = mapped.place,
                    applyUrl = mapped.applyUrl,
                    officialUrl = mapped.officialUrl,
                    eligibility = mapped.eligibility,
                    preferredEligibility = mapped.preferredEligibility,
                    fee = mapped.fee,
                    benefits = emptyList(),
                    schedules = mapped.schedules,
                    trackGroups = emptyList(),
                )
                rowTemplate.executeWithoutResult { activityRepository.create(activity, now) }
                schedules += activity.schedules.size
                activity.id to null
            } catch (e: InvalidInputException) {
                null to "활동을 만들 수 없음: ${e.message}"
            } catch (e: ConflictException) {
                null to "활동을 만들 수 없음: ${e.message}"
            }
            return when (id) {
                null -> LegacyLine(legacy.id, legacy.name, LegacyOutcome.REVIEW, null, detail)

                else -> LegacyLine(
                    legacy.id,
                    legacy.name,
                    LegacyOutcome.CREATED,
                    id.takeIf { applying },
                    null,
                    mapped.notes,
                )
            }
        }

        // 가져오지 않는 활동이면 그 결과와 까닭. 게시하지 않은 초안은 결정 파일이 올린 것만 가져온다
        private fun verdict(legacy: LegacyActivity): Pair<LegacyOutcome, String>? {
            val decision = decisions.activities.find { it.legacyId == legacy.id }
            return when {
                decision?.exclude != null -> LegacyOutcome.EXCLUDED to decision.exclude

                decision?.review != null -> LegacyOutcome.REVIEW to decision.review

                legacy.publicationStatus != PUBLISHED && decision?.include != true ->
                    LegacyOutcome.SKIPPED to
                        "게시하지 않은 초안"

                else -> null
            }
        }

        // 공개 키는 올린 파일과 같은 자리(public/{용도 경로}/{uuid}.{확장자})에 둔다. uuid를 옛 id로 만들어 다시 올려도 같은 키다
        private fun key(path: String, name: String, legacyId: Long, image: LegacyImage): String {
            val uuid = UUID.nameUUIDFromBytes("dearby-legacy:$name:$legacyId".toByteArray())
            return "public/$path/$uuid.${image.extension}"
        }

        // 저장소 설정이 없는 곳의 미리 보기는 쓰이지 않는 주소로 규칙만 확인한다(적용은 run이 설정을 먼저 본다)
        private fun urlOf(key: String) = objectStorage.publicUrl(key) ?: "https://storage.invalid/$key"
    }

    // {yy} 같은 수집용 틀이 든 값은 주소가 아니다
    private fun isWebsiteUrl(url: String) =
        url.length <= Program.WEBSITE_URL_MAX_LENGTH && WEBSITE_URL.matches(url) && '{' !in url

    private companion object {
        const val PUBLISHED = "PUBLISHED"
        val BRAND_COLOR = Regex(Program.BRAND_COLOR_PATTERN)
        val WEBSITE_URL = Regex(Program.WEBSITE_URL_PATTERN)
    }
}
