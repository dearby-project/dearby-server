package io.wid.dearby.adaptor.web.v1.blocks

import io.wid.dearby.application.block.BlockService
import io.wid.dearby.application.block.BlockedUserView
import io.wid.dearby.domain.user.User
import io.wid.dearby.domain.user.UserRole
import jakarta.annotation.security.RolesAllowed
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.time.OffsetDateTime

// 회원 차단(docs/api/block.md). 핸들로 가리키는 내 차단이다(README "주소": 다른 자원의 키로 가리키는 자기 자원). 목록은 /me(me는 핸들 예약어)
@RestController
@RequestMapping("/v1/blocks")
class BlockController(private val blockService: BlockService) {

    // 내 차단 목록(최근에 차단한 순)
    @RolesAllowed(UserRole.Name.USER)
    @GetMapping("/me")
    fun list(user: User) = BlockListResponse(blockService.blocked(user.id).map(BlockedUserResponse::from))

    // 차단한다. 200(이미 차단했어도). 없는 핸들 404 PROFILE_NOT_FOUND, 나 자신 400
    @RolesAllowed(UserRole.Name.USER)
    @PutMapping("/{handle}")
    fun block(@PathVariable handle: String, user: User) = BlockedUserResponse.from(blockService.block(user, handle))

    // 푼다. 차단하지 않았어도 204. 없는 핸들 404
    @RolesAllowed(UserRole.Name.USER)
    @DeleteMapping("/{handle}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun unblock(@PathVariable handle: String, user: User) = blockService.unblock(user, handle)
}

data class BlockListResponse(val items: List<BlockedUserResponse>, val totalCount: Int = items.size)

data class BlockedUserResponse(
    val handle: String,
    val name: String,
    val imageUrl: String?,
    val blockedAt: OffsetDateTime,
) {
    companion object {
        fun from(view: BlockedUserView) =
            BlockedUserResponse(view.blocked.handle, view.blocked.name, view.imageUrl, view.blocked.blockedAt)
    }
}
