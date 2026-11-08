package io.wid.dearby.application.user.required

import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.user.User

// 사용자 저장소. 구현은 adaptor/persistence
interface UserRepository {

    fun findById(id: UserId): User?

    // 사용자와 역할을 만든다. 가입 시각(created_at)은 지금
    fun create(user: User)
}
