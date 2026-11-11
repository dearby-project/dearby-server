package io.wid.dearby.domain.phoneverification

import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.ServiceUnavailableException
import io.wid.dearby.domain.UserId
import java.time.OffsetDateTime
import java.util.UUID

typealias PhoneVerificationId = UUID

// 휴대폰 인증 한 번(#164, docs/api/phone-verification.md): 앱·웹이 Firebase 전화 인증을 마치고 보낸 ID 토큰을 확인해 쓴 기록.
// 토큰 원문과 번호는 두지 않고 토큰의 해시만 둔다(같은 토큰을 두 번 쓰지 못하게, 사용자마다 하루 횟수를 세게). 해시 계산과 시각은 application이 넘긴다
data class PhoneVerification(
    val id: PhoneVerificationId,
    val userId: UserId,
    val tokenHash: String,
    val createdAt: OffsetDateTime,
) {
    companion object {
        // 받는 나라 번호(2026-11-11 사용자 결정: 한국만). Firebase 콘솔의 SMS 지역 정책도 한국만 허용한다
        const val COUNTRY_PREFIX = "+82"

        /**
         * 토큰의 phone_number(Firebase가 준 E.164, +821012345678)가 한국 번호인지 본다.
         * @throws InvalidInputException 한국 번호가 아닐 때(PHONE_NUMBER_NOT_SUPPORTED)
         */
        @Throws(InvalidInputException::class)
        fun requireSupported(phoneNumber: String): String {
            if (!phoneNumber.startsWith(COUNTRY_PREFIX)) throw PhoneVerificationErrors.notSupported()
            return phoneNumber
        }
    }
}

// 휴대폰 인증 오류와 응답의 code. logMessage에는 사용자 id만 넣고 번호·토큰은 넣지 않는다(응답 오류는 info로 로그에 남는다)
object PhoneVerificationErrors {
    const val TOKEN_INVALID = "PHONE_TOKEN_INVALID"
    const val TOKEN_ALREADY_USED = "PHONE_TOKEN_ALREADY_USED"
    const val NUMBER_NOT_SUPPORTED = "PHONE_NUMBER_NOT_SUPPORTED"
    const val ALREADY_VERIFIED = "PHONE_ALREADY_VERIFIED"
    const val RATE_LIMITED = "PHONE_VERIFICATION_RATE_LIMITED"

    // Firebase 프로젝트 설정이 없다(503)
    fun disabled() = ServiceUnavailableException(
        "지금은 휴대폰 인증을 할 수 없습니다",
        "Phone verification settings (FIREBASE_PROJECT_ID) missing",
        ServiceUnavailableException.PHONE_VERIFICATION_DISABLED,
    )

    // 서명·발급자·대상·만료·로그인 방법·인증 시각 등이 맞지 않는 토큰(400). 문자 인증을 다시 한다.
    // 로그인한 사용자의 요청이라 401을 쓰지 않는다(클라이언트가 세션이 끝난 것으로 읽지 않게)
    fun tokenInvalid(reason: String, cause: Throwable? = null) = InvalidInputException(
        "휴대폰 인증을 확인하지 못했습니다. 다시 인증해 주세요",
        "Phone ID token rejected: $reason",
        TOKEN_INVALID,
        cause = cause,
    )

    // 이미 쓴 토큰(400). 문자 인증을 다시 한다
    fun tokenAlreadyUsed(userId: UserId) = InvalidInputException(
        "이미 쓴 인증입니다. 다시 인증해 주세요",
        "Phone ID token reused by user $userId",
        TOKEN_ALREADY_USED,
    )

    // 한국(+82) 번호가 아니다(400)
    fun notSupported() = InvalidInputException(
        "한국 휴대폰 번호만 인증할 수 있습니다",
        "Phone number outside ${PhoneVerification.COUNTRY_PREFIX}",
        NUMBER_NOT_SUPPORTED,
    )
}
