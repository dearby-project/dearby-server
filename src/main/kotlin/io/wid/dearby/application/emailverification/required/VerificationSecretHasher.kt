package io.wid.dearby.application.emailverification.required

import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.emailverification.EmailVerificationId

// 인증 코드·링크 토큰을 DB에 원문으로 두지 않으려고 서버 비밀로 해시한다(#163). 구현은 adaptor/security.
// 코드는 6자리라 값만 해시하면 DB가 새었을 때 백만 번이면 맞춰 볼 수 있다. 그래서 DB에 없는 서버 비밀로 HMAC을 하고 요청·사용자 id를 섞는다
interface VerificationSecretHasher {

    // HMAC-SHA256(서버 비밀, 요청 id·사용자 id·코드)의 hex 64자
    fun codeHash(emailVerificationId: EmailVerificationId, userId: UserId, code: String): String

    // HMAC-SHA256(서버 비밀, 토큰)의 hex 64자. 같은 토큰은 늘 같은 값이라 이것으로 요청을 찾는다
    fun tokenHash(token: String): String
}
