package io.wid.dearby.application.emailverification

import io.wid.dearby.application.emailverification.required.EmailVerificationRepository
import io.wid.dearby.application.emailverification.required.VerificationMail
import io.wid.dearby.application.emailverification.required.VerificationMailer
import io.wid.dearby.application.emailverification.required.VerificationSecretHasher
import io.wid.dearby.application.profile.ProfileService
import io.wid.dearby.application.profile.ProfileView
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.Language
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.Retention
import io.wid.dearby.domain.ServiceUnavailableException
import io.wid.dearby.domain.TooManyRequestsException
import io.wid.dearby.domain.UpstreamFailedException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.emailverification.EmailVerification
import io.wid.dearby.domain.emailverification.EmailVerificationErrors
import io.wid.dearby.domain.profile.Contact
import io.wid.dearby.domain.profile.ContactType
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionTemplate
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Duration
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.Base64
import java.util.UUID

// 이메일 인증(#163, docs/api/email-verification.md): 프로필 이메일을 새 주소로 바꿀 때 그 주소로 코드와 링크를 보내고, 둘 가운데 하나로
// 확인되면 프로필 이메일을 그 주소로 바꿔 인증됨으로 표시한다. profile을 한 방향으로 부르고 profile은 이 클래스를 모른다.
// 횟수 제한은 이 요청 표로 센다(문의와 같은 방식, 서버를 다시 띄워도 남는다). 받기를 잠가 세므로 동시에 보내도 넘지 않는다.
// 메일은 요청을 커밋한 뒤 트랜잭션 밖에서 보낸다(메일 서버를 기다리는 동안 잠금을 쥐지 않는다).
// 틀린 코드의 횟수는 커밋해야 하므로 확인은 트랜잭션이 결과를 돌려주고 오류는 트랜잭션 밖에서 던진다
@Service
class EmailVerificationService(
    private val emailVerificationRepository: EmailVerificationRepository,
    private val profileService: ProfileService,
    private val verificationSecretHasher: VerificationSecretHasher,
    private val verificationMailer: VerificationMailer,
    private val transactionTemplate: TransactionTemplate,
) {

    private val log = LoggerFactory.getLogger(javaClass)
    private val secureRandom = SecureRandom()

    /**
     * 그 주소로 인증 메일(코드와 링크)을 보낸다. 그 사용자의 이전 요청은 무효가 된다. 만든 요청(정리한 주소·끝나는 시각)을 돌려준다.
     * 순서: 주소 형식 → 프로필 → 발송 설정 → 이미 인증된 같은 주소 → 횟수 제한 → 저장(커밋) → 보내기.
     * @throws InvalidInputException 주소가 비었거나 형식에 맞지 않을 때
     * @throws NotFoundException 프로필이 없을 때(PROFILE_NOT_FOUND). 탈퇴한 계정도 같다
     * @throws ServiceUnavailableException 메일 발송 설정이 없을 때(EMAIL_DISABLED)
     * @throws ConflictException 지금 이메일과 같은 주소이고 이미 인증됐을 때(EMAIL_ALREADY_VERIFIED)
     * @throws TooManyRequestsException 다시 보내기 간격·사용자 하루·주소 하루 횟수를 넘었을 때(EMAIL_VERIFICATION_RATE_LIMITED)
     * @throws UpstreamFailedException 메일 서버가 받지 않았을 때(요청은 남아 횟수에 든다)
     */
    @Throws(
        InvalidInputException::class,
        NotFoundException::class,
        ServiceUnavailableException::class,
        ConflictException::class,
        TooManyRequestsException::class,
        UpstreamFailedException::class,
    )
    fun request(userId: UserId, email: String?, language: Language?): EmailVerification {
        val address = EmailVerification.requireDeliverable(
            Contact.entered(ContactType.EMAIL, email, isPublic = false).value,
        )
        val profile = profileService.myProfile(userId).profile
        if (!verificationMailer.enabled) throw EmailVerificationErrors.disabled()
        val current = profile.contact(ContactType.EMAIL)
        if (current != null && current.isVerified && current.value == address) {
            throw ConflictException(
                "이미 인증한 이메일입니다",
                "Email already verified for user $userId",
                EmailVerificationErrors.ALREADY_VERIFIED,
            )
        }
        val code = newCode()
        val token = newToken()
        val emailVerification = checkNotNull(
            transactionTemplate.execute {
                emailVerificationRepository.lockRequesting()
                val at = now()
                checkRate(userId, address, at)
                emailVerificationRepository.invalidateOpen(userId, at)
                val id = UUID.randomUUID()
                EmailVerification.requested(
                    id = id,
                    userId = userId,
                    email = address,
                    codeHash = verificationSecretHasher.codeHash(id, userId, code),
                    tokenHash = verificationSecretHasher.tokenHash(token),
                    at = at,
                ).also(emailVerificationRepository::create)
            },
        )
        verificationMailer.send(
            VerificationMail(address, profile.handle, code, token, emailVerification.expiresAt, language),
        )
        return emailVerification
    }

    /**
     * 로그인한 사용자가 코드로 인증한다(그 사용자의 살아 있는 최신 요청). 맞으면 프로필 이메일을 그 주소로 바꾸고 인증됨으로 표시한다.
     * 틀리면 횟수를 세고(커밋한다) MAX_FAILED_ATTEMPTS번째면 요청을 무효로 한다.
     * @throws InvalidInputException 코드가 숫자 6자리가 아닐 때(횟수를 쓰지 않는다), 살아 있는 요청이 없을 때(EMAIL_VERIFICATION_EXPIRED),
     * 틀렸을 때(EMAIL_CODE_INVALID, 남은 횟수), 다 틀렸을 때(EMAIL_CODE_TOO_MANY_ATTEMPTS)
     * @throws NotFoundException 프로필이 없을 때(PROFILE_NOT_FOUND)
     */
    @Throws(InvalidInputException::class, NotFoundException::class)
    fun confirmCode(userId: UserId, code: String?): ProfileView {
        val entered = code.orEmpty().trim()
        if (entered.length != EmailVerification.CODE_LENGTH || !entered.all { it in '0'..'9' }) {
            throw InvalidInputException("인증 코드는 숫자 ${EmailVerification.CODE_LENGTH}자리입니다")
        }
        val outcome = checkNotNull(
            transactionTemplate.execute {
                val at = now()
                val emailVerification = emailVerificationRepository.findLatestOpenForUpdate(userId)
                    ?.takeIf { it.isOpen(at) }
                    ?: return@execute Outcome.Rejected(EmailVerificationErrors.expired("user $userId"))
                val expected = verificationSecretHasher.codeHash(emailVerification.id, userId, entered)
                if (sameHash(expected, emailVerification.codeHash)) {
                    Outcome.Verified(verify(emailVerification, at))
                } else {
                    val failed = emailVerification.fail(at)
                    emailVerificationRepository.update(failed)
                    Outcome.Rejected(
                        if (failed.invalidatedAt != null) {
                            EmailVerificationErrors.tooManyAttempts(failed)
                        } else {
                            EmailVerificationErrors.codeInvalid(failed)
                        },
                    )
                }
            },
        )
        return when (outcome) {
            is Outcome.Verified -> outcome.profileView
            is Outcome.Rejected -> throw outcome.error
        }
    }

    /**
     * 로그인 없이 메일의 링크 토큰으로 인증한다(웹 /verify-email 페이지의 "인증하기" 버튼). 토큰이 사용자와 주소를 정한다.
     * 가린 주소(d***@example.com)를 돌려준다.
     * @throws InvalidInputException 없는 토큰, 이미 썼거나 무효이거나 끝난 요청, 탈퇴했거나 프로필이 없는 계정(EMAIL_VERIFICATION_EXPIRED)
     */
    @Throws(InvalidInputException::class)
    fun confirmLink(token: String?): String {
        val tokenHash = verificationSecretHasher.tokenHash(token.orEmpty().trim())
        return checkNotNull(
            transactionTemplate.execute {
                val emailVerification = emailVerificationRepository.findByTokenHashForUpdate(tokenHash)
                    ?: throw EmailVerificationErrors.expired("link")
                try {
                    verify(emailVerification, now())
                } catch (_: NotFoundException) {
                    // 꼭 다시 던진다: ProfileService.verifyEmail이 이 트랜잭션에 rollback-only를 찍어 정상으로 끝내면 커밋에서 500이 된다
                    throw EmailVerificationErrors.expired(emailVerification.id)
                }
                masked(emailVerification.email)
            },
        )
    }

    // 하루 한 번 파기: 만든 지 하루 지난 요청을 지운다(탈퇴 여부와 관계없다. 주소 하루 횟수는 이 기간 안에서 센다)
    @Transactional
    fun destroyExpired(at: OffsetDateTime) {
        val deleted = emailVerificationRepository.deleteCreatedBefore(at - Retention.EMAIL_VERIFICATION)
        log.info("Retention email verifications: deleted {} requests", deleted)
    }

    // 요청을 쓰고 프로필 이메일을 바꾼다. 잠금 순서는 요청 행 → 프로필 행이다(요청 받기는 프로필 행을 잠그지 않는다)
    private fun verify(emailVerification: EmailVerification, at: OffsetDateTime): ProfileView {
        emailVerificationRepository.update(emailVerification.use(at))
        return profileService.verifyEmail(emailVerification.userId, emailVerification.email)
    }

    // 다시 보내기 60초, 사용자마다 하루 5번, 받는 주소마다(사용자 무관, EmailVerification.rateKey로 같은 메일함을 묶는다) 하루 10번. 무효·사용한 요청도 센다.
    // 걸리면 다시 할 수 있을 때까지 남은 시간을 함께 준다
    private fun checkRate(userId: UserId, address: String, at: OffsetDateTime) {
        val byUser = emailVerificationRepository.requestTimesByUserSince(userId, at - USER_WINDOW)
        val byEmail = emailVerificationRepository.requestTimesByEmailKeySince(
            EmailVerification.rateKey(address),
            at - EMAIL_WINDOW,
        )
        // 걸린 제한마다 다시 할 수 있는 시각을 구해 가장 늦은 것을 알린다(60초 뒤 다시 해도 하루 제한에 또 걸리지 않게)
        val openAt = listOfNotNull(
            byUser.lastOrNull()?.plus(RESEND_INTERVAL),
            byUser.getOrNull(byUser.size - USER_LIMIT)?.plus(USER_WINDOW),
            byEmail.getOrNull(byEmail.size - EMAIL_LIMIT)?.plus(EMAIL_WINDOW),
        ).filter { it > at }.maxOrNull() ?: return
        throw rateLimited(openAt, at)
    }

    private fun rateLimited(openAt: OffsetDateTime, at: OffsetDateTime) = TooManyRequestsException(
        "인증 메일을 너무 자주 요청했습니다. 잠시 뒤 다시 시도해 주세요",
        "Email verification rate limited",
        EmailVerificationErrors.RATE_LIMITED,
        Duration.between(at, openAt),
    )

    private fun newCode(): String =
        secureRandom.nextInt(CODE_BOUND).toString().padStart(EmailVerification.CODE_LENGTH, '0')

    private fun newToken(): String = Base64.getUrlEncoder().withoutPadding()
        .encodeToString(ByteArray(TOKEN_BYTES).also(secureRandom::nextBytes))

    // 시간 차로 몇 글자가 맞았는지 알 수 없게 끝까지 비교한다
    private fun sameHash(a: String, b: String) = MessageDigest.isEqual(a.toByteArray(), b.toByteArray())

    // 첫 글자만 남기고 가린 주소(doyun@example.com → d***@example.com)
    private fun masked(email: String): String = "${email.first()}***${email.substring(email.lastIndexOf('@'))}"

    private fun now() = OffsetDateTime.now(ZoneOffset.UTC)

    // 확인 트랜잭션의 결과. 틀린 코드의 횟수를 커밋하려고 오류도 값으로 돌려받아 트랜잭션 밖에서 던진다
    private sealed interface Outcome {
        data class Verified(val profileView: ProfileView) : Outcome

        data class Rejected(val error: InvalidInputException) : Outcome
    }

    private companion object {
        val RESEND_INTERVAL: Duration = Duration.ofSeconds(60)
        val USER_WINDOW: Duration = Retention.EMAIL_VERIFICATION // 하루. 파기 기간보다 길 수 없다(EMAIL_WINDOW와 같다)
        const val USER_LIMIT = 5
        val EMAIL_WINDOW: Duration = Retention.EMAIL_VERIFICATION // 파기 기간과 같아야 한다(그보다 길면 지운 요청을 세지 못한다)
        const val EMAIL_LIMIT = 10
        const val CODE_BOUND = 1_000_000
        const val TOKEN_BYTES = 32 // 256비트
    }
}
