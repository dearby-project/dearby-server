package io.wid.dearby.application.affiliation.required

import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.affiliation.Affiliation
import io.wid.dearby.domain.affiliation.ClubRequest
import io.wid.dearby.domain.affiliation.ClubRequestStatus
import io.wid.dearby.domain.affiliation.ProgramRegistration
import io.wid.dearby.domain.organization.OrganizationId
import io.wid.dearby.domain.program.ProgramId
import java.util.UUID

// 소속 · 활동 등록 · 동아리 등록 요청의 저장소(organization_affiliations, program_registrations, club_requests). 구현은 adaptor/persistence
@Suppress("TooManyFunctions") // 표 셋의 읽기 · 쓰기다
interface AffiliationRepository {

    fun findAffiliations(userId: UserId): List<Affiliation>

    fun findAffiliation(userId: UserId, organizationId: OrganizationId): Affiliation?

    // 있으면(회원 · 조직이 같으면) 바꾼다
    fun saveAffiliation(affiliation: Affiliation)

    fun deleteAffiliation(userId: UserId, id: UUID): Boolean

    fun findRegistration(programId: ProgramId): ProgramRegistration?

    fun saveRegistration(registration: ProgramRegistration)

    fun deleteRegistration(programId: ProgramId): Boolean

    // 그 조직과 모든 하위 조직에 등록된 프로그램(등록 순)
    fun findRegisteredPrograms(organizationId: OrganizationId): List<ProgramId>

    // 그 프로그램의 활동에 참가 기록이 하나라도 있는지(등록한 조직을 바꿀 수 있는지)
    fun hasParticipations(programId: ProgramId): Boolean

    // 그 조직이 하위 조직을 가졌는지(최하위인지)
    fun hasChildren(organizationId: OrganizationId): Boolean

    fun findClubRequest(id: UUID, forUpdate: Boolean): ClubRequest?

    fun findClubRequests(userId: UserId?, status: ClubRequestStatus?): List<ClubRequest>

    fun saveClubRequest(request: ClubRequest)

    // 그 회원이 등록을 요청해 승인받은 동아리(첫 활동을 등록할 수 있다)
    fun findApprovedClubs(userId: UserId): Set<OrganizationId>
}
