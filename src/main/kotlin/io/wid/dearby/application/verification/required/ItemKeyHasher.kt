package io.wid.dearby.application.verification.required

import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.verification.VerifiedSource

// 확인 기록의 항목 키를 DB에 평문으로 두지 않으려고 서버 비밀로 해시한다(#82). 구현은 adaptor/security
interface ItemKeyHasher {

    // HMAC-SHA256(서버 비밀, "사용자 id|출처|키")의 hex 64자. 같은 입력은 늘 같은 값이고 서버 비밀 없이는 키를 맞춰 볼 수 없다
    fun hash(userId: UserId, verifiedSource: VerifiedSource, itemKey: String): String
}
