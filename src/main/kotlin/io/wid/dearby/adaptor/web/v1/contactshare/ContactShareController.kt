package io.wid.dearby.adaptor.web.v1.contactshare

import io.wid.dearby.adaptor.web.preferredLanguage
import io.wid.dearby.adaptor.web.v1.profiles.CurrentJobResponse
import io.wid.dearby.adaptor.web.v1.profiles.JobCategoryRefResponse
import io.wid.dearby.adaptor.web.v1.profiles.currentJobResponses
import io.wid.dearby.adaptor.web.v1.profiles.desiredJobResponses
import io.wid.dearby.application.contactshare.ContactListEntry
import io.wid.dearby.application.contactshare.ContactShareService
import io.wid.dearby.application.contactshare.MyContactShare
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.Language
import io.wid.dearby.domain.profile.EmploymentStatus
import io.wid.dearby.domain.user.User
import io.wid.dearby.domain.user.UserRole
import jakarta.annotation.security.PermitAll
import jakarta.annotation.security.RolesAllowed
import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size
import org.springframework.http.HttpHeaders
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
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
    fun list(
        @PathVariable("id") id: UUID,
        user: User,
        @RequestHeader(HttpHeaders.ACCEPT_LANGUAGE, required = false) acceptLanguage: String?,
    ): ContactListResponse {
        val language = preferredLanguage(acceptLanguage)
        val items = contactShareService.list(user, id).map { ContactListEntryResponse.from(it, language) }
        return ContactListResponse(items, items.size)
    }

    // 목록에서 명함 건네기. 200과 그 상대의 목록 한 줄
    @RolesAllowed(UserRole.Name.USER, UserRole.Name.ADMIN)
    @PostMapping("/activities/{id}/card-gifts")
    fun give(
        @PathVariable("id") id: UUID,
        @Valid @RequestBody request: CardGiftRequest,
        user: User,
        @RequestHeader(HttpHeaders.ACCEPT_LANGUAGE, required = false) acceptLanguage: String?,
    ) = ContactListEntryResponse.from(
        contactShareService.give(user, id, request.handle, request.cardId),
        preferredLanguage(acceptLanguage),
    )

    // 그 활동에서 내 공유 상태
    @RolesAllowed(UserRole.Name.USER, UserRole.Name.ADMIN)
    @GetMapping("/my-activities/{activityId}/contact-share")
    fun mine(@PathVariable activityId: UUID, user: User) = contactShareService.mine(user, activityId)

    // 목록에 나 보이기 켜기
    @RolesAllowed(UserRole.Name.USER, UserRole.Name.ADMIN)
    @PutMapping("/my-activities/{activityId}/contact-share")
    fun show(@PathVariable activityId: UUID, user: User) = contactShareService.setShown(user, activityId, true)

    // "처음 들어가면 묻기"를 물었다고 남기기. 본문 {asked: true}만 받는다(되돌리는 화면이 없다)
    @RolesAllowed(UserRole.Name.USER, UserRole.Name.ADMIN)
    @PatchMapping("/my-activities/{activityId}/contact-share")
    fun ask(@PathVariable activityId: UUID, @RequestBody request: ContactShareAskRequest, user: User): MyContactShare {
        if (request.asked != true) throw InvalidInputException("요청 값이 올바르지 않습니다: asked")
        return contactShareService.markAsked(user, activityId)
    }

    // 목록에 나 보이기 끄기
    @RolesAllowed(UserRole.Name.USER, UserRole.Name.ADMIN)
    @DeleteMapping("/my-activities/{activityId}/contact-share")
    fun hide(@PathVariable activityId: UUID, user: User) = contactShareService.setShown(user, activityId, false)
}

data class ContactShareRequest(val enabled: Boolean)

// asked는 true만 받는다(빠지거나 false면 400)
data class ContactShareAskRequest(val asked: Boolean? = null)

data class CardGiftRequest(@field:NotBlank @field:Size(max = 30) val handle: String, val cardId: UUID? = null)

data class ContactListResponse(val items: List<ContactListEntryResponse>, val totalCount: Int)

// 목록 한 줄. 앞의 여섯 칸은 처음 모양 그대로이고, 그 뒤에 공개 프로필의 요약(소개 bio, 직업 employmentStatus · currentJobs ·
// desiredJobs · jobSeeking. GET /v1/profiles/{handle}의 공개용 프로필과 같은 값이고 공개로 켜지 않았으면 null · 빈 배열 · false)과
// 내가 지금 건넨 명함의 이름(givenCardName, 건넨 것이 없거나 거뒀으면 null)을 더했다
data class ContactListEntryResponse(
    val handle: String,
    val name: String,
    val imageUrl: String?,
    val selfRecorded: Boolean,
    val givenCardId: UUID?,
    val receivedCardId: UUID?,
    val bio: String?,
    val employmentStatus: EmploymentStatus?,
    val currentJobs: List<CurrentJobResponse>,
    val desiredJobs: List<JobCategoryRefResponse>,
    val jobSeeking: Boolean,
    val givenCardName: String?,
) {
    companion object {
        fun from(entry: ContactListEntry, language: Language?) = with(entry) {
            ContactListEntryResponse(
                handle = handle,
                name = name,
                imageUrl = imageUrl,
                selfRecorded = selfRecorded,
                givenCardId = givenCardId,
                receivedCardId = receivedCardId,
                bio = profile.profile.bio,
                employmentStatus = profile.profile.employmentStatus,
                currentJobs = profile.jobs.currentJobResponses(language),
                desiredJobs = profile.jobs.desiredJobResponses(language),
                jobSeeking = profile.profile.jobSeeking,
                givenCardName = givenCardName,
            )
        }
    }
}
