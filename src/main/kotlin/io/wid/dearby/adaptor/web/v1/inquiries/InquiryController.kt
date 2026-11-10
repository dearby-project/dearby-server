package io.wid.dearby.adaptor.web.v1.inquiries

import io.wid.dearby.application.inquiry.InquiryPage
import io.wid.dearby.application.inquiry.InquiryService
import io.wid.dearby.domain.inquiry.Inquiry
import io.wid.dearby.domain.inquiry.InquiryStatus
import io.wid.dearby.domain.user.User
import io.wid.dearby.domain.user.UserRole
import jakarta.annotation.security.PermitAll
import jakarta.annotation.security.RolesAllowed
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.time.OffsetDateTime
import java.util.UUID

// 지원팀 문의(docs/api/inquiry.md, #70). 보내기는 토큰 없이도 받고(@PermitAll) 목록·처리 표시는 관리자(ADMIN)만 한다.
// UUID가 아닌 inquiryId, 모르는 status는 400(ApiExceptionHandler)
@RestController
@RequestMapping("/v1/inquiries")
class InquiryController(private val inquiryService: InquiryService) {

    // 201과 문의 id·받은 시각. 토큰이 있으면 보낸 사용자를 함께 저장한다(잘못됐거나 만료된 토큰은 필터가 401).
    // 이메일·내용이 규칙에 맞지 않으면 400, 횟수 제한에 걸리면 429 INQUIRY_RATE_LIMITED
    @PermitAll
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    fun create(@RequestBody request: InquiryRequest, user: User?) = InquiryReceiptResponse.from(
        inquiryService.receive(user?.id, request.email, request.content),
    )

    // 최신순 목록. status로 거르고(빼면 모두) page는 0부터, size는 1~100(기본 20). 범위 밖이면 400
    @RolesAllowed(UserRole.Name.ADMIN)
    @GetMapping
    fun list(
        @RequestParam("status", required = false) status: InquiryStatus?,
        @RequestParam("page", defaultValue = "0") page: Int,
        @RequestParam("size", defaultValue = "20") size: Int,
    ) = InquiryListResponse.from(inquiryService.list(status, page, size))

    // 문의를 RESOLVED(처리함)나 DISMISSED(닫음)로 표시하고 200과 그 문의를 준다. 처리한 관리자는 토큰의 사용자다.
    // 처리한 문의도 다른 상태로 고칠 수 있고 이미 그 상태면 바꾸지 않고 200이다. PENDING을 보내면 400, 없는 문의 404
    @RolesAllowed(UserRole.Name.ADMIN)
    @PatchMapping("/{inquiryId}")
    fun review(@PathVariable("inquiryId") inquiryId: UUID, @RequestBody request: InquiryStatusRequest, user: User) =
        InquiryResponse.from(inquiryService.review(inquiryId, user.id, request.status))
}

// 보내기 본문. 둘 다 꼭 넣는다(빠지면 읽을 수 없는 본문 400)
data class InquiryRequest(val email: String, val content: String)

data class InquiryStatusRequest(val status: InquiryStatus)

// createdAt은 받은 시각
data class InquiryReceiptResponse(val id: UUID, val createdAt: OffsetDateTime) {
    companion object {
        fun from(inquiry: Inquiry) = InquiryReceiptResponse(inquiry.id, inquiry.createdAt)
    }
}

// 목록·처리 표시의 문의 하나. senderId는 비로그인으로 보냈거나 그 사용자 행이 지워지면 null이고,
// reviewerId·reviewedAt은 처리 전이면 null
data class InquiryResponse(
    val id: UUID,
    val senderId: UUID?,
    val email: String,
    val content: String,
    val status: InquiryStatus,
    val createdAt: OffsetDateTime,
    val reviewerId: UUID?,
    val reviewedAt: OffsetDateTime?,
) {
    companion object {
        fun from(inquiry: Inquiry) = InquiryResponse(
            id = inquiry.id,
            senderId = inquiry.senderId,
            email = inquiry.email,
            content = inquiry.content,
            status = inquiry.status,
            createdAt = inquiry.createdAt,
            reviewerId = inquiry.reviewerId,
            reviewedAt = inquiry.reviewedAt,
        )
    }
}

// totalCount는 같은 조건(status)의 전체 문의 수(쪽과 무관)
data class InquiryListResponse(val items: List<InquiryResponse>, val totalCount: Int) {
    companion object {
        fun from(inquiryPage: InquiryPage) = InquiryListResponse(
            inquiryPage.inquiries.map(InquiryResponse::from),
            inquiryPage.totalCount,
        )
    }
}
