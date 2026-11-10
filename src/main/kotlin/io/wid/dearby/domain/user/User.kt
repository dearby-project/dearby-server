package io.wid.dearby.domain.user

import io.wid.dearby.domain.UserId
import java.time.OffsetDateTime

// 사용자. roles는 저장된 역할(USER·ADMIN)이고 deletedAt은 탈퇴한 시각이다.
// access token에서 만든 User(UserArgumentResolver)는 토큰의 역할을 roles로 갖고 deletedAt을 모른다.
// 2026-11-10 사용자 결정(#71): 탈퇴는 되돌릴 수 없다. 탈퇴하면 로그인 연결을 모두 끊어 그 계정으로는 다시 로그인하지 못하고,
// 행은 내용 파기(30일)와 최소 정보 보관(2년) 때문에 남는다(Retention)
data class User(val id: UserId, val roles: List<UserRole>, val deletedAt: OffsetDateTime? = null) {

    // 탈퇴한 계정. 로그인·refresh·연결에 쓰지 않는다
    val withdrawn: Boolean get() = deletedAt != null

    // 탈퇴한 계정. 이미 탈퇴한 계정에는 부르지 않는다(탈퇴 시각을 바꾸지 않게 UserService.withdraw가 거른다)
    fun withdraw(at: OffsetDateTime): User = copy(deletedAt = at)
}
