package io.wid.dearby.application.affiliation

import io.wid.dearby.application.affiliation.required.AffiliationRepository
import io.wid.dearby.application.authority.AuthorityService
import io.wid.dearby.application.contactverification.ContactVerificationService
import io.wid.dearby.application.notification.NotificationDraft
import io.wid.dearby.application.notification.NotificationService
import io.wid.dearby.application.organization.OrganizationDetail
import io.wid.dearby.application.organization.OrganizationDraft
import io.wid.dearby.application.organization.OrganizationService
import io.wid.dearby.application.participation.ParticipationService
import io.wid.dearby.application.participation.ParticipationView
import io.wid.dearby.application.profile.ProfileService
import io.wid.dearby.application.program.ProgramService
import io.wid.dearby.application.program.ProgramView
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.ForbiddenException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.affiliation.Affiliation
import io.wid.dearby.domain.affiliation.ClubRequest
import io.wid.dearby.domain.affiliation.ClubRequestStatus
import io.wid.dearby.domain.affiliation.ProgramRegistration
import io.wid.dearby.domain.authority.Permission
import io.wid.dearby.domain.authority.Scope
import io.wid.dearby.domain.notification.Notification
import io.wid.dearby.domain.notification.NotificationType
import io.wid.dearby.domain.organization.OrganizationId
import io.wid.dearby.domain.organization.OrganizationKind
import io.wid.dearby.domain.participation.ApprovalStatus
import io.wid.dearby.domain.profile.Profile
import io.wid.dearby.domain.program.ProgramId
import io.wid.dearby.domain.program.ProgramVisibility
import io.wid.dearby.domain.user.User
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionTemplate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.util.Optional
import java.util.UUID

// 소속 인증과 활동 등록, 동아리 등록 요청(docs/api/affiliation.md, 계약 02 "조직"의 "소속" · "활동 등록" · "동아리").
// contactverification(이메일 링크 토큰 확인) · organization · program · participation · authority를 한 방향으로 부르고 그쪽은 이것을 모른다.
// - 소속: 기관 이메일(Firebase 이메일 링크, 프로필 이메일 인증과 같은 길)로 최하위 조직에 소속을 남긴다. 1년마다 다시 인증한다.
// - 동아리의 소속은 인증하지 않고 참가 기록으로 대신한다: 그 동아리의 프로그램에 확정됐거나 수료한 회원(본인 기록은 "본인이 기록함")
// - 활동 등록: 사용자가 연 프로그램을 소속된 최하위 조직 하나에 등록한다("소속 회원이 연 활동")
@Service
@Suppress("TooManyFunctions", "LongParameterList") // 소속 · 등록 · 동아리 요청의 동작마다 하나다
class AffiliationService(
    private val affiliationRepository: AffiliationRepository,
    private val contactVerificationService: ContactVerificationService,
    private val organizationService: OrganizationService,
    private val programService: ProgramService,
    private val participationService: ParticipationService,
    private val authorityService: AuthorityService,
    private val profileService: ProfileService,
    private val notificationService: NotificationService,
    private val transactionTemplate: TransactionTemplate,
) {

    // 내 소속: 이메일로 인증한 것(기한이 지난 것도 expired로)과 동아리 참가 기록으로 생긴 것
    @Transactional(readOnly = true)
    fun mine(user: User): MyAffiliations {
        val now = now()
        val verified = affiliationRepository.findAffiliations(user.id)
        val details = organizationService.findDetails(verified.map { it.organizationId })
        return MyAffiliations(
            verified.mapNotNull { a -> details[a.organizationId]?.let { VerifiedAffiliation(a, it, !a.active(now)) } },
            clubAffiliations(user.id),
        )
    }

    /**
     * 기관 이메일로 소속을 인증한다(이미 있으면 다시 인증해 기한을 1년 뒤로). 조직은 확인된 최하위 조직이고 동아리가 아니어야 한다.
     * 인증한 주소의 도메인이 그 조직이나 상위 조직의 홈페이지 도메인(또는 그 하위 도메인)과 맞아야 한다.
     * @throws NotFoundException 없는 조직
     * @throws InvalidInputException 최하위가 아님(ORGANIZATION_NOT_LEAF), 동아리(CLUB_USES_PARTICIPATION), 도메인이 맞지 않음
     *   (EMAIL_DOMAIN_MISMATCH), 토큰 오류(EMAIL_TOKEN_INVALID · EMAIL_TOKEN_ALREADY_USED)
     * @throws ConflictException 그 조직과 상위 조직에 홈페이지 도메인이 없음(ORGANIZATION_HAS_NO_DOMAIN)
     */
    @Throws(NotFoundException::class, InvalidInputException::class, ConflictException::class)
    fun verify(user: User, organizationId: OrganizationId, idToken: String?): VerifiedAffiliation {
        val detail = organizationService.get(organizationId)
        if (detail.organization.organization.attributes.kind == OrganizationKind.CLUB) {
            throw InvalidInputException(
                "동아리는 참가 기록으로 소속이 생깁니다",
                "Club affiliation: $organizationId",
                "CLUB_USES_PARTICIPATION",
            )
        }
        if (affiliationRepository.hasChildren(organizationId)) throw notLeaf(organizationId)
        val domains = (detail.ancestors + detail.organization).mapNotNull { it.organization.attributes.homepageDomain }
        if (domains.isEmpty()) {
            throw ConflictException(
                "이 조직은 이메일로 인증할 수 없습니다",
                "Organization without domain: $organizationId",
                "ORGANIZATION_HAS_NO_DOMAIN",
            )
        }
        val affiliation = contactVerificationService.withVerifiedEmail(user.id, idToken) { email ->
            val domain = Affiliation.domainOf(email)?.takeIf { Affiliation.matches(it, domains) }
                ?: throw InvalidInputException(
                    "이 조직의 이메일 주소가 아닙니다",
                    "Email domain mismatch: $organizationId",
                    "EMAIL_DOMAIN_MISMATCH",
                )
            val at = now()
            val saved = affiliationRepository.findAffiliation(user.id, organizationId)?.renewed(domain, at)
                ?: Affiliation.verified(UUID.randomUUID(), user.id, organizationId, domain, at)
            affiliationRepository.saveAffiliation(saved)
            affiliationRepository.findAffiliation(user.id, organizationId)!!
        }
        return VerifiedAffiliation(affiliation, detail, false)
    }

    // 소속을 지운다(내 것만). 없으면 404
    @Transactional
    fun remove(user: User, id: UUID) {
        if (!affiliationRepository.deleteAffiliation(user.id, id)) {
            throw NotFoundException("소속을 찾을 수 없습니다", "Affiliation not found: $id", "AFFILIATION_NOT_FOUND")
        }
    }

    // 그 프로그램의 등록(없으면 null). 프로그램을 볼 수 있으면 누구나
    @Transactional(readOnly = true)
    fun registration(programId: ProgramId, viewer: User?): RegistrationView? {
        programService.get(programId, viewer)
        return affiliationRepository.findRegistration(programId)?.let { registration ->
            organizationService.findDetails(listOf(registration.organizationId))[registration.organizationId]
                ?.let { RegistrationView(registration, it) }
        }
    }

    /**
     * 사용자가 연 프로그램을 조직에 등록한다(있으면 바꾼다). 운영자이거나 그 프로그램의 program.edit이 있어야 하고, 운영자가 아니면 부르는 사람이
     * 그 조직에 지금 소속돼 있어야 한다(이메일로 인증한 최하위 조직, 동아리면 아래 "동아리에 등록할 수 있는 회원"). 참가 기록이 생긴 뒤에는 바꾸거나
     * 뗄 수 없다(운영자는 뗀다).
     * @throws ConflictException 조직이 연 프로그램(ORGANIZATION_PROGRAM), 참가 기록이 있음(REGISTRATION_LOCKED)
     * @throws ForbiddenException 권한이 없거나 그 조직에 소속되지 않음(NOT_AFFILIATED)
     * @throws InvalidInputException 최하위 조직이 아님(ORGANIZATION_NOT_LEAF)
     */
    @Throws(NotFoundException::class, ConflictException::class, ForbiddenException::class, InvalidInputException::class)
    @Transactional
    fun register(user: User, programId: ProgramId, organizationId: OrganizationId): RegistrationView {
        val program = editableUserProgram(user, programId)
        val organization = organizationService.get(organizationId)
        if (affiliationRepository.hasChildren(organizationId)) throw notLeaf(organizationId)
        if (!authorityService.isAdmin(user) && !canRegister(user.id, organization)) {
            throw ForbiddenException(
                "소속된 조직에만 등록할 수 있습니다",
                "Not affiliated: ${user.id} $organizationId",
                "NOT_AFFILIATED",
            )
        }
        val current = affiliationRepository.findRegistration(program.program.id)
        if (current?.organizationId != organizationId) requireUnlocked(programId)
        val registration = ProgramRegistration(programId, organizationId, user.id, now())
        affiliationRepository.saveRegistration(registration)
        return RegistrationView(registration, organization)
    }

    // 등록을 뗀다. 참가 기록이 있으면 운영자만(계약 "맞지 않는 활동은 운영자가 등록을 해제")
    @Throws(NotFoundException::class, ConflictException::class, ForbiddenException::class)
    @Transactional
    fun unregister(user: User, programId: ProgramId) {
        editableUserProgram(user, programId)
        if (!authorityService.isAdmin(user)) requireUnlocked(programId)
        affiliationRepository.deleteRegistration(programId)
    }

    // 그 조직과 모든 하위 조직에 등록된 프로그램 가운데 공개(PUBLIC)이고 열리는 것(조직 페이지의 "소속 회원이 연 활동")
    @Transactional(readOnly = true)
    fun registeredPrograms(organizationId: OrganizationId): List<ProgramView> {
        organizationService.get(organizationId)
        val ids = affiliationRepository.findRegisteredPrograms(organizationId)
        val programs = programService.find(ids, LocalDateTime.now(SEOUL).truncatedTo(ChronoUnit.MINUTES))
        return ids.mapNotNull(programs::get).filter { it.viewable && it.program.visibility == ProgramVisibility.PUBLIC }
    }

    // 동아리 등록 요청(이름, 소개, 공식 링크, 교내 동아리면 상위 조직)
    @Throws(InvalidInputException::class, NotFoundException::class)
    @Transactional
    fun requestClub(user: User, draft: ClubRequestDraft): ClubRequest {
        draft.parentOrganizationId?.let { organizationService.get(it) }
        val request = ClubRequest.request(
            UUID.randomUUID(),
            user.id,
            draft.name,
            draft.description,
            draft.officialUrl,
            draft.parentOrganizationId,
            now(),
        )
        affiliationRepository.saveClubRequest(request)
        return request
    }

    @Transactional(readOnly = true)
    fun myClubRequests(user: User): List<ClubRequest> = affiliationRepository.findClubRequests(user.id, null)

    // 요청한 회원의 프로필(응답의 requester). 프로필이 없거나 탈퇴했으면 그 사람은 빠진다
    @Transactional(readOnly = true)
    fun requesters(requests: List<ClubRequest>): Map<UserId, Profile> =
        requests.map { it.userId }.distinct().mapNotNull { profileService.findProfile(it) }.associateBy { it.userId }

    // 운영자: 요청 목록(최근 순, 500개까지)
    @Transactional(readOnly = true)
    fun clubRequests(status: ClubRequestStatus?): List<ClubRequest> =
        affiliationRepository.findClubRequests(null, status)

    /**
     * 운영자의 결정. 승인이면 동아리 조직(kind CLUB, 상위는 요청의 대학)을 만들거나, 이미 등록된 동아리(organizationId)를 단다. 거절이면 사유를 남긴다.
     * 요청한 회원은 승인된 동아리에 첫 활동을 등록할 수 있다.
     * @throws ConflictException 이미 결정한 요청(CLUB_REQUEST_DECIDED)
     * @throws InvalidInputException 이미 있는 조직이 동아리가 아님(organizationId)
     */
    @Throws(NotFoundException::class, ConflictException::class, InvalidInputException::class)
    fun decideClub(admin: User, id: UUID, approved: Boolean, existing: OrganizationId?, reason: String?): ClubRequest {
        val pending = affiliationRepository.findClubRequest(id, forUpdate = false) ?: throw clubRequestNotFound(id)
        if (pending.status != ClubRequestStatus.PENDING) pending.decided(approved, null, reason, admin.id, now())
        if ((reason?.length ?: 0) > ClubRequest.REASON_MAX) throw InvalidInputException("요청 값이 올바르지 않습니다: reason")
        val organizationId = when {
            !approved -> null

            existing != null -> existing.also {
                val kind = organizationService.get(it).organization.organization.attributes.kind
                if (kind != OrganizationKind.CLUB) throw InvalidInputException("요청 값이 올바르지 않습니다: organizationId")
            }

            // 조직 만들기는 업로드를 붙이는 쪽이라 트랜잭션 밖에서 부른다(README "upload")
            else -> organizationService.create(
                admin.id,
                OrganizationDraft(
                    name = pending.name,
                    parentId = pending.parentOrganizationId,
                    logoUrl = null,
                    brandColor = null,
                    initial = null,
                    kind = Optional.of(OrganizationKind.CLUB),
                ),
            ).organization.organization.id
        }
        val decided = checkNotNull(
            transactionTemplate.execute {
                val request =
                    affiliationRepository.findClubRequest(id, forUpdate = true) ?: throw clubRequestNotFound(id)
                val decided = request.decided(approved, organizationId, reason, admin.id, now())
                affiliationRepository.saveClubRequest(decided)
                decided
            },
        )
        // 결정을 커밋한 뒤 요청한 회원에게 알린다(알림 남기기는 트랜잭션 밖에서 부른다)
        notificationService.notify(decided.userId, clubRequestResult(decided))
        return decided
    }

    // 동아리 등록 요청의 결과 알림. 승인이면 누르면 그 동아리(data.organizationId), 거절이면 사유를 함께 적는다
    private fun clubRequestResult(request: ClubRequest): NotificationDraft {
        val approved = request.status == ClubRequestStatus.APPROVED
        val result = if (approved) "승인됐어요" else "거절됐어요"
        val reason = request.reason?.takeIf { !approved && it.isNotBlank() }
        val message = "${request.name} 등록 요청이 $result" + (reason?.let { ": $it" } ?: "")
        return NotificationDraft(
            type = NotificationType.CLUB_REQUEST_RESULT,
            subject = request.name,
            message = message.take(Notification.MAX_MESSAGE_LENGTH),
            pushTitle = "${request.name} 등록 요청이 $result",
            pushBody = reason ?: if (approved) "동아리에 첫 활동을 등록할 수 있어요" else "자세한 것은 요청 목록에서 볼 수 있어요",
            data = buildMap {
                put("clubRequestId", request.id.toString())
                put("result", request.status.name)
                request.organizationId?.let { put("organizationId", it.toString()) }
            },
        )
    }

    // 동아리에 등록할 수 있는 회원([미정 D-49]): 그 동아리의 프로그램(조직 프로그램이거나 그 동아리에 등록된 프로그램)에 참가 중이거나
    // 수료한 회원(호스트가 확정한 기록과 본인 기록 모두, 계약 05 "지난 활동 추가" 2026-11-17 "본인 기록은 … 동아리 등록 자격에 쓰입니다"),
    // 또는 그 동아리 등록을 요청해 승인받은 회원. 동아리가 아닌 조직은 이메일로 인증한 지금 소속이 있어야 한다
    private fun canRegister(userId: UserId, organization: OrganizationDetail): Boolean {
        val id = organization.organization.organization.id
        if (organization.organization.organization.attributes.kind != OrganizationKind.CLUB) {
            return affiliationRepository.findAffiliation(userId, id)?.active(now()) == true
        }
        if (id in affiliationRepository.findApprovedClubs(userId)) return true
        return clubAffiliations(userId).any { it.organization.organization.organization.id == id }
    }

    // 동아리 참가 기록으로 생긴 소속: 동아리 프로그램(조직 프로그램이거나 동아리에 등록된 프로그램)의 참가자(확정 · 본인 기록의 참가자)와 수료자
    private fun clubAffiliations(userId: UserId): List<ClubAffiliation> {
        val views = participationService.all(userId).filter {
            it.state.participant ||
                it.participation.completion != null
        }
        val clubOf = views.associateWith { clubOrganizationOf(it) }
        val details = organizationService.findDetails(clubOf.values.filterNotNull())
        return views.mapNotNull { view ->
            val club = clubOf[view]?.let(details::get)
                ?.takeIf { it.organization.organization.attributes.kind == OrganizationKind.CLUB }
                ?: return@mapNotNull null
            ClubAffiliation(
                club,
                view,
                selfRecorded = view.participation.application?.status != ApprovalStatus.APPROVED,
            )
        }
    }

    private fun clubOrganizationOf(view: ParticipationView): OrganizationId? {
        val program = view.activity.program.program
        return program.organizationId ?: affiliationRepository.findRegistration(program.id)?.organizationId
    }

    // 사용자가 연 프로그램이고 부르는 사람이 운영할 수 있어야 한다
    private fun editableUserProgram(user: User, programId: ProgramId): ProgramView {
        val program = programService.get(programId, user)
        authorityService.require(user, Permission.PROGRAM_EDIT, Scope.program(programId))
        if (program.program.organizationId != null) {
            throw ConflictException(
                "조직이 연 프로그램은 등록하지 않습니다",
                "Organization program registration: $programId",
                "ORGANIZATION_PROGRAM",
            )
        }
        return program
    }

    private fun requireUnlocked(programId: ProgramId) {
        if (affiliationRepository.hasParticipations(programId)) {
            throw ConflictException(
                "참가 기록이 생긴 뒤에는 등록한 조직을 바꿀 수 없습니다",
                "Registration locked: $programId",
                "REGISTRATION_LOCKED",
            )
        }
    }

    private fun notLeaf(organizationId: OrganizationId) = InvalidInputException(
        "최하위 조직에만 소속될 수 있습니다",
        "Not a leaf organization: $organizationId",
        "ORGANIZATION_NOT_LEAF",
    )

    private fun clubRequestNotFound(id: UUID) =
        NotFoundException("동아리 등록 요청을 찾을 수 없습니다", "Club request not found: $id", "CLUB_REQUEST_NOT_FOUND")

    private fun now() = OffsetDateTime.now(ZoneOffset.UTC)

    private companion object {
        val SEOUL: ZoneId = ZoneId.of("Asia/Seoul")
    }
}

data class VerifiedAffiliation(val affiliation: Affiliation, val organization: OrganizationDetail, val expired: Boolean)

// 동아리 참가 기록으로 생긴 소속: 동아리, 그 참가 기록(프로그램 · 회차 이름), 본인 기록인지
data class ClubAffiliation(
    val organization: OrganizationDetail,
    val participation: ParticipationView,
    val selfRecorded: Boolean,
)

data class MyAffiliations(val verified: List<VerifiedAffiliation>, val clubs: List<ClubAffiliation>)

data class RegistrationView(val registration: ProgramRegistration, val organization: OrganizationDetail)

data class ClubRequestDraft(
    val name: String,
    val description: String?,
    val officialUrl: String,
    val parentOrganizationId: OrganizationId?,
)
