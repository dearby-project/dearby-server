package io.wid.dearby.application.user

import io.wid.dearby.application.user.required.UserRepository
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.user.User
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

// 계정: 사용자 찾기. 프로필은 다루지 않는다
@Service
class UserService(private val users: UserRepository) {

    @Transactional(readOnly = true)
    fun findById(id: UserId): User? = users.findById(id)
}
