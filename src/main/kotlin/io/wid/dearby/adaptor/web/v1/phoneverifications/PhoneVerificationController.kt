package io.wid.dearby.adaptor.web.v1.phoneverifications

import io.wid.dearby.adaptor.web.v1.profiles.MyProfileResponse
import io.wid.dearby.adaptor.web.v1.profiles.myProfileResponse
import io.wid.dearby.application.phoneverification.PhoneVerificationService
import io.wid.dearby.application.upload.UploadService
import io.wid.dearby.domain.user.User
import io.wid.dearby.domain.user.UserRole
import jakarta.annotation.security.RolesAllowed
import org.springframework.http.HttpHeaders
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RestController

// 휴대폰 인증(#164, docs/api/phone-verification.md). 웹·iOS·Android가 Firebase 전화 인증(문자 코드)을 마치고 받은 ID 토큰을 보낸다.
// 번호는 토큰의 것만 믿고 본문으로 받지 않는다. 내 프로필에 딸려 /v1/profiles/me 아래다(로그인 필요)
@RestController
class PhoneVerificationController(
    private val phoneVerificationService: PhoneVerificationService,
    private val uploadService: UploadService,
) {

    // 성공하면 바뀐 내 프로필(GET /v1/profiles/me와 같은 모양)
    @RolesAllowed(UserRole.Name.USER)
    @PostMapping("/v1/profiles/me/phone-verifications")
    fun verify(
        @RequestBody request: PhoneVerificationRequest,
        user: User,
        @RequestHeader(HttpHeaders.ACCEPT_LANGUAGE, required = false) acceptLanguage: String?,
    ): MyProfileResponse = myProfileResponse(
        phoneVerificationService.verify(user.id, request.idToken),
        uploadService,
        acceptLanguage,
    )
}

// Firebase ID 토큰(앱·웹의 Firebase SDK가 전화 인증 뒤 주는 값). 다른 칸은 보지 않는다
data class PhoneVerificationRequest(val idToken: String? = null)
