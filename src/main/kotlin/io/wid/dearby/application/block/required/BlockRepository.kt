package io.wid.dearby.application.block.required

import io.wid.dearby.application.block.BlockedUser
import io.wid.dearby.domain.UserId
import java.time.OffsetDateTime

// 회원 차단 저장소(user_blocks). 구현은 adaptor/persistence
interface BlockRepository {

    // 차단한다. 이미 차단했으면 그대로(처음 시각을 둔다). 계정이 없으면 false
    fun save(blockerId: UserId, blockedId: UserId, at: OffsetDateTime): Boolean

    // 푼다. 없으면 false
    fun delete(blockerId: UserId, blockedId: UserId): Boolean

    // 내가 차단한 회원(탈퇴한 사람은 빼고) 최근에 차단한 순
    fun findBlocked(blockerId: UserId): List<BlockedUser>

    // others 가운데 나와 어느 쪽으로든 차단한 사이인 사람
    fun findBlockedEitherWay(userId: UserId, others: Collection<UserId>): Set<UserId>

    // others 가운데 나(userId)를 프로필로 신고한 사람(신고 상태와 관계없이, reports를 읽기만 한다)
    fun findReporters(userId: UserId, others: Collection<UserId>): Set<UserId>

    // a가 b를 차단했는지
    fun exists(blockerId: UserId, blockedId: UserId): Boolean
}
