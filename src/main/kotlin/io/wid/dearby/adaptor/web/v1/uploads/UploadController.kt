package io.wid.dearby.adaptor.web.v1.uploads

import io.wid.dearby.application.upload.UploadService
import io.wid.dearby.application.upload.UploadTicket
import io.wid.dearby.domain.upload.UploadPurpose
import io.wid.dearby.domain.user.User
import io.wid.dearby.domain.user.UserRole
import jakarta.annotation.security.RolesAllowed
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.time.OffsetDateTime
import java.util.UUID

// 파일 업로드(docs/api/uploads.md). 로그인 사용자(USER)가 올릴 주소를 받는다. 파일은 그 주소로 저장소에 바로 올리고(서버를 거치지 않는다)
// 업로드 id를 파일을 받는 API(프로필 사진·프로그램 커버와 로고·조직 로고·관련 앱 아이콘, #130)에 보낸다.
// 모르는 purpose는 읽을 수 없는 본문 400(ApiExceptionHandler)
@RestController
@RequestMapping("/v1/uploads")
class UploadController(private val uploadService: UploadService) {

    // 201과 업로드 id·PUT 주소·보낼 헤더·주소가 끝나는 시각. 허용하지 않은 종류 400 UPLOAD_TYPE_NOT_ALLOWED,
    // 최대보다 크면 400 UPLOAD_TOO_LARGE, 한 사용자가 10분에 30번 넘게 받으면 429 UPLOAD_RATE_LIMITED,
    // 저장소 설정이 없으면 503 STORAGE_DISABLED
    @RolesAllowed(UserRole.Name.USER)
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    fun create(@RequestBody request: UploadRequest, user: User) =
        UploadResponse.from(uploadService.issue(user.id, request.purpose, request.contentType, request.size))
}

// contentType은 MIME 이름(image/png 등), size는 바이트 수. 모두 꼭 넣는다(빠지면 읽을 수 없는 본문 400)
data class UploadRequest(val purpose: UploadPurpose, val contentType: String, val size: Long)

// method는 늘 PUT. 본문은 신청한 size와 같은 길이여야 하고 headers를 그대로 붙인다
data class UploadResponse(
    val id: UUID,
    val method: String,
    val url: String,
    val headers: Map<String, String>,
    val expiresAt: OffsetDateTime,
) {
    companion object {
        fun from(uploadTicket: UploadTicket) = UploadResponse(
            id = uploadTicket.id,
            method = "PUT",
            url = uploadTicket.presignedPut.url,
            headers = uploadTicket.presignedPut.headers,
            expiresAt = uploadTicket.presignedPut.expiresAt,
        )
    }
}
