package io.wid.dearby.application.auth.required

import io.wid.dearby.domain.ServiceUnavailableException

// 증표에 들어갈 1회용 nonce 발급(구글·애플). 그 제공자의 IdentityVerifier 구현이 함께 구현한다(발급한 nonce를 증표 확인 때 소비한다)
interface NonceIssuer {

    /**
     * @throws ServiceUnavailableException 제공자 설정이 비어 꺼져 있을 때(PROVIDER_DISABLED)
     */
    @Throws(ServiceUnavailableException::class)
    fun issueNonce(): String
}
