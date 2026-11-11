package io.wid.dearby.domain.emailverification

import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.ServiceUnavailableException
import io.wid.dearby.domain.UserId
import java.time.Duration
import java.time.OffsetDateTime
import java.util.UUID

typealias EmailVerificationId = UUID

// 이메일 인증 요청 하나(#163, docs/api/email-verification.md): 사용자가 프로필 이메일로 넣으려는 주소와 그 주소로 보낸 코드·링크 토큰의 해시.
// 코드와 링크는 같은 요청에 묶여 같은 시각에 끝나고 한 번만 쓰인다. 코드는 틀린 횟수를 세어 MAX_FAILED_ATTEMPTS번째에 요청을 무효로 한다.
// 불변이고 바꾸기는 메서드가 새 객체를 돌려준다(#35). 해시 계산과 시각은 application이 넘긴다
data class EmailVerification(
    val id: EmailVerificationId,
    val userId: UserId,
    val email: String,
    val emailKey: String,
    val codeHash: String,
    val tokenHash: String,
    val failedAttempts: Int,
    val createdAt: OffsetDateTime,
    val expiresAt: OffsetDateTime,
    val usedAt: OffsetDateTime? = null,
    val invalidatedAt: OffsetDateTime? = null,
) {
    init {
        check(failedAttempts in 0..MAX_FAILED_ATTEMPTS) { "Failed attempts out of range: $id" }
        check(usedAt == null || invalidatedAt == null) { "Used and invalidated: $id" }
    }

    // 아직 쓸 수 있다: 쓰지 않았고 무효가 아니며 끝나는 시각 전이다
    fun isOpen(at: OffsetDateTime): Boolean = usedAt == null && invalidatedAt == null && at.isBefore(expiresAt)

    val remainingAttempts: Int get() = MAX_FAILED_ATTEMPTS - failedAttempts

    /**
     * 맞는 코드·링크로 쓴 요청.
     * @throws InvalidInputException 이미 썼거나 무효이거나 끝났을 때(EMAIL_VERIFICATION_EXPIRED)
     */
    @Throws(InvalidInputException::class)
    fun use(at: OffsetDateTime): EmailVerification {
        if (!isOpen(at)) throw EmailVerificationErrors.expired(id)
        return copy(usedAt = at)
    }

    /**
     * 틀린 코드를 한 번 센 요청. MAX_FAILED_ATTEMPTS번째면 무효로 한다(링크도 함께 끝난다).
     * @throws InvalidInputException 이미 썼거나 무효이거나 끝났을 때(EMAIL_VERIFICATION_EXPIRED)
     */
    @Throws(InvalidInputException::class)
    fun fail(at: OffsetDateTime): EmailVerification {
        if (!isOpen(at)) throw EmailVerificationErrors.expired(id)
        val attempts = failedAttempts + 1
        return copy(failedAttempts = attempts, invalidatedAt = at.takeIf { attempts == MAX_FAILED_ATTEMPTS })
    }

    companion object {
        // 코드·링크의 수명과 코드를 틀릴 수 있는 횟수(이슈 #163의 규칙)
        val TTL: Duration = Duration.ofMinutes(10)
        const val MAX_FAILED_ATTEMPTS = 5
        const val CODE_LENGTH = 6

        // 메일을 보낼 주소의 글자(ASCII의 RFC 5322 atext와 점, 도메인은 영문·숫자·하이픈·점). 프로필 연락처의 형식(ContactType.EMAIL)보다 좁다:
        // 그 형식은 <·>·쉼표를 막지 않아 "x<남의 주소>"가 메일 라이브러리에서 다른 주소로 읽혀 주소마다의 횟수를 피할 수 있다
        private val DELIVERABLE = Regex("[A-Za-z0-9.!#$%&'*+/=?^_`{|}~-]+@[A-Za-z0-9-]+(?:\\.[A-Za-z0-9-]+)+")
        private val GMAIL_DOMAINS = setOf("gmail.com", "googlemail.com")

        /**
         * 인증 메일을 보낼 수 있는 주소인지 본다(이미 Contact.entered로 정리한 값을 넘긴다).
         * @throws InvalidInputException 메일을 보낼 수 없는 글자가 있을 때
         */
        @Throws(InvalidInputException::class)
        fun requireDeliverable(address: String): String {
            if (!DELIVERABLE.matches(address)) throw InvalidInputException("인증 메일을 보낼 수 없는 이메일 주소입니다")
            return address
        }

        // 받는 주소마다 횟수를 셀 때의 키: 소문자, 받는 쪽 이름의 + 뒤를 떼고, Gmail은 점을 빼고 gmail.com으로 맞춘다.
        // 같은 메일함으로 가는 변형(Doyun+a@gmail.com, d.o.yun@googlemail.com)을 같은 주소로 센다. 저장하는 주소는 바꾸지 않는다
        fun rateKey(address: String): String {
            val lower = address.lowercase()
            val local = lower.substringBeforeLast('@').substringBefore('+')
            val domain = lower.substringAfterLast('@')
            return if (domain in GMAIL_DOMAINS) "${local.replace(".", "")}@gmail.com" else "$local@$domain"
        }

        fun requested(
            id: EmailVerificationId,
            userId: UserId,
            email: String,
            codeHash: String,
            tokenHash: String,
            at: OffsetDateTime,
        ) = EmailVerification(id, userId, email, rateKey(email), codeHash, tokenHash, 0, at, at + TTL)
    }
}

// 이메일 인증 오류와 응답의 code. logMessage에는 요청 id·사용자 id만 넣고 주소·코드·토큰은 넣지 않는다(응답 오류는 info로 로그에 남는다)
object EmailVerificationErrors {
    const val EXPIRED = "EMAIL_VERIFICATION_EXPIRED"
    const val CODE_INVALID = "EMAIL_CODE_INVALID"
    const val CODE_TOO_MANY_ATTEMPTS = "EMAIL_CODE_TOO_MANY_ATTEMPTS"
    const val ALREADY_VERIFIED = "EMAIL_ALREADY_VERIFIED"
    const val RATE_LIMITED = "EMAIL_VERIFICATION_RATE_LIMITED"

    // 메일 발송 설정이 없다(503). 서비스와 두 발송기가 함께 쓴다
    fun disabled() = ServiceUnavailableException(
        "지금은 인증 메일을 보낼 수 없습니다",
        "Mail settings (MAIL_HOST·MAIL_USERNAME·MAIL_FROM·DEARBY_WEB_ORIGIN) missing",
        ServiceUnavailableException.EMAIL_DISABLED,
    )

    // 끝났거나 이미 썼거나 무효인 요청, 없는 링크 토큰, 살아 있는 요청이 없음(400). 다시 요청한다
    fun expired(logSubject: Any) = InvalidInputException(
        "인증 요청이 만료되었습니다. 인증 메일을 다시 받아 주세요",
        "Email verification expired or missing: $logSubject",
        EXPIRED,
    )

    // 틀린 코드(400). 남은 횟수를 함께 준다
    fun codeInvalid(verification: EmailVerification) = InvalidInputException(
        "인증 코드가 맞지 않습니다",
        "Email code mismatch: ${verification.id}",
        CODE_INVALID,
        properties = mapOf("remainingAttempts" to verification.remainingAttempts),
    )

    // 코드를 MAX_FAILED_ATTEMPTS번 틀려 요청이 무효가 됐다(400). 다시 요청한다
    fun tooManyAttempts(verification: EmailVerification) = InvalidInputException(
        "인증 코드를 너무 많이 틀렸습니다. 인증 메일을 다시 받아 주세요",
        "Email code attempts exhausted: ${verification.id}",
        CODE_TOO_MANY_ATTEMPTS,
    )
}
