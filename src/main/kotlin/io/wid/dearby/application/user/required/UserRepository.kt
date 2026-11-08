package io.wid.dearby.application.user.required

import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.user.User
import java.time.OffsetDateTime

// 사용자 저장소. 구현은 adaptor/persistence
interface UserRepository {

    fun findById(id: UserId): User?

    // 사용자와 역할을 만든다. 가입 시각(created_at)은 지금
    fun create(user: User)

    // 가입 시각(users.created_at). 없는 사용자면 null
    fun findCreatedAt(id: UserId): OffsetDateTime?

    // 트랜잭션 안에서 사용자 행을 잠근다(select for update). 없는 사용자면 false
    fun lockForUpdate(id: UserId): Boolean

    // 사용자를 지운다. 역할·외부 로그인 연결·refresh token·제공자 토큰은 FK cascade로 함께 지워진다
    fun delete(id: UserId)
}
