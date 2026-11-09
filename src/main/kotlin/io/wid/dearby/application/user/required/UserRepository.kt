package io.wid.dearby.application.user.required

import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.user.User
import java.time.OffsetDateTime

// 사용자 저장소. 구현은 adaptor/persistence. 탈퇴한 사용자도 행이 남아 있는 동안(2년) 찾는다(User.deletedAt)
interface UserRepository {

    fun findById(id: UserId): User?

    // 트랜잭션 안에서 사용자 행을 잠그고(select for update) 읽는다. 없는 사용자면 null
    fun findForUpdate(id: UserId): User?

    // 사용자와 역할을 만든다. 가입 시각(created_at)은 지금
    fun create(user: User)

    // 탈퇴 시각(deleted_at)을 user.deletedAt으로 바꾼다(탈퇴·복구). findForUpdate로 잠근 사용자를 넘긴다
    fun updateDeletedAt(user: User)

    // before 전에 탈퇴한 사용자를 지우고 그 수를 돌려준다. 역할·연결·refresh token·프로필·프로젝트·기기 토큰은 FK cascade로 함께 지워지고
    // 신고의 신고한 사람·처리한 관리자 id는 비워진다
    fun deleteWithdrawnBefore(before: OffsetDateTime): Int
}
