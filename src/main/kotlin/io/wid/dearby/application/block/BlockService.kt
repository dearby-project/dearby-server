package io.wid.dearby.application.block

import io.wid.dearby.application.block.required.BlockRepository
import io.wid.dearby.application.profile.ProfileService
import io.wid.dearby.application.upload.UploadService
import io.wid.dearby.domain.AuthenticationFailedException
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.user.User
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime
import java.time.ZoneOffset

// 회원 차단(docs/api/block.md, 계약 02 "QR 교환" · "참가자 목록에서 공유" · "활동 안에서 팀 꾸리기"). 차단은 한 사람이 다른 사람에게 거는 것이고
// 그 효과는 대개 두 방향이다(어느 쪽이 걸었든 명함 교환 · 건네기와 팀 초대 · 요청이 안 되고 참가자 목록에서 서로 보이지 않는다).
// profile(핸들로 찾기)을 한 방향으로 부르고, 효과를 거는 도메인(card · contactshare · team)이 이 서비스를 한 방향으로 부른다.
// 차단은 상대에게 알리지 않는다
@Service
class BlockService(
    private val blockRepository: BlockRepository,
    private val profileService: ProfileService,
    private val uploadService: UploadService,
) {

    /**
     * 그 핸들의 회원을 차단한다. 이미 차단했으면 그대로다.
     * @throws NotFoundException 그 핸들의 프로필이 없을 때(PROFILE_NOT_FOUND)
     * @throws InvalidInputException 자기 자신일 때
     * @throws AuthenticationFailedException 계정이 지워졌을 때
     */
    @Throws(NotFoundException::class, InvalidInputException::class, AuthenticationFailedException::class)
    @Transactional
    fun block(user: User, handle: String): BlockedUserView {
        val target = profileService.findByHandle(handle)
        if (target.userId == user.id) throw InvalidInputException("자기 자신은 차단할 수 없습니다", "Block self: ${user.id}")
        if (!blockRepository.save(user.id, target.userId, now())) {
            throw AuthenticationFailedException("계정을 찾을 수 없습니다", "User not found: ${user.id}")
        }
        return blocked(user.id).first { it.blocked.userId == target.userId }
    }

    /**
     * 그 핸들의 회원 차단을 푼다. 차단하지 않았어도 그대로 끝난다.
     * @throws NotFoundException 그 핸들의 프로필이 없을 때(PROFILE_NOT_FOUND)
     */
    @Throws(NotFoundException::class)
    @Transactional
    fun unblock(user: User, handle: String) {
        blockRepository.delete(user.id, profileService.findByHandle(handle).userId)
    }

    // 내 차단 목록(최근에 차단한 순, 탈퇴한 사람은 빼고)
    @Transactional(readOnly = true)
    fun blocked(userId: UserId): List<BlockedUserView> =
        blockRepository.findBlocked(userId).map { BlockedUserView(it, uploadService.publicUrl(it.imageKey)) }

    // 두 사람이 어느 쪽으로든 차단한 사이인지(명함 교환 · 팀 초대가 막힌다)
    @Transactional(readOnly = true)
    fun blockedEitherWay(a: UserId, b: UserId): Boolean =
        a != b && blockRepository.findBlockedEitherWay(a, listOf(b)).isNotEmpty()

    // a가 b를 차단했는지(내가 건 차단은 "차단을 풀어야" 한다고 알리고, 상대가 건 차단은 상대가 없는 것처럼 다룬다)
    @Transactional(readOnly = true)
    fun blocks(blockerId: UserId, blockedId: UserId): Boolean = blockRepository.exists(blockerId, blockedId)

    // others 가운데 viewer에게 숨길 사람(참가자 목록, 계약 "신고 · 차단한 상대에게는 내 카드가 보이지 않습니다"): 어느 쪽으로든 차단한 사이이거나
    // viewer를 프로필로 신고한 사람
    @Transactional(readOnly = true)
    fun hiddenFrom(viewerId: UserId, others: Collection<UserId>): Set<UserId> {
        if (others.isEmpty()) return emptySet()
        return blockRepository.findBlockedEitherWay(viewerId, others) + blockRepository.findReporters(viewerId, others)
    }

    // 내가 차단한 상대와 하려는 일(명함 교환 · 건네기, 팀 초대 · 요청): 차단을 풀어야 한다
    fun blockedByMe(userId: UserId, otherId: UserId) =
        ConflictException("차단한 회원입니다. 차단을 풀면 할 수 있습니다", "Blocked by $userId: $otherId", "USER_BLOCKED")

    private fun now() = OffsetDateTime.now(ZoneOffset.UTC)
}

// 차단한 회원 하나: 사용자 id, 핸들 · 닉네임 · 사진 키(프로필), 차단한 시각
data class BlockedUser(
    val userId: UserId,
    val handle: String,
    val name: String,
    val imageKey: String?,
    val blockedAt: OffsetDateTime,
)

data class BlockedUserView(val blocked: BlockedUser, val imageUrl: String?)
