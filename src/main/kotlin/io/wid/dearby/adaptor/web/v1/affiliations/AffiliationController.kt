package io.wid.dearby.adaptor.web.v1.affiliations

import io.wid.dearby.adaptor.web.v1.activities.ActivitySummaryResponse
import io.wid.dearby.adaptor.web.v1.organization.OrganizationSummaryResponse
import io.wid.dearby.adaptor.web.v1.programs.ProgramResponse
import io.wid.dearby.application.affiliation.AffiliationService
import io.wid.dearby.application.affiliation.ClubAffiliation
import io.wid.dearby.application.affiliation.ClubRequestDraft
import io.wid.dearby.application.affiliation.RegistrationView
import io.wid.dearby.application.affiliation.VerifiedAffiliation
import io.wid.dearby.application.organization.OrganizationDetail
import io.wid.dearby.domain.affiliation.ClubRequest
import io.wid.dearby.domain.affiliation.ClubRequestStatus
import io.wid.dearby.domain.profile.Profile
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
import java.time.OffsetDateTime
import java.util.UUID

// 소속 인증과 활동 등록, 동아리 등록 요청(docs/api/affiliation.md)
@RestController
@RequestMapping("/v1")
class AffiliationController(private val affiliationService: AffiliationService) {

    @RolesAllowed(UserRole.Name.USER)
    @GetMapping("/affiliations/me")
    fun mine(user: User): MyAffiliationsResponse {
        val mine = affiliationService.mine(user)
        return MyAffiliationsResponse(
            mine.verified.map(AffiliationResponse::from),
            mine.clubs.map(ClubAffiliationResponse::from),
        )
    }

    // 기관 이메일로 인증(다시 인증도 같다). 본문의 idToken은 Firebase 이메일 링크 로그인의 ID 토큰
    @RolesAllowed(UserRole.Name.USER)
    @PostMapping("/affiliations")
    fun verify(@RequestBody request: AffiliationRequest, user: User) =
        AffiliationResponse.from(affiliationService.verify(user, request.organizationId, request.idToken))

    @RolesAllowed(UserRole.Name.USER)
    @DeleteMapping("/affiliations/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun remove(@PathVariable id: UUID, user: User) = affiliationService.remove(user, id)

    // 프로그램의 조직 등록. 없으면 204
    @PermitAll
    @GetMapping("/programs/{id}/registration")
    fun registration(@PathVariable id: UUID, user: User?): ResponseEntity<RegistrationResponse> =
        affiliationService.registration(id, user)?.let { ResponseEntity.ok(RegistrationResponse.from(it)) }
            ?: ResponseEntity.noContent().build()

    @RolesAllowed(UserRole.Name.USER, UserRole.Name.ADMIN)
    @PutMapping("/programs/{id}/registration")
    fun register(@PathVariable id: UUID, @RequestBody request: RegistrationRequest, user: User) =
        RegistrationResponse.from(affiliationService.register(user, id, request.organizationId))

    @RolesAllowed(UserRole.Name.USER, UserRole.Name.ADMIN)
    @DeleteMapping("/programs/{id}/registration")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun unregister(@PathVariable id: UUID, user: User) = affiliationService.unregister(user, id)

    // 조직 페이지의 "소속 회원이 연 활동": 이 조직과 하위 조직에 등록된 공개 프로그램
    @PermitAll
    @GetMapping("/organizations/{id}/registered-programs")
    fun registeredPrograms(@PathVariable id: UUID): RegisteredProgramsResponse {
        val items = affiliationService.registeredPrograms(id).map(ProgramResponse::from)
        return RegisteredProgramsResponse(items, items.size)
    }

    @RolesAllowed(UserRole.Name.USER)
    @PostMapping("/club-requests")
    @ResponseStatus(HttpStatus.CREATED)
    fun requestClub(@RequestBody request: ClubRequestRequest, user: User) = responses(
        listOf(
            affiliationService.requestClub(
                user,
                ClubRequestDraft(request.name, request.description, request.officialUrl, request.parentOrganizationId),
            ),
        ),
    ).single()

    @RolesAllowed(UserRole.Name.USER)
    @GetMapping("/club-requests/me")
    fun myClubRequests(user: User) = ClubRequestListResponse(responses(affiliationService.myClubRequests(user)))

    // 운영자: 요청 목록
    @RolesAllowed(UserRole.Name.ADMIN)
    @GetMapping("/club-requests")
    fun clubRequests(@RequestParam("status", required = false) status: ClubRequestStatus?) =
        ClubRequestListResponse(responses(affiliationService.clubRequests(status)))

    // 운영자: 승인(동아리를 만들거나 이미 있는 동아리를 단다) · 거절
    @RolesAllowed(UserRole.Name.ADMIN)
    @PutMapping("/club-requests/{id}/decision")
    fun decide(@PathVariable id: UUID, @RequestBody request: ClubDecisionRequest, user: User) = responses(
        listOf(affiliationService.decideClub(user, id, request.approved, request.organizationId, request.reason)),
    ).single()

    // 요청마다 요청한 회원(id · 핸들 · 닉네임)을 붙인 응답
    private fun responses(requests: List<ClubRequest>): List<ClubRequestResponse> {
        val requesters = affiliationService.requesters(requests)
        return requests.map { ClubRequestResponse.from(it, requesters[it.userId]) }
    }
}

data class AffiliationRequest(val organizationId: UUID, val idToken: String? = null)

data class RegistrationRequest(val organizationId: UUID)

data class ClubRequestRequest(
    val name: String,
    val description: String? = null,
    val officialUrl: String,
    val parentOrganizationId: UUID? = null,
)

data class ClubDecisionRequest(val approved: Boolean, val organizationId: UUID? = null, val reason: String? = null)

// 조직 요약에 상위 이름 사슬을 붙인 것
private fun summary(detail: OrganizationDetail) = OrganizationSummaryResponse.from(
    detail.organization.copy(
        ancestorNames = detail.ancestors.map {
            it.organization.name
        },
    ),
)

data class AffiliationResponse(
    val id: UUID,
    val organization: OrganizationSummaryResponse,
    val emailDomain: String,
    val verifiedAt: OffsetDateTime,
    val expiresAt: OffsetDateTime,
    val expired: Boolean,
) {
    companion object {
        fun from(view: VerifiedAffiliation) = with(view.affiliation) {
            AffiliationResponse(id, summary(view.organization), emailDomain, verifiedAt, expiresAt, view.expired)
        }
    }
}

// 동아리 참가 기록으로 생긴 소속: 동아리, 그 회차(활동 요약. 프로필의 "○○ 동아리 26기"), 본인 기록인지
data class ClubAffiliationResponse(
    val organization: OrganizationSummaryResponse,
    val activity: ActivitySummaryResponse,
    val selfRecorded: Boolean,
) {
    companion object {
        fun from(club: ClubAffiliation) = ClubAffiliationResponse(
            summary(club.organization),
            ActivitySummaryResponse.from(club.participation.activity),
            club.selfRecorded,
        )
    }
}

data class MyAffiliationsResponse(val verified: List<AffiliationResponse>, val clubs: List<ClubAffiliationResponse>)

data class RegistrationResponse(val organization: OrganizationSummaryResponse, val registeredAt: OffsetDateTime) {
    companion object {
        fun from(view: RegistrationView) =
            RegistrationResponse(summary(view.organization), view.registration.registeredAt)
    }
}

data class RegisteredProgramsResponse(val items: List<ProgramResponse>, val totalCount: Int)

data class ClubRequestResponse(
    val id: UUID,
    val name: String,
    val description: String?,
    val officialUrl: String,
    val parentOrganizationId: UUID?,
    val status: ClubRequestStatus,
    val organizationId: UUID?,
    val reason: String?,
    val createdAt: OffsetDateTime,
    val decidedAt: OffsetDateTime?,
    val requester: ClubRequesterResponse,
) {
    companion object {
        fun from(request: ClubRequest, profile: Profile?) = with(request) {
            ClubRequestResponse(
                id, name, description, officialUrl, parentOrganizationId, status, organizationId, reason, createdAt,
                decidedAt, ClubRequesterResponse(userId, profile?.handle, profile?.name),
            )
        }
    }
}

// 요청한 회원. id는 계정 id다(운영자 화면의 회원 찾기에 쓴다). 프로필이 없거나 탈퇴했으면 handle · name이 null이다
data class ClubRequesterResponse(val id: UUID, val handle: String?, val name: String?)

data class ClubRequestListResponse(val items: List<ClubRequestResponse>)
