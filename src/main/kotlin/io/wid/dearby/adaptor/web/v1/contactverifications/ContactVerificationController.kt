package io.wid.dearby.adaptor.web.v1.contactverifications

import io.wid.dearby.adaptor.web.v1.profiles.MyProfileResponse
import io.wid.dearby.adaptor.web.v1.profiles.myProfileResponse
import io.wid.dearby.application.contactverification.ContactVerificationService
import io.wid.dearby.application.upload.UploadService
import io.wid.dearby.domain.profile.ContactType
import io.wid.dearby.domain.user.User
import io.wid.dearby.domain.user.UserRole
import jakarta.annotation.security.RolesAllowed
import org.springframework.http.HttpHeaders
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RestController

// 연락처 인증(이메일 #163, 전화 #164, docs/api/email-verification.md·phone-verification.md). 웹·iOS·Android가 Firebase 인증을 마치고 받은 ID 토큰을 보낸다.
// 값은 토큰의 것만 믿고 본문으로 받지 않는다. 내 프로필에 딸려 /v1/profiles/me 아래다(로그인 필요). 성공하면 바뀐 내 프로필(GET /v1/profiles/me와 같은 모양)
@RestController
class ContactVerificationController(
    private val contactVerificationService: ContactVerificationService,
    private val uploadService: UploadService,
) {

    // Firebase 이메일 링크 로그인의 토큰
    @RolesAllowed(UserRole.Name.USER)
    @PostMapping("/v1/profiles/me/email-verifications")
    fun verifyEmail(
        @RequestBody request: ContactVerificationRequest,
        user: User,
        @RequestHeader(HttpHeaders.ACCEPT_LANGUAGE, required = false) acceptLanguage: String?,
    ): MyProfileResponse = myProfileResponse(
        contactVerificationService.verify(user.id, ContactType.EMAIL, request.idToken),
        uploadService,
        acceptLanguage,
    )

    // Firebase 전화 인증(문자 코드)의 토큰
    @RolesAllowed(UserRole.Name.USER)
    @PostMapping("/v1/profiles/me/phone-verifications")
    fun verifyPhone(
        @RequestBody request: ContactVerificationRequest,
        user: User,
        @RequestHeader(HttpHeaders.ACCEPT_LANGUAGE, required = false) acceptLanguage: String?,
    ): MyProfileResponse = myProfileResponse(
        contactVerificationService.verify(user.id, ContactType.PHONE, request.idToken),
        uploadService,
        acceptLanguage,
    )
}

// Firebase ID 토큰(앱·웹의 Firebase SDK가 인증 뒤 주는 값). 다른 칸은 보지 않는다
data class ContactVerificationRequest(val idToken: String? = null)
