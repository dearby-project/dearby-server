package io.wid.dearby.application.phoneverification

import io.wid.dearby.application.phoneverification.required.PhoneTokenVerifier
import io.wid.dearby.application.phoneverification.required.PhoneVerificationRepository
import io.wid.dearby.application.profile.ProfileService
import io.wid.dearby.application.profile.ProfileView
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.Retention
import io.wid.dearby.domain.ServiceUnavailableException
import io.wid.dearby.domain.TooManyRequestsException
import io.wid.dearby.domain.UpstreamFailedException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.phoneverification.PhoneVerification
import io.wid.dearby.domain.phoneverification.PhoneVerificationErrors
import io.wid.dearby.domain.profile.ContactType
import org.slf4j.LoggerFactory
import org.springframework.dao.DuplicateKeyException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionTemplate
import java.security.MessageDigest
import java.time.Duration
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.HexFormat
import java.util.UUID

// 휴대폰 인증(#164, docs/api/phone-verification.md): 앱·웹이 Firebase 전화 인증(문자 코드)을 마치고 받은 ID 토큰을 확인해
// 토큰의 번호로 프로필 전화를 바꾸고 인증됨으로 표시한다. 문자는 Firebase가 보내고 이 서버는 토큰만 본다.
// profile을 한 방향으로 부르고 profile은 이 클래스를 모른다. 같은 토큰 다시 쓰기와 하루 횟수는 기록 표로 본다(서버를 다시 띄워도 남는다)
@Service
class PhoneVerificationService(
    private val phoneVerificationRepository: PhoneVerificationRepository,
    private val profileService: ProfileService,
    private val phoneTokenVerifier: PhoneTokenVerifier,
    private val transactionTemplate: TransactionTemplate,
) {

    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * 토큰이 인증한 번호로 프로필 전화를 바꾸고 인증됨·비공개로 둔다. 바뀐 내 프로필을 돌려준다.
     * 순서: 설정 → 토큰 확인 → 한국 번호 → (잠금) 프로필 → 이미 인증된 같은 번호 → 다시 쓰기 → 횟수 제한 → 기록·반영(커밋).
     * @throws ServiceUnavailableException Firebase 설정이 없을 때(PHONE_VERIFICATION_DISABLED)
     * @throws InvalidInputException 토큰이 맞지 않을 때(PHONE_TOKEN_INVALID), 한국 번호가 아닐 때(PHONE_NUMBER_NOT_SUPPORTED),
     * 이미 쓴 토큰일 때(PHONE_TOKEN_ALREADY_USED)
     * @throws NotFoundException 프로필이 없을 때(PROFILE_NOT_FOUND). 탈퇴한 계정도 같다
     * @throws ConflictException 지금 전화와 같은 번호이고 이미 인증됐을 때(PHONE_ALREADY_VERIFIED)
     * @throws TooManyRequestsException 사용자 하루 횟수를 넘었을 때(PHONE_VERIFICATION_RATE_LIMITED)
     * @throws UpstreamFailedException Firebase 공개 키를 받지 못했을 때
     */
    @Throws(
        ServiceUnavailableException::class,
        InvalidInputException::class,
        NotFoundException::class,
        ConflictException::class,
        TooManyRequestsException::class,
        UpstreamFailedException::class,
    )
    fun verify(userId: UserId, idToken: String?): ProfileView {
        if (!phoneTokenVerifier.enabled) throw PhoneVerificationErrors.disabled()
        val token = idToken.orEmpty().trim()
        if (token.isEmpty()) throw InvalidInputException("인증 토큰(idToken)을 넣어 주세요")
        val phone = PhoneVerification.requireSupported(phoneTokenVerifier.verify(token))
        val tokenHash = sha256(token)
        return checkNotNull(
            transactionTemplate.execute {
                phoneVerificationRepository.lockVerifying()
                // 잠근 뒤 읽는다: 다른 토큰 둘이 함께 와도 같은 번호를 두 번 반영해 공개 여부가 비공개로 되돌아가지 않게
                requireNotVerified(userId, phone)
                if (phoneVerificationRepository.existsByTokenHash(tokenHash)) {
                    throw PhoneVerificationErrors.tokenAlreadyUsed(userId)
                }
                val at = now()
                checkRate(userId, at)
                try {
                    phoneVerificationRepository.create(PhoneVerification(UUID.randomUUID(), userId, tokenHash, at))
                } catch (_: DuplicateKeyException) {
                    // 잠금이 있어 생기지 않지만 유일 키가 뒤를 받친다
                    throw PhoneVerificationErrors.tokenAlreadyUsed(userId)
                }
                // 프로필이 없으면(사이에 탈퇴) NotFoundException을 그대로 던져 이 트랜잭션을 되돌린다(잡아서 정상으로 끝내면 커밋에서 500)
                profileService.verifyPhone(userId, phone)
            },
        )
    }

    // 프로필이 없으면 404, 지금 전화가 같은 번호로 이미 인증됐으면 409
    private fun requireNotVerified(userId: UserId, phone: String) {
        val current = profileService.myProfile(userId).profile.contact(ContactType.PHONE)
        if (current != null && current.isVerified && current.value == phone) {
            throw ConflictException(
                "이미 인증한 전화번호입니다",
                "Phone already verified for user $userId",
                PhoneVerificationErrors.ALREADY_VERIFIED,
            )
        }
    }

    // 하루 한 번 파기: 만든 지 하루 지난 기록을 지운다(탈퇴 여부와 관계없다. 하루 횟수는 이 기간 안에서 센다)
    @Transactional
    fun destroyExpired(at: OffsetDateTime) {
        val deleted = phoneVerificationRepository.deleteCreatedBefore(at - Retention.PHONE_VERIFICATION)
        log.info("Retention phone verifications: deleted {} records", deleted)
    }

    // 사용자마다 하루 5번(이메일 인증과 같다, 2026-11-11 사용자 결정). 인증에 성공한 것만 기록이 남아 센다(틀린 토큰은 이 서버에 비용이 없고 문자 발송 제한은 Firebase가 한다).
    // 걸리면 가장 이른 기록이 하루를 넘길 때까지 남은 시간을 함께 준다
    private fun checkRate(userId: UserId, at: OffsetDateTime) {
        val times = phoneVerificationRepository.verificationTimesByUserSince(userId, at - USER_WINDOW)
        val openAt = times.getOrNull(times.size - USER_LIMIT)?.plus(USER_WINDOW)?.takeIf { it > at } ?: return
        throw TooManyRequestsException(
            "휴대폰 인증을 너무 자주 했습니다. 잠시 뒤 다시 시도해 주세요",
            "Phone verification rate limited for user $userId",
            PhoneVerificationErrors.RATE_LIMITED,
            Duration.between(at, openAt),
        )
    }

    // 토큰 원문은 두지 않는다. Firebase ID 토큰에는 jti가 없어 토큰 전체의 해시를 고유값으로 쓴다(서명이 들어 있어 같은 해시는 같은 토큰이다)
    private fun sha256(token: String): String =
        HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.toByteArray()))

    private fun now() = OffsetDateTime.now(ZoneOffset.UTC)

    private companion object {
        val USER_WINDOW: Duration = Retention.PHONE_VERIFICATION // 하루. 파기 기간보다 길 수 없다
        const val USER_LIMIT = 5
    }
}
