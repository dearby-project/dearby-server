package io.wid.dearby.application.phoneverification.required

import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.ServiceUnavailableException
import io.wid.dearby.domain.UpstreamFailedException

// Firebase 전화 인증 ID 토큰 확인(#164). 구현은 adaptor/identity/firebase
interface PhoneTokenVerifier {

    // 확인할 수 있는지(Firebase 프로젝트 설정이 있는지). 아니면 인증은 토큰을 보기 전에 503 PHONE_VERIFICATION_DISABLED다
    val enabled: Boolean

    /**
     * 토큰을 확인하고 그 토큰이 인증한 전화번호(E.164)를 돌려준다.
     * @throws ServiceUnavailableException 설정이 없을 때(PHONE_VERIFICATION_DISABLED)
     * @throws InvalidInputException 토큰이 맞지 않을 때(PHONE_TOKEN_INVALID)
     * @throws UpstreamFailedException Firebase 공개 키를 받지 못했을 때
     */
    @Throws(ServiceUnavailableException::class, InvalidInputException::class, UpstreamFailedException::class)
    fun verify(idToken: String): String
}
