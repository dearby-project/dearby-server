package io.wid.dearby.application.organization.importing

import io.wid.dearby.application.organization.OrganizationService
import io.wid.dearby.application.organization.required.OrganizationImportStore
import io.wid.dearby.application.organization.required.OrganizationRepository
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.organization.Organization
import io.wid.dearby.domain.organization.OrganizationId
import io.wid.dearby.domain.organization.OrganizationIdentifier
import io.wid.dearby.domain.organization.OrganizationKind
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate

// 정리 모드(#216, README "정부기관 정리"): 가져오기 규칙이 바뀌어 이제 넣지 않는 조직을 지운다. 지울 것(targets)은 출처 읽기가 같은 원본 · 같은 규칙으로
// 골라 하위부터 준다. 식별 번호로 찾은 조직이 가져오기가 만든 정부기관(kind GOVERNMENT, import_snapshot 있음)이고 사람이 이름 · 상위 조직 · 로고를
// 고치지 않았을 때만 지운다. 직위(liftChildren)는 아래 단위를 직위의 상위로 먼저 옮긴 뒤 지운다(가져오기가 올려 잇는 것과 같은 결과). 옮길 수 있는
// 하위는 가져오기가 그 직위 아래에 둔 정부기관뿐이고, 사람이 둔 하위가 있으면 직위도 건너뛴다. 이번에 앞서 지운(미리 보기면 지울) 하위는 세지 않는다.
// 프로그램 · 현직업 · 역할 · 역할 부여가 하나라도 있으면 지우지 않고 이유를 남긴다. 앞의 둘은 지우기가 409로 막히고, 역할 · 역할 부여는 조직을 지우면
// 409 없이 함께 지워지기 때문이다. apply가 아니면 아무것도 바꾸지 않고 지울 목록 · 건너뛸 목록만 로그에 남긴다. 행마다 트랜잭션이라 옮긴 뒤 지우기가
// 막히면 옮김도 되돌아간다. 지울 때는 계층 잠금과 조직 행 잠금을 잡은 뒤 세므로 그사이 하위 · 프로그램 · 역할이 새로 붙지 못하고, 이미 있는 조직별
// 직업에 현직업이 붙으면 지우기의 409를 건너뜀으로 센다. 지우기는 관리자 지우기와 같다(로고 정리 포함)
@Service
class OrganizationPruneService(
    private val organizationRepository: OrganizationRepository,
    private val organizationImportStore: OrganizationImportStore,
    private val organizationImportService: OrganizationImportService,
    private val organizationService: OrganizationService,
    private val transactionTemplate: TransactionTemplate,
) {

    private val log = LoggerFactory.getLogger(javaClass)

    fun prune(targets: List<PruneTarget>, apply: Boolean): PruneResult {
        val result = PruneResult()
        val removed = HashSet<OrganizationId>()
        targets.forEach { target ->
            try {
                transactionTemplate.executeWithoutResult { pruneOne(target, apply, removed, result) }
            } catch (e: ConflictException) {
                // 확인과 지우기 사이에 참조가 생긴 경우(관리자 지우기의 409와 같다). 트랜잭션은 되돌아간다
                log.info("Prune skipped {} {} ({}): {}", target.identifier.value, target.label, target.reason, e.code)
                result.skipped++
            } catch (e: InvalidInputException) {
                log.info(
                    "Prune skipped {} {} ({}): {}",
                    target.identifier.value,
                    target.label,
                    target.reason,
                    e.message,
                )
                result.skipped++
            }
        }
        return result
    }

    private fun pruneOne(
        target: PruneTarget,
        apply: Boolean,
        removed: MutableSet<OrganizationId>,
        result: PruneResult,
    ) {
        if (apply) organizationRepository.lockHierarchy()
        val id = organizationImportStore.findIdByIdentifiers(listOf(target.identifier))
        val organization = id?.let {
            if (apply) organizationRepository.findForUpdate(it) else organizationRepository.findById(it)
        }
        if (id == null || organization == null) {
            result.missing++
            return
        }
        val children = organizationImportStore.findChildIds(id).filterNot { it in removed }
        val newParent = organization.parentId.takeIf { target.liftChildren }
        val (lifted, staying) = children.partition { newParent != null && placedByImport(it, id) }
        val references = blockers(id, organization) +
            (if (staying.isEmpty()) emptyMap() else mapOf("children" to staying.size))
        if (references.isNotEmpty()) {
            log.info("Prune skipped {} {} ({}): {}", target.identifier.value, target.label, target.reason, references)
            result.skipped++
            return
        }
        if (apply) liftAndDelete(id, lifted, newParent)
        removed += id
        result.byReason.merge(target.reason, 1, Int::plus)
        result.moved += lifted.size
        log.info(
            "Prune {} {} {} ({}){}",
            if (apply) "deleted" else "would delete",
            target.identifier.value,
            target.label,
            target.reason,
            if (lifted.isEmpty()) "" else ", ${if (apply) "moved" else "would move"} ${lifted.size} children up",
        )
    }

    // 아래 단위를 직위의 상위로 옮긴 뒤 지운다(같은 트랜잭션이라 지우기가 막히면 옮김도 되돌아간다)
    private fun liftAndDelete(id: OrganizationId, lifted: List<OrganizationId>, newParent: OrganizationId?) {
        lifted.forEach { child ->
            val current = organizationRepository.findForUpdate(child) ?: return@forEach
            organizationImportService.relink(
                current,
                newParent!!,
                organizationImportStore.findSnapshot(child).orEmpty(),
            )
        }
        organizationService.delete(id)
    }

    // 지우지 않을 이유: 가져오기가 만든 정부기관이 아니거나, 사람이 이름 · 상위 조직을 고쳤거나 로고를 올렸거나(운영자가 손본 것이라 둔다),
    // 프로그램 · 현직업 · 역할 · 역할 부여가 있다
    private fun blockers(id: OrganizationId, organization: Organization): Map<String, Int> {
        val snapshot = organizationImportStore.findSnapshot(id)
        return when {
            organization.attributes.kind != OrganizationKind.GOVERNMENT -> mapOf("notGovernment" to 1)

            snapshot == null -> mapOf("notImported" to 1)

            snapshot[ImportFields.NAME] != organization.name ||
                snapshot[ImportFields.PARENT_ID] != organization.parentId?.toString() ||
                organization.logoUrl != null -> mapOf("edited" to 1)

            else -> organizationImportStore.countReferences(id)
        }
    }

    // 가져오기가 이 조직 아래에 둔 정부기관(사람이 옮겨 둔 하위는 옮기지 않는다)
    private fun placedByImport(child: OrganizationId, parent: OrganizationId): Boolean =
        organizationRepository.findById(child)?.attributes?.kind == OrganizationKind.GOVERNMENT &&
            organizationImportStore.findSnapshot(child)?.get(ImportFields.PARENT_ID) == parent.toString()
}

// 지울 조직 하나: 식별 번호, 로그에 보일 이름(출처의 전체 이름), 빠진 이유, 아래 단위를 상위로 올려 이을지(직위)
data class PruneTarget(
    val identifier: OrganizationIdentifier,
    val label: String,
    val reason: String,
    val liftChildren: Boolean,
)

// 정리 결과. byReason은 이유별로 지운 수(미리 보기면 지울 수), moved는 직위 아래에서 상위로 옮긴(옮길) 하위 수, skipped는 참조가 있거나
// 사람이 고쳤거나 가져오기가 만든 정부기관이 아니라 건너뛴 수, missing은 원본에서 빠지지만 DB에 없는 수(직위 아래 직위 등 원래 넣지 않던 행과 이미 지운 행)
data class PruneResult(
    val byReason: MutableMap<String, Int> = sortedMapOf(),
    var moved: Int = 0,
    var skipped: Int = 0,
    var missing: Int = 0,
)
