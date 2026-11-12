package io.wid.dearby.application.organization.importing

import io.wid.dearby.application.organization.required.OrganizationImportStore
import io.wid.dearby.application.organization.required.OrganizationRepository
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.organization.Organization
import io.wid.dearby.domain.organization.OrganizationId
import io.wid.dearby.domain.organization.OrganizationIdentifier
import io.wid.dearby.domain.organization.OrganizationIdentifierSource
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionTemplate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

// 공개 데이터 가져오기(#176, docs/api/organization.md "가져오기"). 출처마다 읽은 행을 식별 번호로 맞춰 만들거나 고친다.
// 다시 돌려도 같은 결과다: 같은 식별 번호면 같은 조직이고 값이 같으면 바꾸지 않는다.
// 사람이 고친 값은 덮어쓰지 않는다: 가져오기가 지난번에 쓴 값(ImportSnapshot)과 지금 값이 같은 칸만 새 값으로 바꾼다(칸 표는 ImportFields).
// 로고 · 색은 건드리지 않고, 첫 글자는 이름을 바꿀 때 옛 이름의 첫 글자 그대로였으면 새 이름에서 다시 정한다.
// 식별 번호는 없는 것만 더하고 표시는 (종류, 연도)로 넣거나 출처 주소만 바꾼다. 가져오기는 아무것도 지우지 않는다.
// 가져온 조직은 확인된 조직이고 만든 사람이 없다. 상위 조직은 모든 행을 넣은 뒤 한 번 더 돌며 잇는다(상위가 뒤에 나올 수 있다).
// 트랜잭션은 CHUNK_SIZE 행마다 하나다. 중간에 실패해도 다시 돌리면 식별 번호로 맞춰 이어진다
@Service
class OrganizationImportService(
    private val organizationRepository: OrganizationRepository,
    private val organizationImportStore: OrganizationImportStore,
    private val transactionTemplate: TransactionTemplate,
) {

    private val log = LoggerFactory.getLogger(javaClass)

    // 행마다 savepoint를 둔다: 한 행이 DB 규칙에 걸려도(InvalidInputException · ConflictException) 그 행만 건너뛰고 묶음은 이어진다
    private val rowTemplate = TransactionTemplate(transactionTemplate.transactionManager!!).apply {
        propagationBehavior = TransactionDefinition.PROPAGATION_NESTED
    }

    fun import(rows: Sequence<ImportedOrganization>): ImportResult {
        val result = ImportResult()
        val parents = mutableListOf<Pair<OrganizationId, OrganizationIdentifier>>()
        rows.chunked(CHUNK_SIZE).forEach { chunk ->
            transactionTemplate.executeWithoutResult {
                chunk.forEach { row ->
                    val id = skippingFailed(row.identifiers.first(), result) { upsert(row, result) }
                    if (id != null && row.parent != null) parents += id to row.parent
                }
            }
        }
        // 계층 잠금을 묶음 끝까지 잡으므로 관리자의 계층 고치기가 오래 기다리지 않게 작게 묶는다
        parents.chunked(PARENT_CHUNK_SIZE).forEach { chunk ->
            transactionTemplate.executeWithoutResult {
                chunk.forEach { (id, parent) -> skippingFailed(parent, result) { linkParent(id, parent, result) } }
            }
        }
        return result
    }

    private fun <T> skippingFailed(key: OrganizationIdentifier, result: ImportResult, work: () -> T): T? = try {
        rowTemplate.execute { work() }
    } catch (e: InvalidInputException) {
        log.warn("Import skipped {}: {}", key, e.message)
        result.skipped++
        null
    } catch (e: ConflictException) {
        log.warn("Import skipped {}: {}", key, e.message)
        result.skipped++
        null
    }

    // 행 하나를 만들거나 고친 조직의 id. 상위가 꼭 있어야 하는 새 행인데 상위 조직이 아직 없으면 만들지 않고 null
    private fun upsert(row: ImportedOrganization, result: ImportResult): OrganizationId? {
        val id = organizationImportStore.findIdByIdentifiers(row.identifiers)
        if (id == null && row.parentRequired &&
            organizationImportStore.findIdByIdentifiers(listOfNotNull(row.parent)) == null
        ) {
            result.parentsMissing++
            return null
        }
        val saved = when {
            id == null -> create(row, result)
            row.createOnly -> id.also { result.unchanged++ }
            else -> update(id, row, result)
        }
        row.identifiers.forEach {
            if (!organizationImportStore.addIdentifierIfFree(saved, it)) {
                val holder = organizationImportStore.findIdByIdentifiers(listOf(it))
                if (holder != saved) {
                    // holder가 없으면 이 조직에 같은 출처의 다른 값이 있다(번호가 바뀐 경우), 있으면 다른 조직이 이 값을 가졌다
                    log.warn(
                        "Import identifier {} for {} not added: {}",
                        it,
                        saved,
                        if (holder ==
                            null
                        ) {
                            "other value"
                        } else {
                            "taken by $holder"
                        },
                    )
                    result.identifierConflicts++
                }
            }
        }
        row.designations.forEach { organizationImportStore.upsertDesignation(saved, it) }
        return saved
    }

    // 빈 조직에서 시작하면 지금 값과 지난번 값이 같아 행의 값이 모두 들어간다
    private fun create(row: ImportedOrganization, result: ImportResult): OrganizationId {
        val incoming = ImportFields.incoming(row)
        val organization = Organization.create(
            UUID.randomUUID(),
            incoming.getValue(ImportFields.NAME)!!,
            null,
            null,
            null,
            null,
        )
            .describe(ImportFields.attributesOf(incoming))
        organizationRepository.create(organization, OffsetDateTime.now(ZoneOffset.UTC), null)
        organizationImportStore.saveSnapshot(organization.id, ImportFields.snapshot(ImportFields.values(organization)))
        result.created++
        return organization.id
    }

    private fun update(id: OrganizationId, row: ImportedOrganization, result: ImportResult): OrganizationId {
        val current = organizationRepository.findForUpdate(id) ?: error("Imported organization vanished: $id")
        val before = organizationImportStore.findSnapshot(id).orEmpty()
        val now = ImportFields.values(current)
        val incoming = ImportFields.incoming(row)
        val merged = ImportFields.merge(now, before, incoming)
        val name = merged.getValue(ImportFields.NAME)!!
        val initial = current.initial.takeUnless { name != current.name && it == firstLetterOf(current.name) }
        val updated = current.edit(name, current.logoUrl, current.brandColor, initial)
            .describe(ImportFields.attributesOf(merged))
        result.keptEdited += ImportFields.keptCount(now, before, incoming)
        if (updated == current) {
            result.unchanged++
        } else {
            organizationRepository.update(updated)
            result.updated++
        }
        val after = ImportFields.nextSnapshot(now, before, incoming, ImportFields.values(updated))
        if (after != before) organizationImportStore.saveSnapshot(id, after)
        return id
    }

    // 상위 조직 잇기: 그 식별 번호의 조직이 없으면 세고 건너뛴다. 사람이 상위 조직을 바꿨으면(스냅샷과 다르면) 두고,
    // 자기 자신이나 하위 조직 아래로 들어가는 순환 · 미확인 상위는 건너뛴다
    private fun linkParent(id: OrganizationId, parent: OrganizationIdentifier, result: ImportResult) {
        val parentId = organizationImportStore.findIdByIdentifiers(listOf(parent))?.takeIf { it != id }
        if (parentId == null) {
            result.parentsMissing++
            return
        }
        organizationRepository.lockHierarchy()
        val current = organizationRepository.findForUpdate(id) ?: error("Imported organization vanished: $id")
        val before = organizationImportStore.findSnapshot(id).orEmpty()
        when {
            current.parentId == parentId -> Unit
            current.parentId?.toString() != before[ImportFields.PARENT_ID] -> result.keptEdited++
            else -> moveUnder(current, parentId, before, result)
        }
    }

    private fun moveUnder(
        current: Organization,
        parentId: OrganizationId,
        before: ImportSnapshot,
        result: ImportResult,
    ) {
        try {
            relink(current, parentId, before)
        } catch (e: InvalidInputException) {
            log.warn("Import parent skipped {} under {}: {}", current.id, parentId, e.message)
            result.parentsSkipped++
            return
        }
        result.parentsLinked++
    }

    // 가져온 조직을 parentId 아래로 옮기고 지난번 쓴 상위도 바꾼다(다음 가져오기가 사람이 고친 상위로 보지 않게). 계층 잠금은 부르는 쪽이 잡는다.
    // 정리 모드가 직위 아래 단위를 올려 잇는 데도 쓴다(OrganizationPruneService)
    // @throws InvalidInputException 순환이거나 미확인 상위일 때
    fun relink(current: Organization, parentId: OrganizationId, before: ImportSnapshot) {
        val rows = organizationRepository.findWithAncestors(listOf(parentId)).associateBy { it.id }
        val path = generateSequence(rows[parentId]) { it.parentId?.let(rows::get) }.take(rows.size).toList().reversed()
        organizationRepository.update(current.moveUnder(parentId, path))
        organizationImportStore.saveSnapshot(current.id, before + (ImportFields.PARENT_ID to parentId.toString()))
    }

    // 이미 들어간 학교의 NEIS 학교코드와 확인된 학교 본체 이름. 정부기관 가져오기 · 정리가 학교와 겹치는 기관을 가린다(#216)
    fun existingSchools(): Pair<Set<String>, Set<String>> =
        organizationImportStore.findIdentifierValues(OrganizationIdentifierSource.NEIS_SCHOOL_CODE) to
            organizationImportStore.findSchoolNames()

    private fun firstLetterOf(name: String) = String(Character.toChars(name.codePointAt(0)))

    private companion object {
        const val CHUNK_SIZE = 500
        const val PARENT_CHUNK_SIZE = 100
    }
}
