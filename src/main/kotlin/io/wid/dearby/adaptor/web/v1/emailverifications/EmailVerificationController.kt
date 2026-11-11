package io.wid.dearby.adaptor.web.v1.emailverifications

import io.wid.dearby.adaptor.web.preferredLanguage
import io.wid.dearby.adaptor.web.v1.profiles.MyProfileResponse
import io.wid.dearby.adaptor.web.v1.profiles.myProfileResponse
import io.wid.dearby.application.emailverification.EmailVerificationService
import io.wid.dearby.application.upload.UploadService
import io.wid.dearby.domain.user.User
import io.wid.dearby.domain.user.UserRole
import jakarta.annotation.security.PermitAll
import jakarta.annotation.security.RolesAllowed
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.time.OffsetDateTime

// 이메일 인증(#163, docs/api/email-verification.md). 프로필 이메일을 새 주소로 바꿀 때 그 주소로 코드와 링크를 보내고 둘 가운데 하나로 확인한다.
// 요청과 코드 확인은 내 프로필에 딸려 /v1/profiles/me 아래(로그인 필요), 링크 확인은 로그인 없이 웹 페이지가 부르므로 /v1/email-verifications다.
// 링크 확인은 POST만 받는다: 메일 보안 검사기가 링크를 미리 열어도(GET) 인증되지 않게 웹 페이지의 버튼이 부른다
@RestController
class EmailVerificationController(
    private val emailVerificationService: EmailVerificationService,
    private val uploadService: UploadService,
) {

    // 인증 메일을 보낸다(메일 문구의 언어는 Accept-Language). 202와 받는 주소(정리한 값)·끝나는 시각
    @RolesAllowed(UserRole.Name.USER)
    @PostMapping("/v1/profiles/me/email-verifications")
    @ResponseStatus(HttpStatus.ACCEPTED)
    fun request(
        @RequestBody request: EmailVerificationRequest,
        user: User,
        @RequestHeader(HttpHeaders.ACCEPT_LANGUAGE, required = false) acceptLanguage: String?,
    ): EmailVerificationResponse {
        val emailVerification =
            emailVerificationService.request(user.id, request.email, preferredLanguage(acceptLanguage))
        return EmailVerificationResponse(emailVerification.email, emailVerification.expiresAt)
    }

    // 코드로 인증한다. 성공하면 바뀐 내 프로필(GET /v1/profiles/me와 같은 모양)
    @RolesAllowed(UserRole.Name.USER)
    @PostMapping("/v1/profiles/me/email-verifications/confirm")
    fun confirmCode(
        @RequestBody request: EmailCodeRequest,
        user: User,
        @RequestHeader(HttpHeaders.ACCEPT_LANGUAGE, required = false) acceptLanguage: String?,
    ): MyProfileResponse = myProfileResponse(
        emailVerificationService.confirmCode(user.id, request.code),
        uploadService,
        acceptLanguage,
    )

    // 링크 토큰으로 인증한다(로그인 없이). 성공하면 가린 주소
    @PermitAll
    @PostMapping("/v1/email-verifications/confirm-link")
    fun confirmLink(@RequestBody request: EmailLinkRequest) =
        EmailLinkResponse(emailVerificationService.confirmLink(request.token))
}

data class EmailVerificationRequest(val email: String? = null)

data class EmailVerificationResponse(val email: String, val expiresAt: OffsetDateTime)

data class EmailCodeRequest(val code: String? = null)

data class EmailLinkRequest(val token: String? = null)

// 인증한 주소를 첫 글자만 남기고 가린 것(d***@example.com)
data class EmailLinkResponse(val maskedEmail: String)
