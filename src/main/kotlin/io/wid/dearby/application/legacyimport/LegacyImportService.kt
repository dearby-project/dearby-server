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
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.activity.ScheduleGroup
import io.wid.dearby.domain.activity.TrackField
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
// 하나만 지운다(#240): 결정 파일이 합치라고 한 옛 활동을 이전 실행이 따로 만들어 둔 것(merge).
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

    // 합칠 옛 활동을 이전 실행이 따로 만들어 둔 활동. blocker는 지울 수 없는 까닭이다(지워도 되면 null)
    private class Separate(val legacy: LegacyActivity, val id: ActivityId, val blocker: String?)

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
        private val legacyActivities = export.activities.associateBy { it.id }
        private val matcher by lazy { LegacyOrganizationMatcher(legacyImportStore.findVerifiedOrganizations()) }
        private val tagIds by lazy {
            tagRepository.findAll().associateTo(mutableMapOf()) { it.name.lowercase() to it.id }
        }

        private val resolutions = mutableMapOf<Long, Resolution>()
        private val programIds = mutableMapOf<Long, ProgramId>()
        private val organizationLines = mutableListOf<LegacyLine>()
        private val createdTags = mutableListOf<String>()
        private val memberLines = mutableMapOf<Long, LegacyLine>()

        // 합치지 않고 따로 가져오는 옛 활동의 (프로그램, 이름)
        private val separateNames by lazy {
            val members = decisions.merges.flatMap { merge -> merge.tracks.map { it.legacyId } }.toSet()
            export.activities.filter { it.id !in members && verdict(it) == null }
                .map { it.programId to cleaned(it.name).lowercase() }.toSet()
        }
        private val deleted = mutableListOf<LegacyLine>()
        private val uploads = mutableMapOf<String, LegacyImage>()
        private var schedules = 0
        private var hierarchyLocked = false

        fun execute(): Result {
            requireValidMerges()
            val importable = export.activities.filter { verdict(it) == null }.groupBy { it.programId }
            val programs = export.programs.map { program(it, hidden = importable[it.id] == null) }
            val merges = decisions.merges.map(::merge)
            val activities = export.activities.map { memberLines[it.id] ?: activity(it) }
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
                merges = merges,
                deleted = deleted,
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
                val activity = newActivity(legacy, programId, mapped)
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

        // 옛 활동 하나를 따로 옮긴 새 활동
        private fun newActivity(legacy: LegacyActivity, programId: ProgramId, mapped: LegacyActivityMapping.Mapped) =
            Activity.create(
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
                scheduleGroups = ScheduleGroup.of(mapped.schedules, emptyList(), UUID::randomUUID),
                trackGroups = emptyList(),
            )

        // 결정 파일의 합치기가 말이 되는지 본다. 사람이 쓴 파일이라 어긋나면 아무것도 하기 전에 멈춘다(모르는 칸과 같다)
        private fun requireValidMerges() {
            val ids = decisions.merges.flatMap { merge -> merge.tracks.map { it.legacyId } }
            require(ids.size == ids.toSet().size) { "merges: 옛 활동이 두 번 나옴" }
            val imported = decisions.merges.flatMap { merge -> merge.tracks.mapNotNull { it.importedActivityId } }
            require(imported.size == imported.toSet().size) { "merges: importedActivityId가 두 번 나옴" }
            val names = decisions.merges.map { merge ->
                val members = merge.tracks.map {
                    requireNotNull(legacyActivities[it.legacyId]) { "merges \"${merge.name}\": 없는 옛 활동 ${it.legacyId}" }
                }
                require(members.size >= 2) { "merges \"${merge.name}\": 구성원이 둘 이상이어야 함" }
                val programId = members.first().programId
                require(members.all { it.programId == programId }) { "merges \"${merge.name}\": 구성원의 프로그램이 서로 다름" }
                members.forEach {
                    require(verdict(it) == null) {
                        "merges \"${merge.name}\": 가져오지 않는 옛 활동 ${it.id}(${verdict(it)?.second})"
                    }
                }
                // 합친 이름이 이 합치기 밖의 가져오는 옛 활동(따로 가져오는 것, 다른 합치기의 구성원)과 같으면 어느 쪽 활동인지 가릴 수 없다
                val name = cleaned(merge.name).lowercase()
                require(
                    export.activities.none {
                        it !in members && it.programId == programId && verdict(it) == null &&
                            cleaned(it.name).lowercase() == name
                    },
                ) { "merges \"${merge.name}\": 같은 프로그램에 이 합치기 밖의 같은 이름 옛 활동이 있음" }
                programId to name
            }
            require(names.size == names.toSet().size) { "merges: 한 프로그램에 같은 이름의 합치기가 둘" }
        }

        // 여러 옛 활동을 한 활동의 구분 항목으로 합친다(#240). 합친 활동(같은 이름이고 결정 파일의 항목들을 가진 활동)이 이미 있으면
        // 그대로 둔다. 이전 실행이 구성원을 따로 만들어 두었으면 지우고 만든다. 지우는 것은 확실할 때뿐이다(separate).
        // 하나라도 아니면 아무것도 지우거나 만들지 않고 사람 확인으로 돌린다
        private fun merge(decision: MergeDecision): LegacyMergeLine {
            val members = decision.tracks.map { legacyActivities.getValue(it.legacyId) }
            val programId = programIds[members.first().programId]
            // 합친 이름이 구성원의 옛 이름과 같을 수 있다: 결정 파일이 지울 것으로 적은 활동이면 아래에서 지울 수 있는지 본다
            val sameName = programId?.let { legacyImportStore.findActivityId(it, cleaned(decision.name)) }
                ?.takeIf { id -> decision.tracks.none { it.importedActivityId == id } }
                ?.let { activityRepository.findByIds(listOf(it)).single() }
            val trackNames = decision.tracks.map { cleaned(it.name).lowercase() }
            val separate = if (programId == null || sameName != null) {
                emptyList()
            } else {
                decision.tracks.zip(members).mapNotNull { (track, legacy) -> separate(track, legacy, programId) }
            }
            val blockers = separate.mapNotNull { found -> found.blocker?.let { "옛 활동 ${found.legacy.id}: $it" } }
            val line = when {
                programId == null -> mergeLine(decision, LegacyOutcome.SKIPPED, null, "프로그램을 가져오지 않음")

                sameName == null && blockers.isEmpty() -> createMerged(decision, members, programId, separate)

                sameName == null -> mergeLine(decision, LegacyOutcome.REVIEW, null, blockers.joinToString(" / "))

                sameName.trackGroups.any { group -> group.tracks.map { it.name.lowercase() } == trackNames } ->
                    mergeLine(decision, LegacyOutcome.EXISTING, sameName.id, null)

                else -> mergeLine(
                    decision,
                    LegacyOutcome.REVIEW,
                    null,
                    "같은 이름의 활동 ${sameName.id}이 있는데 결정 파일의 항목들을 가진 활동이 아님",
                )
            }
            memberLines += decision.tracks.zip(members).associate { (track, legacy) ->
                legacy.id to memberLine(decision, track, legacy, line)
            }
            return line
        }

        // 합쳐진 옛 활동의 줄: 합쳤으면 MERGED(id는 합친 활동), 아니면 합치기와 같은 결과
        private fun memberLine(
            decision: MergeDecision,
            track: MergeTrack,
            legacy: LegacyActivity,
            line: LegacyMergeLine,
        ) = when (line.outcome) {
            LegacyOutcome.CREATED, LegacyOutcome.EXISTING -> LegacyLine(
                legacy.id,
                legacy.name,
                LegacyOutcome.MERGED,
                line.id,
                "\"${decision.name}\"의 ${decision.trackGroup.name} \"${track.name}\"",
            )

            else ->
                LegacyLine(legacy.id, legacy.name, line.outcome, null, "합치기 \"${decision.name}\"(까닭은 합치기 줄)")
        }

        // id는 새로 만든 것이면 적용일 때만 싣는다(미리 보기는 되돌린다)
        private fun mergeLine(
            decision: MergeDecision,
            outcome: LegacyOutcome,
            id: ActivityId?,
            detail: String?,
            notes: List<String> = emptyList(),
        ) = LegacyMergeLine(
            decision.name,
            decision.tracks.map { it.legacyId },
            outcome,
            id.takeIf { applying || outcome == LegacyOutcome.EXISTING },
            detail,
            notes,
        )

        // 따로 들어가 있던 활동을 지우고 합친 활동을 만든다. 규칙에 걸리면 지우기도 되돌리고 사람 확인으로 돌린다
        private fun createMerged(
            decision: MergeDecision,
            members: List<LegacyActivity>,
            programId: ProgramId,
            separate: List<Separate>,
        ): LegacyMergeLine = try {
            val merged = LegacyActivityMerge.merge(decision, members)
            val activity = Activity.create(
                id = UUID.randomUUID(),
                programId = programId,
                name = decision.name,
                recruitment = merged.recruitment,
                period = merged.period,
                place = merged.place,
                applyUrl = merged.applyUrl,
                officialUrl = merged.officialUrl,
                eligibility = merged.eligibility,
                preferredEligibility = merged.preferredEligibility,
                fee = merged.fee,
                benefits = emptyList(),
                scheduleGroups = merged.scheduleGroups,
                trackGroups = listOf(merged.trackGroup),
            )
            rowTemplate.executeWithoutResult {
                separate.forEach { activityRepository.delete(it.id) }
                activityRepository.create(activity, now)
            }
            schedules += activity.allSchedules().size
            deleted += separate.map {
                LegacyLine(it.legacy.id, it.legacy.name, LegacyOutcome.DELETED, it.id, "\"${decision.name}\"(으)로 합침")
            }
            val tracks = merged.trackGroup.tracks
            val overridden = TrackField.entries.filter { field -> tracks.any { it.overrides.overrides(field) } }
            val detail = "${merged.trackGroup.name} ${tracks.size}개(${tracks.joinToString(" · ") { it.name }})" +
                " · 항목이 덮어쓰는 칸 ${overridden.joinToString(" · ") { it.key }.ifEmpty { "없음" }}" +
                " · 기본 일정 ${activity.schedules.size}개" +
                " · 항목 일정 ${tracks.joinToString(" · ") { activity.schedulesOf(it.id).size.toString() }}개" +
                " · 따로 있던 활동 ${separate.size}개 지움"
            mergeLine(decision, LegacyOutcome.CREATED, activity.id, detail, merged.notes)
        } catch (e: InvalidInputException) {
            mergeLine(decision, LegacyOutcome.REVIEW, null, "합친 활동을 만들 수 없음: ${e.message}")
        } catch (e: ConflictException) {
            mergeLine(decision, LegacyOutcome.REVIEW, null, "합친 활동을 만들 수 없음: ${e.message}")
        }

        // 이전 실행이 이 구성원을 따로 만들어 둔 활동(없으면 null)과 지울 수 없는 까닭. 가져오기는 만든 활동에 출처를 남기지 않으므로
        // 지워도 되는 것은 모두 맞을 때뿐이다: 결정 파일이 적은 id가 이 프로그램의 그 이름 활동이고, 사용자 기록이 없고,
        // 내용이 이 옛 활동을 지금 따로 옮긴 것과 같다(사람이 만들었거나 고친 활동, 구분이 생긴 활동을 가른다)
        private fun separate(track: MergeTrack, legacy: LegacyActivity, programId: ProgramId): Separate? {
            val pinned = track.importedActivityId
            // 같은 이름으로 따로 가져오는 다른 옛 활동이 있으면(다른 기수의 같은 트랙) 그 이름의 활동은 그쪽 것이다
            val named = legacyImportStore.findActivityId(programId, cleaned(legacy.name))
                ?.takeUnless { it != pinned && legacy.programId to cleaned(legacy.name).lowercase() in separateNames }
            if (named == null && (pinned == null || activityRepository.findByIds(listOf(pinned)).isEmpty())) return null
            // 이 구성원의 활동인 것이 맞을 때만 잠그고 센다
            val userRecords = if (named == pinned) legacyImportStore.lockAndCountUserRecords(named!!) else emptyMap()
            val blocker = when {
                pinned == null -> "따로 들어간 활동 ${named}이 있는데 결정 파일에 importedActivityId가 없음"

                named != pinned -> "importedActivityId ${pinned}이 이 프로그램의 \"${legacy.name}\"이 아님"

                userRecords.isNotEmpty() ->
                    "활동 ${pinned}에 사용자 기록이 있음(${userRecords.entries.joinToString(" · ") { "${it.key} ${it.value}" }})"

                !isAsImported(pinned, legacy, programId) -> "활동 ${pinned}의 내용이 가져오기가 만든 것과 다름(사람이 만들었거나 고친 활동)"

                else -> null
            }
            return Separate(legacy, pinned ?: named!!, blocker)
        }

        // 그 활동이 옛 활동을 따로 옮긴 그대로인지(id만 다르다). 옮길 수 없는 옛 활동이면 아니다
        private fun isAsImported(id: ActivityId, legacy: LegacyActivity, programId: ProgramId): Boolean {
            // 일정은 따로 견준다(같은 id의 일정들을 든 활동은 만들 수 없다)
            fun content(activity: Activity) =
                activity.copy(id = LegacyActivityMerge.NO_ID, scheduleGroups = emptyList()) to
                    activity.allSchedules().map(LegacyActivityMerge::content)
            val expected = try {
                newActivity(legacy, programId, LegacyActivityMapping.map(legacy))
            } catch (_: InvalidInputException) {
                return false
            }
            return activityRepository.findByIds(listOf(id)).singleOrNull()?.let(::content) == content(expected)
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
