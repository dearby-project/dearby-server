package io.wid.dearby.domain.contactverification

import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.ServiceUnavailableException
import io.wid.dearby.domain.TooManyRequestsException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.profile.ContactType
import java.time.Duration
import java.time.OffsetDateTime
import java.util.UUID

typealias ContactVerificationId = UUID

// 연락처 인증 한 번(이메일 #163, 전화 #164, docs/api/email-verification.md·phone-verification.md): 앱·웹이 Firebase 인증(이메일 링크·문자 코드)을
// 마치고 보낸 ID 토큰을 확인해 쓴 기록. 토큰 원문과 주소·번호는 두지 않고 토큰의 해시만 둔다(같은 토큰을 두 번 쓰지 못하게, 사용자·종류마다 하루 횟수를 세게).
// 해시 계산과 시각은 application이 넘긴다
data class ContactVerification(
    val id: ContactVerificationId,
    val userId: UserId,
    val type: ContactType,
    val tokenHash: String,
    val createdAt: OffsetDateTime,
) {
    init {
        check(type.verifiable) { "Not a verifiable contact: $type" }
    }

    companion object {
        // 받는 나라 번호(2026-11-11 사용자 결정: 한국만). Firebase 콘솔의 SMS 지역 정책도 한국만 허용한다
        const val PHONE_COUNTRY_PREFIX = "+82"

        /**
         * 토큰의 phone_number(Firebase가 준 E.164, +821012345678)가 한국 번호인지 본다.
         * @throws InvalidInputException 한국 번호가 아닐 때(PHONE_NUMBER_NOT_SUPPORTED)
         */
        @Throws(InvalidInputException::class)
        fun requireSupportedPhone(phoneNumber: String): String {
            if (!phoneNumber.startsWith(PHONE_COUNTRY_PREFIX)) throw ContactVerificationErrors.phoneNotSupported()
            return phoneNumber
        }
    }
}

// 연락처 인증 오류와 응답의 code. code는 종류 이름으로 시작한다(EMAIL_TOKEN_INVALID·PHONE_TOKEN_INVALID 등).
// logMessage에는 사용자 id와 거부 이유(클레임 이름)만 넣고 주소·번호·토큰은 넣지 않는다(응답 오류는 info로 로그에 남는다)
object ContactVerificationErrors {
    const val PHONE_NUMBER_NOT_SUPPORTED = "PHONE_NUMBER_NOT_SUPPORTED"

    // Firebase 프로젝트 설정이 없다(503). code는 EMAIL_VERIFICATION_DISABLED·PHONE_VERIFICATION_DISABLED
    fun disabled(type: ContactType) = ServiceUnavailableException(
        "지금은 ${noun(type)} 인증을 할 수 없습니다",
        "Contact verification settings (FIREBASE_PROJECT_ID) missing",
        "${type.name}_VERIFICATION_DISABLED",
    )

    // 서명·발급자·대상·만료·로그인 방법·인증 시각 등이 맞지 않는 토큰(400). 인증을 다시 한다.
    // 로그인한 사용자의 요청이라 401을 쓰지 않는다(클라이언트가 세션이 끝난 것으로 읽지 않게)
    fun tokenInvalid(type: ContactType, reason: String, cause: Throwable? = null) = InvalidInputException(
        "${noun(type)} 인증을 확인하지 못했습니다. 다시 인증해 주세요",
        "$type ID token rejected: $reason",
        "${type.name}_TOKEN_INVALID",
        cause = cause,
    )

    // 이미 쓴 토큰(400). 인증을 다시 한다
    fun tokenAlreadyUsed(type: ContactType, userId: UserId) = InvalidInputException(
        "이미 쓴 인증입니다. 다시 인증해 주세요",
        "$type ID token reused by user $userId",
        "${type.name}_TOKEN_ALREADY_USED",
    )

    // 지금 연락처와 같은 값이고 이미 인증됐다(409)
    fun alreadyVerified(type: ContactType, userId: UserId) = ConflictException(
        "이미 인증한 ${type.label}입니다",
        "$type already verified for user $userId",
        "${type.name}_ALREADY_VERIFIED",
    )

    // 사용자·종류마다의 하루 횟수를 넘었다(429). retryAfter는 가장 이른 기록이 하루를 넘길 때까지 남은 시간
    fun rateLimited(type: ContactType, userId: UserId, retryAfter: Duration) = TooManyRequestsException(
        "${noun(type)} 인증을 너무 자주 했습니다. 잠시 뒤 다시 시도해 주세요",
        "$type verification rate limited for user $userId",
        "${type.name}_VERIFICATION_RATE_LIMITED",
        retryAfter,
    )

    // 한국(+82) 번호가 아니다(400)
    fun phoneNotSupported() = InvalidInputException(
        "한국 휴대폰 번호만 인증할 수 있습니다",
        "Phone number outside ${ContactVerification.PHONE_COUNTRY_PREFIX}",
        PHONE_NUMBER_NOT_SUPPORTED,
    )

    // 문장에 넣는 이름: 이메일·휴대폰
    fun noun(type: ContactType) = if (type == ContactType.PHONE) "휴대폰" else type.label
}
