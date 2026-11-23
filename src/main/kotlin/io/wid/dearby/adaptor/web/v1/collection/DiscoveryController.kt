package io.wid.dearby.adaptor.web.v1.collection

import io.wid.dearby.application.collection.CollectionCandidateService
import io.wid.dearby.application.collection.CollectionDiscoveryService
import io.wid.dearby.domain.collection.CandidateStatus
import io.wid.dearby.domain.collection.CollectionCandidate
import io.wid.dearby.domain.collection.DiscoveryStatus
import io.wid.dearby.domain.user.User
import io.wid.dearby.domain.user.UserRole
import jakarta.annotation.security.PermitAll
import jakarta.annotation.security.RolesAllowed
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

// 수집 대상 찾기의 운영자 API(docs/api/collection.md "수집 대상 찾기"). 모두 운영자(ADMIN)만:
// 키워드, 전체 현황, 찾기 대상 조직 목록 · 조직 하나 · 다시 찾기 · 제외 풀기, 찾기 실행 기록, 후보 목록 · 시리즈로 만들기 · 버리기
@RestController
@RequestMapping("/v1/collection")
@RolesAllowed(UserRole.Name.ADMIN)
@Suppress("TooManyFunctions") // 엔드포인트마다 하나다
class DiscoveryController(
    private val discoveryService: CollectionDiscoveryService,
    private val candidateService: CollectionCandidateService,
    private val people: CollectionPeople,
) {

    @GetMapping("/discovery/keywords")
    fun keywords() = discoveryService.keywords().let {
        DiscoveryKeywordsResponse.from(it, people.of(listOf(it.updatedBy)))
    }

    @PutMapping("/discovery/keywords")
    fun saveKeywords(@RequestBody request: DiscoveryKeywordsRequest, user: User) =
        discoveryService.saveKeywords(request.keywords, user.id)
            .let { DiscoveryKeywordsResponse.from(it, people.of(listOf(it.updatedBy))) }

    @GetMapping("/discovery/overview")
    fun overview() = DiscoveryOverviewResponse.from(discoveryService.overview())

    @GetMapping("/discovery/organizations")
    fun targets(
        @RequestParam("status", required = false) status: DiscoveryStatus?,
        @RequestParam("excluded", required = false) excluded: Boolean?,
        @RequestParam("q", required = false) query: String?,
        @RequestParam("page", defaultValue = "0") page: Int,
        @RequestParam("size", defaultValue = "50") size: Int,
    ): DiscoveryTargetPageResponse {
        val result = discoveryService.targets(status, excluded, query, page, size)
        val people = people.of(
            result.items.flatMap { listOf(it.target.discovery?.requestedBy, it.lastRun?.requestedBy) },
        )
        return DiscoveryTargetPageResponse(
            result.items.map {
                DiscoveryTargetResponse.from(it, people)
            },
            result.totalCount,
        )
    }

    @GetMapping("/discovery/organizations/{id}")
    fun organization(@PathVariable("id") id: UUID) = organizationResponse(discoveryService.organization(id))

    // 다시 찾기(= 지금 찾기). 다음 확인(기본 15초) 때 배치가 가져간다
    @PostMapping("/discovery/organizations/{id}/requests")
    fun request(@PathVariable("id") id: UUID, user: User) = organizationResponse(discoveryService.request(id, user.id))

    @DeleteMapping("/discovery/organizations/{id}/exclusion")
    fun unexclude(@PathVariable("id") id: UUID) = organizationResponse(discoveryService.unexclude(id))

    @GetMapping("/discovery/runs")
    fun runs(
        @RequestParam("organizationId", required = false) organizationId: UUID?,
        @RequestParam("page", defaultValue = "0") page: Int,
        @RequestParam("size", defaultValue = "20") size: Int,
    ): DiscoveryRunPageResponse {
        val (runs, total) = discoveryService.runs(organizationId, page, size)
        val names = discoveryService.organizationNames(runs.map { it.organizationId })
        val people = people.of(runs.map { it.requestedBy })
        return DiscoveryRunPageResponse(
            runs.map { DiscoveryRunResponse.from(it, names[it.organizationId], people) },
            total,
        )
    }

    @GetMapping("/discovery/runs/{id}")
    fun run(@PathVariable("id") id: UUID) = discoveryService.run(id).let { run ->
        DiscoveryRunResponse.from(
            run,
            discoveryService.organizationNames(listOf(run.organizationId))[run.organizationId],
            people.of(listOf(run.requestedBy)),
        )
    }

    @GetMapping("/candidates")
    fun candidates(
        @RequestParam("organizationId", required = false) organizationId: UUID?,
        @RequestParam("status", required = false) status: CandidateStatus?,
        @RequestParam("page", defaultValue = "0") page: Int,
        @RequestParam("size", defaultValue = "50") size: Int,
    ): CandidatePageResponse {
        val (candidates, total) = discoveryService.candidates(organizationId, status, page, size)
        return CandidatePageResponse(responses(candidates), total)
    }

    @GetMapping("/candidates/{id}")
    fun candidate(@PathVariable("id") id: UUID) = responses(listOf(discoveryService.candidate(id))).single()

    // 시리즈로 만들기: 프로그램을 만들고 수집을 켠다
    @PostMapping("/candidates/{id}/approve")
    fun approve(
        @PathVariable("id") id: UUID,
        @RequestBody(required = false) request: ApproveCandidateRequest?,
        user: User,
    ) = responses(
        listOf(candidateService.approve(user, id, (request ?: ApproveCandidateRequest()).toApproval())),
    ).single()

    @PostMapping("/candidates/{id}/dismiss")
    fun dismiss(@PathVariable("id") id: UUID, user: User) =
        responses(listOf(candidateService.dismiss(user, id))).single()

    private fun organizationResponse(view: CollectionDiscoveryService.OrganizationView) =
        DiscoveryOrganizationResponse.from(
            view,
            people.of(
                listOf(view.target.target.discovery?.requestedBy) + view.runs.map { it.requestedBy } +
                    view.candidates.map { it.decidedBy },
            ),
        )

    private fun responses(candidates: List<CollectionCandidate>): List<CandidateResponse> {
        val orgNames = discoveryService.organizationNames(candidates.map { it.organizationId })
        val programNames = discoveryService.programNames(candidates.mapNotNull { it.programId })
        val people = people.of(candidates.map { it.decidedBy })
        return candidates.map {
            CandidateResponse.from(it, orgNames[it.organizationId], it.programId?.let(programNames::get), people)
        }
    }
}

// 수집 대상 찾기의 배치 API(docs/api/collection.md "배치 API"). 서비스 토큰(X-Collector-Token)으로 부른다
@RestController
@RequestMapping("/v1/collector/discoveries")
@PermitAll
class CollectorDiscoveryController(private val discoveryService: CollectionDiscoveryService) {

    // 찾을 조직 하나를 가져간다. auto면 운영자 요청이 없을 때 자동 찾기 차례의 조직도. 없으면 204
    @PostMapping("/claim")
    fun claim(
        @Suppress("UNUSED_PARAMETER") client: CollectorClient,
        @RequestParam("auto", defaultValue = "false") auto: Boolean,
    ): ResponseEntity<DiscoveryTaskResponse> = discoveryService.claim(auto)
        ?.let { ResponseEntity.ok(DiscoveryTaskResponse.from(it)) }
        ?: ResponseEntity.noContent().build()

    @PostMapping("/{id}/candidates")
    @ResponseStatus(HttpStatus.CREATED)
    fun submit(
        @Suppress("UNUSED_PARAMETER") client: CollectorClient,
        @PathVariable("id") id: UUID,
        @RequestBody request: SubmitCandidateRequest,
    ) = SubmitCandidateResponse.from(discoveryService.submit(id, request.toSubmission()))

    @PostMapping("/{id}/finish")
    fun finish(
        @Suppress("UNUSED_PARAMETER") client: CollectorClient,
        @PathVariable("id") id: UUID,
        @RequestBody request: FinishDiscoveryRequest,
    ) = DiscoveryRunResponse.from(
        discoveryService.finish(id, request.status, request.rejectedCount, request.error, request.model, request.stats),
        null,
        People(),
    )
}
