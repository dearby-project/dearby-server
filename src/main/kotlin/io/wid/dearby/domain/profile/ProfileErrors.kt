package io.wid.dearby.domain.profile

import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.UserId

// 프로필 오류와 응답의 code. Profile의 메서드가 규칙을 어긴 바꾸기를 여기 예외로 거절하고(#35),
// 저장소 구현은 유일 키 충돌·FK 위반을 여기 예외로 바꾼다
object ProfileErrors {
    const val PROFILE_NOT_FOUND = "PROFILE_NOT_FOUND"
    const val PROFILE_ALREADY_EXISTS = "PROFILE_ALREADY_EXISTS"
    const val SOCIAL_LINK_ALREADY_CONNECTED = "SOCIAL_LINK_ALREADY_CONNECTED"
    const val SOCIAL_LINK_NOT_CONNECTED = "SOCIAL_LINK_NOT_CONNECTED"
    const val EMAIL_CHANGE_REQUIRES_VERIFICATION = "EMAIL_CHANGE_REQUIRES_VERIFICATION"
    const val PHONE_CHANGE_REQUIRES_VERIFICATION = "PHONE_CHANGE_REQUIRES_VERIFICATION"

    // 내 프로필을 아직 만들지 않았거나 그 핸들의 프로필이 없다(404)
    fun notFound(logMessage: String) = NotFoundException("프로필을 찾을 수 없습니다", logMessage, PROFILE_NOT_FOUND)

    fun alreadyExists(userId: UserId) =
        ConflictException("이미 프로필이 있습니다", "Profile already exists for user $userId", PROFILE_ALREADY_EXISTS)

    // 연결 종류(GitHub)에 다른 계정이 이미 연결돼 있다(409). 먼저 끊고 다시 연결한다
    fun socialLinkAlreadyConnected(type: SocialLinkType, userId: UserId) = ConflictException(
        "다른 ${type.label} 계정이 이미 연결돼 있습니다. 먼저 연결을 끊어 주세요",
        "Another $type account already connected for user $userId",
        SOCIAL_LINK_ALREADY_CONNECTED,
    )

    // 끊거나 공개 여부를 바꾸거나 저장소를 불러오려는 종류가 연결돼 있지 않다(404). 앱은 이 code를 받으면 연결부터 시킨다
    fun socialLinkNotConnected(type: SocialLinkType, userId: UserId) = NotFoundException(
        "연결된 ${type.label} 계정이 없습니다",
        "No $type social link for user $userId",
        SOCIAL_LINK_NOT_CONNECTED,
    )

    // 공개 여부를 바꾸려는 연결 종류의 연락처(디스코드)가 없다(404): 연결돼 있지 않거나 사용자 이름을 아직 받지 못했다
    fun contactNotConnected(type: ContactType, userId: UserId) =
        NotFoundException("연결된 ${type.label} 계정이 없습니다", "No $type contact for user $userId")

    // 고치기로 이메일·전화를 다른 값으로 바꾸거나 없던 값을 넣으려 했다(400). 이메일은 이메일 인증(POST /v1/profiles/me/email-verifications, #163),
    // 전화는 휴대폰 인증(POST /v1/profiles/me/phone-verifications, #164)으로 바꾼다
    fun changeRequiresVerification(type: ContactType, userId: UserId) = when (type) {
        ContactType.EMAIL -> InvalidInputException(
            "이메일을 바꾸려면 새 주소를 인증해 주세요",
            "Email change without verification for user $userId",
            EMAIL_CHANGE_REQUIRES_VERIFICATION,
        )

        ContactType.PHONE -> InvalidInputException(
            "전화번호를 바꾸려면 새 번호를 인증해 주세요",
            "Phone change without verification for user $userId",
            PHONE_CHANGE_REQUIRES_VERIFICATION,
        )

        else -> error("Not a verifiable contact: $type")
    }

    // 형식 틀림·예약어는 400, 사용 중은 409. code는 HandleProblem.code(HANDLE_INVALID·HANDLE_RESERVED·HANDLE_TAKEN)
    fun handle(problem: HandleProblem, handle: String): RuntimeException = when (problem) {
        HandleProblem.INVALID -> InvalidInputException(
            "핸들은 ${HandleRules.MIN_LENGTH}~${HandleRules.MAX_LENGTH}자의 영문 소문자·숫자·밑줄·마침표로 쓰고, " +
                "마침표는 처음과 끝에 두거나 이어 쓸 수 없습니다",
            "Invalid handle",
            problem.code,
        )

        HandleProblem.RESERVED -> InvalidInputException("쓸 수 없는 핸들입니다", "Reserved handle: $handle", problem.code)

        HandleProblem.TAKEN -> ConflictException("이미 쓰고 있는 핸들입니다", "Handle taken: $handle", problem.code)
    }
}
