package io.wid.dearby.adaptor.web.v1.contactshare

import io.wid.dearby.application.contactshare.ContactListEntry
import io.wid.dearby.application.contactshare.ContactShareService
import io.wid.dearby.domain.user.User
import io.wid.dearby.domain.user.UserRole
import jakarta.annotation.security.PermitAll
import jakarta.annotation.security.RolesAllowed
import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

// 참가자 목록에서 공유(docs/api/contact-share.md). 호스트의 켜기는 활동 본문과 따로 된 주소다(그 칸을 모르는 관리 화면이 끄지 않게)
@RestController
@RequestMapping("/v1")
class ContactShareController(private val contactShareService: ContactShareService) {

    // 활동의 연락처 공유(호스트가 켰는지, 목록을 닫는 날). 토큰 없이
    @PermitAll
    @GetMapping("/activities/{id}/contact-share")
    fun settings(@PathVariable("id") id: UUID, user: User?) = contactShareService.settings(id, user)

    // 호스트가 켜기 · 끄기(activity.edit)
    @RolesAllowed(UserRole.Name.USER, UserRole.Name.ADMIN)
    @PutMapping("/activities/{id}/contact-share")
    fun setEnabled(@PathVariable("id") id: UUID, @RequestBody request: ContactShareRequest, user: User) =
        contactShareService.setEnabled(user, id, request.enabled)

    // 참가자 목록(나도 켰거나 호스트일 때)
    @RolesAllowed(UserRole.Name.USER, UserRole.Name.ADMIN)
    @GetMapping("/activities/{id}/contact-list")
    fun list(@PathVariable("id") id: UUID, user: User): ContactListResponse {
        val items = contactShareService.list(user, id)
        return ContactListResponse(items, items.size)
    }

    // 목록에서 명함 건네기. 200과 그 상대의 목록 한 줄
    @RolesAllowed(UserRole.Name.USER, UserRole.Name.ADMIN)
    @PostMapping("/activities/{id}/card-gifts")
    fun give(@PathVariable("id") id: UUID, @Valid @RequestBody request: CardGiftRequest, user: User): ContactListEntry =
        contactShareService.give(user, id, request.handle, request.cardId)

    // 그 활동에서 내 공유 상태
    @RolesAllowed(UserRole.Name.USER, UserRole.Name.ADMIN)
    @GetMapping("/my-activities/{activityId}/contact-share")
    fun mine(@PathVariable activityId: UUID, user: User) = contactShareService.mine(user, activityId)

    // 목록에 나 보이기 켜기
    @RolesAllowed(UserRole.Name.USER, UserRole.Name.ADMIN)
    @PutMapping("/my-activities/{activityId}/contact-share")
    fun show(@PathVariable activityId: UUID, user: User) = contactShareService.setShown(user, activityId, true)

    // 목록에 나 보이기 끄기
    @RolesAllowed(UserRole.Name.USER, UserRole.Name.ADMIN)
    @DeleteMapping("/my-activities/{activityId}/contact-share")
    fun hide(@PathVariable activityId: UUID, user: User) = contactShareService.setShown(user, activityId, false)
}

data class ContactShareRequest(val enabled: Boolean)

data class CardGiftRequest(@field:NotBlank @field:Size(max = 30) val handle: String, val cardId: UUID? = null)

data class ContactListResponse(val items: List<ContactListEntry>, val totalCount: Int)
