package io.wid.dearby.application.retention

import io.wid.dearby.application.auth.AuthService
import io.wid.dearby.application.card.CardExchangeService
import io.wid.dearby.application.card.CardGrantService
import io.wid.dearby.application.card.CardService
import io.wid.dearby.application.card.GuestCardService
import io.wid.dearby.application.contactverification.ContactVerificationService
import io.wid.dearby.application.follow.FollowService
import io.wid.dearby.application.inquiry.InquiryService
import io.wid.dearby.application.notification.NotificationService
import io.wid.dearby.application.organization.OrganizationService
import io.wid.dearby.application.participation.ParticipationService
import io.wid.dearby.application.profile.ProfileService
import io.wid.dearby.application.project.ProjectService
import io.wid.dearby.application.recommendation.RecommendationSignalService
import io.wid.dearby.application.recruitmentalert.RecruitmentAlertService
import io.wid.dearby.application.report.ReportService
import io.wid.dearby.application.upload.UploadService
import io.wid.dearby.application.user.UserService
import io.wid.dearby.application.verification.VerifiedItemService
import org.springframework.stereotype.Service
import java.time.OffsetDateTime

// 지운 것 파기(2026-11-09 사용자 결정, #22, docs/api/auth.md "보관과 파기")의 순서만 잡는다. 하루 한 번 RetentionScheduler가 부른다.
// 기간(Retention)과 대상은 도메인마다의 서비스가 정하고 각자 트랜잭션으로 지운다. 모두 다시 돌려도 이미 지운 것은 건드리지 않는다.
// 각 도메인을 한 방향으로만 부르고 그쪽은 이 클래스를 모른다
@Service
class RetentionService(
    private val authService: AuthService,
    private val userService: UserService,
    private val profileService: ProfileService,
    private val cardService: CardService,
    private val cardGrantService: CardGrantService,
    private val cardExchangeService: CardExchangeService,
    private val guestCardService: GuestCardService,
    private val organizationService: OrganizationService,
    private val projectService: ProjectService,
    private val participationService: ParticipationService,
    private val recruitmentAlertService: RecruitmentAlertService,
    private val followService: FollowService,
    private val recommendationSignalService: RecommendationSignalService,
    private val verifiedItemService: VerifiedItemService,
    private val notificationService: NotificationService,
    private val reportService: ReportService,
    private val inquiryService: InquiryService,
    private val contactVerificationService: ContactVerificationService,
    private val uploadService: UploadService,
) {

    // 탈퇴한 계정에 남은 연결(#71 전에 탈퇴한 계정)을 먼저 끊는다(제공자 토큰 폐기는 살아 있는 연결로 찾는다). 계정 행 삭제(2년)는 FK로 딸린 행을 함께
    // 지우므로 어느 순서여도 같다. 공개 파일(#167)은 마지막에 대기열째 저장소에서 지운다: 앞의 파기가 넣은 키와 지난번에 지우지 못한 키
    fun run(at: OffsetDateTime) {
        authService.finishWithdrawals()
        profileService.destroyWithdrawn(at)
        cardGrantService.destroyWithdrawn(at)
        cardService.destroyWithdrawn(at)
        cardExchangeService.destroyExpired(at)
        guestCardService.destroyExpired(at)
        organizationService.forgetWithdrawnCreators(at)
        projectService.destroyDeleted(at)
        participationService.destroyWithdrawn(at)
        recruitmentAlertService.destroyWithdrawn(at)
        followService.destroyWithdrawn(at)
        recommendationSignalService.destroyWithdrawn(at)
        verifiedItemService.destroyExpired(at)
        notificationService.destroyExpired(at)
        userService.destroyExpired(at)
        reportService.destroyExpired(at)
        inquiryService.destroyExpired(at)
        contactVerificationService.destroyExpired(at)
        uploadService.deleteDiscarded()
    }
}
