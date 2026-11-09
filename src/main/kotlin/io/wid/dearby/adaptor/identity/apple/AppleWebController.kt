package io.wid.dearby.adaptor.identity.apple

import jakarta.annotation.security.PermitAll
import jakarta.validation.Valid
import jakarta.validation.constraints.Pattern
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.ModelAttribute
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

// 애플 웹 방식(Android, docs/api/auth.md "애플"): 인가 주소 받기 → 애플 form_post 콜백 → 앱 주소(dearby://auth/apple)로 1회용 code.
// 마지막 단계는 SignInController의 POST /v1/auth/apple-web(로그인) 또는 IdentityController의 POST /v1/identities/apple-web(연결).
// 애플 웹 방식 주소는 apple-web 한 칸으로 묶는다(2026-11-09 사용자 결정). 토큰 없이 받는다(@PermitAll)
@RestController
@RequestMapping("/v1/auth/apple-web")
class AppleWebController(private val appleLoginProvider: AppleLoginProvider) {

    // 앱이 Custom Tab으로 열 애플 인가 주소. Services ID·콜백 주소가 없으면 503
    @PermitAll
    @PostMapping("/start")
    fun start(@Valid @RequestBody request: AppleWebStartRequest) =
        AppleWebStartResponse(appleLoginProvider.startWeb(request.verifierHash))

    // 애플이 사용자 브라우저에서 form_post로 보낸다. 결과(1회용 code 또는 error)를 붙여 앱으로 303
    @PermitAll
    @PostMapping("/callback", consumes = [MediaType.APPLICATION_FORM_URLENCODED_VALUE])
    fun callback(@ModelAttribute form: AppleCallbackForm): ResponseEntity<Void> =
        ResponseEntity.status(HttpStatus.SEE_OTHER).location(appleLoginProvider.completeWeb(form)).build()
}

// verifierHash = 앱이 만든 무작위 verifier의 SHA-256(base64url, 패딩 없음, 43자)
data class AppleWebStartRequest(@field:Pattern(regexp = "^[A-Za-z0-9_-]{43}$") val verifierHash: String)

data class AppleWebStartResponse(val authorizeUrl: String)

// 애플 form_post 본문(application/x-www-form-urlencoded). 모두 선택 값: 취소·오류면 state·error만 오고, user(이름 JSON)는 첫 인가 때만 온다.
// code는 애플의 authorization code(애플 토큰으로 바꿔 둔다). 애플이 보내는 이름 id_token은 SnakeCaseBinding이 idToken에 넣는다
data class AppleCallbackForm(
    val state: String? = null,
    val idToken: String? = null,
    val code: String? = null,
    val user: String? = null,
    val error: String? = null,
)
