package io.wid.dearby.application.organization.importing

import io.wid.dearby.application.organization.required.OrganizationImportStore
import io.wid.dearby.application.organization.required.OrganizationRepository
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.organization.Address
import io.wid.dearby.domain.organization.Coordinates
import io.wid.dearby.domain.organization.Establishment
import io.wid.dearby.domain.organization.Organization
import io.wid.dearby.domain.organization.OrganizationAttributes
import io.wid.dearby.domain.organization.OrganizationId
import io.wid.dearby.domain.organization.OrganizationIdentifier
import io.wid.dearby.domain.organization.OrganizationKind
import io.wid.dearby.domain.organization.SchoolDetails
import io.wid.dearby.domain.organization.SchoolKind
import io.wid.dearby.domain.organization.SchoolUnit
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

// 공개 데이터 가져오기(#176, docs/api/organization.md "가져오기"). 출처마다 읽은 행을 식별 번호로 맞춰 만들거나 고친다.
// 다시 돌려도 같은 결과다: 같은 식별 번호면 같은 조직이고 값이 같으면 바꾸지 않는다.
// 사람이 고친 값은 덮어쓰지 않는다: 가져오기가 지난번에 쓴 값(ImportSnapshot)과 지금 값이 같은 칸만 새 값으로 바꾼다.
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

    fun import(rows: Sequence<ImportedOrganization>): ImportResult {
        val result = ImportResult()
        val parents = mutableListOf<Pair<OrganizationId, OrganizationIdentifier>>()
        rows.chunked(CHUNK_SIZE).forEach { chunk ->
            transactionTemplate.executeWithoutResult {
                chunk.forEach { row ->
                    val id = upsert(row, result)
                    if (id != null && row.parent != null) parents += id to row.parent
                }
            }
        }
        parents.chunked(CHUNK_SIZE).forEach { chunk ->
            transactionTemplate.executeWithoutResult {
                chunk.forEach { (id, parent) -> linkParent(id, parent, result) }
            }
        }
        return result
    }

    // 행 하나를 만들거나 고친 조직의 id. 이름 · 칸 규칙에 맞지 않는 행은 건너뛰고 null
    private fun upsert(row: ImportedOrganization, result: ImportResult): OrganizationId? {
        val id = organizationImportStore.findIdByIdentifiers(row.identifiers)
        val saved = try {
            when {
                id == null -> create(row, result)
                row.createOnly -> id.also { result.unchanged++ }
                else -> update(id, row, result)
            }
        } catch (e: InvalidInputException) {
            log.warn("Import skipped {}: {}", row.identifiers.first(), e.message)
            result.skipped++
            return null
        }
        row.identifiers.forEach {
            if (!organizationImportStore.addIdentifierIfFree(saved, it)) {
                if (organizationImportStore.findIdByIdentifiers(listOf(it)) != saved) {
                    log.warn("Import identifier conflict {} for {}", it, saved)
                    result.identifierConflicts++
                }
            }
        }
        row.designations.forEach { organizationImportStore.upsertDesignation(saved, it) }
        return saved
    }

    // 빈 조직에서 시작하면 지금 값과 지난번 값이 같아 행의 값이 모두 들어간다
    private fun create(row: ImportedOrganization, result: ImportResult): OrganizationId {
        val blank = Organization.create(UUID.randomUUID(), oneLine(row.name), null, null, null, null)
        val organization = blank.describe(attributesOf(merge(blank, snapshot(blank), row)))
        organizationRepository.create(organization, OffsetDateTime.now(ZoneOffset.UTC), null)
        organizationImportStore.saveSnapshot(organization.id, snapshot(organization))
        result.created++
        return organization.id
    }

    private fun update(id: OrganizationId, row: ImportedOrganization, result: ImportResult): OrganizationId {
        val current = organizationRepository.findForUpdate(id) ?: error("Imported organization vanished: $id")
        val before = organizationImportStore.findSnapshot(id) ?: ImportSnapshot()
        val values = merge(current, before, row)
        val renamed = values.name!! != current.name
        val initial = current.initial.takeUnless { renamed && it == firstLetterOf(current.name) }
        val updated = current.edit(values.name, current.logoUrl, current.brandColor, initial)
            .describe(attributesOf(values))
        result.keptEdited += keptCount(current, before, row)
        if (updated == current) {
            result.unchanged++
        } else {
            organizationRepository.update(updated)
            result.updated++
        }
        val after = nextSnapshot(snapshot(current), before, snapshot(updated))
        if (after != before) organizationImportStore.saveSnapshot(id, after)
        return id
    }

    // 상위 조직 잇기: 그 식별 번호의 조직이 없으면 세고 건너뛴다. 사람이 상위 조직을 바꿨으면(스냅샷과 다르면) 두고,
    // 자기 자신이나 하위 조직 아래로 들어가는 순환은 건너뛴다
    private fun linkParent(id: OrganizationId, parent: OrganizationIdentifier, result: ImportResult) {
        val parentId = organizationImportStore.findIdByIdentifiers(listOf(parent))?.takeIf { it != id }
        if (parentId == null) {
            result.parentsMissing++
            return
        }
        organizationRepository.lockHierarchy()
        val current = organizationRepository.findForUpdate(id) ?: error("Imported organization vanished: $id")
        val before = organizationImportStore.findSnapshot(id) ?: ImportSnapshot()
        when {
            current.parentId == parentId -> Unit
            current.parentId?.toString() != before.parentId -> result.keptEdited++
            else -> moveUnder(current, parentId, before, result)
        }
    }

    private fun moveUnder(
        current: Organization,
        parentId: OrganizationId,
        before: ImportSnapshot,
        result: ImportResult,
    ) {
        val rows = organizationRepository.findWithAncestors(listOf(parentId)).associateBy { it.id }
        val path = generateSequence(rows[parentId]) { it.parentId?.let(rows::get) }.take(rows.size).toList().reversed()
        try {
            organizationRepository.update(current.moveUnder(parentId, path))
        } catch (e: InvalidInputException) {
            log.warn("Import parent skipped {} under {}: {}", current.id, parentId, e.message)
            result.parentsMissing++
            return
        }
        organizationImportStore.saveSnapshot(current.id, before.copy(parentId = parentId.toString()))
        result.parentsLinked++
    }

    // 칸마다: 행에 값이 있고 지금 값이 지난번 가져온 값과 같으면 새 값, 아니면 지금 값
    private fun merge(current: Organization, before: ImportSnapshot, row: ImportedOrganization): ImportSnapshot {
        val now = snapshot(current)
        return ImportSnapshot(
            name = pick(now.name, before.name, oneLine(row.name)),
            parentId = now.parentId,
            kind = pick(now.kind, before.kind, row.kind?.name),
            schoolKind = pick(now.schoolKind, before.schoolKind, row.schoolKind?.name),
            establishment = pick(now.establishment, before.establishment, row.establishment?.name),
            hasMedicalSchool = pick(now.hasMedicalSchool, before.hasMedicalSchool, row.hasMedicalSchool),
            schoolUnit = pick(now.schoolUnit, before.schoolUnit, row.schoolUnit?.name),
            homepageDomain = pick(now.homepageDomain, before.homepageDomain, row.homepageDomain),
            roadAddress = pick(now.roadAddress, before.roadAddress, row.roadAddress?.let(::oneLine)),
            lotAddress = pick(now.lotAddress, before.lotAddress, row.lotAddress?.let(::oneLine)),
            latitude = pick(now.latitude, before.latitude, row.coordinates?.latitude),
            longitude = pick(now.longitude, before.longitude, row.coordinates?.longitude),
        )
    }

    private fun <T> pick(current: T?, before: T?, incoming: T?): T? =
        if (incoming != null && current == before) incoming else current

    // 행에 값이 있는데 사람이 고쳐 두고 바꾸지 않은 칸 수
    private fun keptCount(current: Organization, before: ImportSnapshot, row: ImportedOrganization): Int {
        val now = snapshot(current)
        return listOf(
            Triple(now.name, before.name, oneLine(row.name)),
            Triple(now.kind, before.kind, row.kind?.name),
            Triple(now.homepageDomain, before.homepageDomain, row.homepageDomain),
            Triple(now.roadAddress, before.roadAddress, row.roadAddress),
            Triple(now.lotAddress, before.lotAddress, row.lotAddress),
            Triple(now.latitude, before.latitude, row.coordinates?.latitude),
        ).count { (current, previous, incoming) -> incoming != null && current != previous && current != incoming }
    }

    // 새 스냅샷: 이번에 바꾼 칸(지금 값이 지난번 가져온 값과 같았던 칸)은 새 값, 사람이 고쳐 둔 칸은 지난번 가져온 값 그대로
    private fun nextSnapshot(now: ImportSnapshot, before: ImportSnapshot, written: ImportSnapshot) = ImportSnapshot(
        name = if (now.name == before.name) written.name else before.name,
        parentId = before.parentId,
        kind = if (now.kind == before.kind) written.kind else before.kind,
        schoolKind = if (now.schoolKind == before.schoolKind) written.schoolKind else before.schoolKind,
        establishment = if (now.establishment == before.establishment) written.establishment else before.establishment,
        hasMedicalSchool =
        if (now.hasMedicalSchool == before.hasMedicalSchool) written.hasMedicalSchool else before.hasMedicalSchool,
        schoolUnit = if (now.schoolUnit == before.schoolUnit) written.schoolUnit else before.schoolUnit,
        homepageDomain = if (now.homepageDomain ==
            before.homepageDomain
        ) {
            written.homepageDomain
        } else {
            before.homepageDomain
        },
        roadAddress = if (now.roadAddress == before.roadAddress) written.roadAddress else before.roadAddress,
        lotAddress = if (now.lotAddress == before.lotAddress) written.lotAddress else before.lotAddress,
        latitude = if (now.latitude == before.latitude) written.latitude else before.latitude,
        longitude = if (now.longitude == before.longitude) written.longitude else before.longitude,
    )

    private fun snapshot(organization: Organization) = with(organization.attributes) {
        ImportSnapshot(
            name = organization.name,
            parentId = organization.parentId?.toString(),
            kind = kind?.name,
            schoolKind = school?.kind?.name,
            establishment = school?.establishment?.name,
            hasMedicalSchool = school?.hasMedicalSchool,
            schoolUnit = school?.unit?.name,
            homepageDomain = homepageDomain,
            roadAddress = address?.road,
            lotAddress = address?.lot,
            latitude = coordinates?.latitude,
            longitude = coordinates?.longitude,
        )
    }

    // 학교 세부는 종류가 학교일 때만 둔다(사람이 종류를 바꿨으면 가져온 학교 세부는 버린다)
    private fun attributesOf(values: ImportSnapshot): OrganizationAttributes {
        val kind = values.kind?.let(OrganizationKind::valueOf)
        return OrganizationAttributes(
            kind = kind,
            school = SchoolDetails.of(
                values.schoolKind?.let(SchoolKind::valueOf),
                values.establishment?.let(Establishment::valueOf),
                values.hasMedicalSchool,
                values.schoolUnit?.let(SchoolUnit::valueOf),
            ).takeIf { kind == OrganizationKind.SCHOOL },
            homepageDomain = values.homepageDomain,
            address = Address.of(values.roadAddress, values.lotAddress),
            coordinates = values.latitude?.let { latitude -> values.longitude?.let { Coordinates(latitude, it) } },
        )
    }

    // 출처 글자의 겹친 공백 · 줄바꿈을 공백 하나로
    private fun oneLine(text: String) = text.replace(WHITESPACE, " ").trim()

    private fun firstLetterOf(name: String) = String(Character.toChars(name.codePointAt(0)))

    private companion object {
        const val CHUNK_SIZE = 500
        val WHITESPACE = Regex("\\s+")
    }
}
