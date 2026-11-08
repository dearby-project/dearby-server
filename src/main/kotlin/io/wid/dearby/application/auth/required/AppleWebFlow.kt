package io.wid.dearby.application.auth.required

import io.wid.dearby.application.auth.AppleWebCallback
import io.wid.dearby.domain.ServiceUnavailableException
import java.net.URI

// 애플 웹 방식(Android)의 시작과 콜백. 구현은 adaptor/identity/apple
interface AppleWebFlow {

    /**
     * 앱이 만든 verifier의 SHA-256(base64url)을 받아 두고 애플 인가 주소를 준다.
     * @throws ServiceUnavailableException 애플 설정(APPLE_CLIENT_IDS·Services ID·콜백 주소)이 비어 있을 때(PROVIDER_DISABLED)
     */
    @Throws(ServiceUnavailableException::class)
    fun start(verifierHash: String): String

    // 애플이 돌려준 결과를 확인하고 앱으로 돌려보낼 주소(성공이면 1회용 code, 아니면 error)를 만든다. 실패도 예외 대신 주소로 알린다
    fun complete(callback: AppleWebCallback): URI
}
