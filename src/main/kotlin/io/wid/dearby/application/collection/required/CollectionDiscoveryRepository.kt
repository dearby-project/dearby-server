package io.wid.dearby.application.collection.required

import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.collection.CandidateStatus
import io.wid.dearby.domain.collection.CollectionCandidate
import io.wid.dearby.domain.collection.DiscoveryRun
import io.wid.dearby.domain.collection.DiscoveryStatus
import io.wid.dearby.domain.collection.OrgDiscovery
import io.wid.dearby.domain.organization.OrganizationId
import io.wid.dearby.domain.program.ProgramId
import java.time.OffsetDateTime
import java.util.UUID

// 수집 대상 찾기의 저장소(V94). 조직 · 프로그램 표는 읽기만 한다(찾을 조직 고르기 · 이미 있는 시리즈)
@Suppress("TooManyFunctions") // 표마다 읽기 · 쓰기 몇 개씩이다
interface CollectionDiscoveryRepository {

    data class Keywords(val keywords: List<String>, val updatedBy: UserId?, val updatedAt: OffsetDateTime)

    // 찾기에 쓰는 조직 정보. 상위 조직 이름 · 하위 조직 이름(30개까지) · 이미 있는 시리즈.
    // programs는 그 조직 가족(그 조직 · 상위 조직 · 하위 조직)의 프로그램이고 숨긴 것도 든다(그 조직의 것이 먼저).
    // familyHomepageDomains는 가족 조직들의 홈페이지 도메인(그 첫 화면은 시리즈의 공식 사이트로 견주지 않는다)
    data class OrganizationInfo(
        val id: OrganizationId,
        val name: String,
        val kind: String?,
        val homepageDomain: String?,
        val verified: Boolean,
        val parentName: String?,
        val childNames: List<String>,
        val programs: List<KnownProgram>,
        val familyHomepageDomains: List<String>,
    ) {
        // 그 조직 자신의 프로그램 수(가족의 것은 세지 않는다)
        val ownProgramCount: Int get() = programs.count { it.organizationId == id }
    }

    // 이미 있는 시리즈 하나. roundNames는 그 시리즈의 활동(기수) 이름 몇 개(최근에 만든 것부터), hidden은 운영자가 숨긴 시리즈
    data class KnownProgram(
        val id: ProgramId,
        val name: String,
        val kind: String,
        val websiteUrl: String?,
        val organizationId: OrganizationId,
        val organizationName: String,
        val hidden: Boolean,
        val roundNames: List<String>,
    )

    // 찾기 대상 목록의 한 줄
    data class Target(
        val organizationId: OrganizationId,
        val name: String,
        val kind: String?,
        val parentName: String?,
        val programCount: Int,
        val discovery: OrgDiscovery?,
    )

    // 찾기 대상 거르기. status가 NOT_SEARCHED면 상태 행이 없는 조직. q는 이름에 든 글(대소문자 무시)
    data class TargetFilter(val status: DiscoveryStatus?, val excluded: Boolean?, val query: String?)

    fun findKeywords(): Keywords

    fun saveKeywords(keywords: List<String>, by: UserId, at: OffsetDateTime)

    fun findOrganization(id: OrganizationId): OrganizationInfo?

    fun findOrgDiscovery(organizationId: OrganizationId, forUpdate: Boolean): OrgDiscovery?

    fun findOrgDiscoveries(organizationIds: Collection<OrganizationId>): Map<OrganizationId, OrgDiscovery>

    fun saveOrgDiscovery(discovery: OrgDiscovery)

    // 운영자가 요청한(QUEUED) 조직 가운데 가장 먼저 요청된 것(잠금, 다른 확인이 가져간 행은 건너뛴다)
    fun lockRequested(): OrganizationId?

    // 자동 찾기로 고를 다음 조직: 찾기 대상 가운데 상태 행이 없는 것, 또는 실패(FAILED)가 maxFailures번보다 적고 retryBefore 전에 실패한 것.
    // 프로그램이 있는 조직 → 연합동아리 → 나머지, 같으면 먼저 만든 조직부터
    fun nextAutoTarget(retryBefore: OffsetDateTime, maxFailures: Int): OrganizationId?

    // startedBefore 전에 시작해 아직 RUNNING인 실행과 그 조직 상태를 FAILED로 닫는다
    fun failStaleRuns(startedBefore: OffsetDateTime, now: OffsetDateTime): Int

    fun createRun(run: DiscoveryRun)

    fun updateRun(run: DiscoveryRun)

    fun findRun(id: UUID): DiscoveryRun?

    fun findRuns(organizationId: OrganizationId?, offset: Long, limit: Int): List<DiscoveryRun>

    fun countRuns(organizationId: OrganizationId?): Int

    fun findRunsByIds(ids: Collection<UUID>): Map<UUID, DiscoveryRun>

    fun findCandidatesOf(organizationId: OrganizationId): List<CollectionCandidate>

    fun findCandidate(id: UUID, forUpdate: Boolean): CollectionCandidate?

    fun createCandidate(candidate: CollectionCandidate)

    fun updateCandidate(candidate: CollectionCandidate)

    fun findCandidates(
        organizationId: OrganizationId?,
        status: CandidateStatus?,
        offset: Long,
        limit: Int,
    ): List<CollectionCandidate>

    fun countCandidates(organizationId: OrganizationId?, status: CandidateStatus?): Int

    fun countCandidatesByOrganization(
        organizationIds: Collection<OrganizationId>,
    ): Map<OrganizationId, Map<CandidateStatus, Int>>

    fun countCandidatesByStatus(): Map<CandidateStatus, Int>

    fun findTargets(filter: TargetFilter, offset: Long, limit: Int): List<Target>

    fun countTargets(filter: TargetFilter): Int

    // 찾기 대상의 상태별 수(NOT_SEARCHED 포함)와 제외 수
    fun countTargetsByStatus(): Map<DiscoveryStatus, Int>

    fun countExcluded(): Int

    // 이름 · 종류 · 공식 사이트(프로그램 이름 표시용)
    fun findProgramNames(ids: Collection<ProgramId>): Map<ProgramId, String>

    fun findOrganizationNames(ids: Collection<OrganizationId>): Map<OrganizationId, String>
}
