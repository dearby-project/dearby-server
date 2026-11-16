package io.wid.dearby.application.contactverification

import io.wid.dearby.application.contactverification.required.ContactTokenVerifier
import io.wid.dearby.application.contactverification.required.ContactVerificationRepository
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
import io.wid.dearby.domain.contactverification.ContactVerification
import io.wid.dearby.domain.contactverification.ContactVerificationErrors
import io.wid.dearby.domain.profile.Contact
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

// 연락처 인증(이메일 #163, 전화 #164, docs/api/email-verification.md·phone-verification.md): 앱·웹이 Firebase 인증(이메일 링크·문자 코드)을 마치고
// 받은 ID 토큰을 확인해 토큰의 주소·번호로 프로필 연락처를 바꾸고 인증됨으로 표시한다. 메일·문자는 Firebase가 보내고 이 서버는 토큰만 본다.
// profile을 한 방향으로 부르고 profile은 이 클래스를 모른다. 같은 토큰 다시 쓰기와 하루 횟수는 기록 표로 본다(서버를 다시 띄워도 남는다)
@Service
class ContactVerificationService(
    private val contactVerificationRepository: ContactVerificationRepository,
    private val profileService: ProfileService,
    private val contactTokenVerifier: ContactTokenVerifier,
    private val transactionTemplate: TransactionTemplate,
) {

    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * 토큰이 인증한 값으로 프로필의 그 종류 연락처(이메일·전화)를 바꾸고 인증됨·비공개로 둔다. 바뀐 내 프로필을 돌려준다.
     * 순서: 설정 → 토큰 확인 → 값 형식(전화는 한국 번호) → (잠금) 프로필 → 이미 인증된 같은 값 → 다시 쓰기 → 횟수 제한 → 기록·반영(커밋).
     * code는 종류 이름으로 시작한다(EMAIL_…·PHONE_…, ContactVerificationErrors).
     * @throws ServiceUnavailableException Firebase 설정이 없을 때(…_VERIFICATION_DISABLED)
     * @throws InvalidInputException 토큰이 맞지 않을 때(…_TOKEN_INVALID), 한국 번호가 아닐 때(PHONE_NUMBER_NOT_SUPPORTED),
     * 이미 쓴 토큰일 때(…_TOKEN_ALREADY_USED), 토큰의 주소가 연락처 형식에 맞지 않을 때
     * @throws NotFoundException 프로필이 없을 때(PROFILE_NOT_FOUND). 탈퇴한 계정도 같다
     * @throws ConflictException 지금 연락처와 같은 값이고 이미 인증됐을 때(…_ALREADY_VERIFIED)
     * @throws TooManyRequestsException 사용자·종류마다의 하루 횟수를 넘었을 때(…_VERIFICATION_RATE_LIMITED)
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
    fun verify(userId: UserId, type: ContactType, idToken: String?): ProfileView {
        if (!contactTokenVerifier.enabled) throw ContactVerificationErrors.disabled(type)
        val token = idToken.orEmpty().trim()
        if (token.isEmpty()) throw InvalidInputException("인증 토큰(idToken)을 넣어 주세요")
        val verified = contactTokenVerifier.verify(type, token)
            .let { if (type == ContactType.PHONE) ContactVerification.requireSupportedPhone(it) else it }
            .let { Contact.verified(type, it) }
        val tokenHash = sha256(token)
        return checkNotNull(
            transactionTemplate.execute {
                contactVerificationRepository.lockVerifying()
                // 잠근 뒤 읽는다: 다른 토큰 둘이 함께 와도 같은 값을 두 번 반영해 공개 여부가 비공개로 되돌아가지 않게
                requireNotVerified(userId, verified)
                if (contactVerificationRepository.existsByTokenHash(tokenHash)) {
                    throw ContactVerificationErrors.tokenAlreadyUsed(type, userId)
                }
                val at = now()
                checkRate(userId, type, at)
                try {
                    contactVerificationRepository.create(
                        ContactVerification(UUID.randomUUID(), userId, type, tokenHash, at),
                    )
                } catch (_: DuplicateKeyException) {
                    // 잠금이 있어 생기지 않지만 유일 키가 뒤를 받친다
                    throw ContactVerificationErrors.tokenAlreadyUsed(type, userId)
                }
                // 프로필이 없으면(사이에 탈퇴) NotFoundException을 그대로 던져 이 트랜잭션을 되돌린다(잡아서 정상으로 끝내면 커밋에서 500)
                profileService.verifyContact(userId, verified)
            },
        )
    }

    /**
     * 이메일 링크 토큰이 인증한 주소로 apply를 부른다(소속 인증, docs/api/affiliation.md). verify와 같은 토큰 확인 · 다시 쓰기 막기 · 하루 횟수
     * (이메일과 함께 센다)를 거치고, 기록과 apply는 한 트랜잭션이다(apply가 던지면 토큰도 쓰지 않은 것으로 남는다). 프로필 연락처는 바꾸지 않는다.
     * @throws ServiceUnavailableException Firebase 설정이 없을 때(EMAIL_VERIFICATION_DISABLED)
     * @throws InvalidInputException 토큰이 맞지 않을 때(EMAIL_TOKEN_INVALID), 이미 쓴 토큰(EMAIL_TOKEN_ALREADY_USED)
     * @throws TooManyRequestsException 하루 횟수를 넘었을 때(EMAIL_VERIFICATION_RATE_LIMITED)
     */
    @Throws(
        ServiceUnavailableException::class,
        InvalidInputException::class,
        TooManyRequestsException::class,
        UpstreamFailedException::class,
    )
    fun <T> withVerifiedEmail(userId: UserId, idToken: String?, apply: (String) -> T): T {
        val type = ContactType.EMAIL
        if (!contactTokenVerifier.enabled) throw ContactVerificationErrors.disabled(type)
        val token = idToken.orEmpty().trim()
        if (token.isEmpty()) throw InvalidInputException("인증 토큰(idToken)을 넣어 주세요")
        val email = contactTokenVerifier.verify(type, token).trim()
        val tokenHash = sha256(token)
        @Suppress("UNCHECKED_CAST")
        return transactionTemplate.execute {
            contactVerificationRepository.lockVerifying()
            if (contactVerificationRepository.existsByTokenHash(tokenHash)) {
                throw ContactVerificationErrors.tokenAlreadyUsed(type, userId)
            }
            val at = now()
            checkRate(userId, type, at)
            contactVerificationRepository.create(ContactVerification(UUID.randomUUID(), userId, type, tokenHash, at))
            apply(email)
        } as T
    }

    // 프로필이 없으면 404, 지금 연락처가 같은 값으로 이미 인증됐으면 409
    private fun requireNotVerified(userId: UserId, verified: Contact) {
        val current = profileService.myProfile(userId).profile.contact(verified.type)
        if (current != null && current.isVerified && current.value == verified.value) {
            throw ContactVerificationErrors.alreadyVerified(verified.type, userId)
        }
    }

    // 하루 한 번 파기: 만든 지 하루 지난 기록을 지운다(탈퇴 여부와 관계없다. 하루 횟수는 이 기간 안에서 센다)
    @Transactional
    fun destroyExpired(at: OffsetDateTime) {
        val deleted = contactVerificationRepository.deleteCreatedBefore(at - Retention.CONTACT_VERIFICATION)
        log.info("Retention contact verifications: deleted {} records", deleted)
    }

    // 사용자·종류마다 하루 5번(2026-11-11 사용자 결정, 이메일과 전화를 따로 센다). 인증에 성공한 것만 기록이 남아 센다
    // (틀린 토큰은 이 서버에 비용이 없고 메일·문자 발송 제한은 Firebase가 한다). 걸리면 가장 이른 기록이 하루를 넘길 때까지 남은 시간을 함께 준다
    private fun checkRate(userId: UserId, type: ContactType, at: OffsetDateTime) {
        val times = contactVerificationRepository.verificationTimesSince(userId, type, at - USER_WINDOW)
        val openAt = times.getOrNull(times.size - USER_LIMIT)?.plus(USER_WINDOW)?.takeIf { it > at } ?: return
        throw ContactVerificationErrors.rateLimited(type, userId, Duration.between(at, openAt))
    }

    // 토큰 원문은 두지 않는다. Firebase ID 토큰에는 jti가 없어 토큰 전체의 해시를 고유값으로 쓴다(서명이 들어 있어 같은 해시는 같은 토큰이다)
    private fun sha256(token: String): String =
        HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.toByteArray()))

    private fun now() = OffsetDateTime.now(ZoneOffset.UTC)

    private companion object {
        val USER_WINDOW: Duration = Retention.CONTACT_VERIFICATION // 하루. 파기 기간보다 길 수 없다
        const val USER_LIMIT = 5
    }
}
