package io.wid.dearby.adaptor.web.v1.auth

import io.wid.dearby.application.auth.AppleWebCallback
import io.wid.dearby.application.auth.AuthService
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
import tools.jackson.databind.json.JsonMapper

// 애플 웹 방식(Android, docs/api/auth.md "애플"): 인가 주소 받기 → 애플 form_post 콜백 → 앱 주소(dearby://auth/apple)로 1회용 code.
// 마지막 단계는 SignInController의 /apple/web/exchange(로그인) 또는 IdentityController의 /apple/web/exchange(연결). 토큰 없이 받는다(@PermitAll)
@RestController
@RequestMapping("/v1/auth/apple")
class AppleWebController(private val auth: AuthService) {

    private val json = JsonMapper.builder().build()

    // 앱이 Custom Tab으로 열 애플 인가 주소. Services ID·콜백 주소가 없으면 503
    @PermitAll
    @PostMapping("/web/start")
    fun start(@Valid @RequestBody request: AppleWebStartRequest) =
        AppleWebStartResponse(auth.startAppleWeb(request.verifierHash))

    // 애플이 사용자 브라우저에서 form_post로 보낸다. 결과(1회용 code 또는 error)를 붙여 앱으로 303
    @PermitAll
    @PostMapping("/callback", consumes = [MediaType.APPLICATION_FORM_URLENCODED_VALUE])
    fun callback(@ModelAttribute form: AppleCallbackForm): ResponseEntity<Void> {
        val callback = AppleWebCallback(form.state, form.idToken, form.code, nameFrom(form.user), form.error)
        return ResponseEntity.status(HttpStatus.SEE_OTHER).location(auth.completeAppleWeb(callback)).build()
    }

    // 첫 인가 때만 오는 user = {"name":{"firstName","lastName"},"email"}. 한글 이름은 성+이름을 붙여 쓴다
    private fun nameFrom(user: String?): String? {
        val name = user?.let { runCatching { json.readTree(it).path("name") }.getOrNull() } ?: return null
        val first = name.path("firstName").asString("").trim()
        val last = name.path("lastName").asString("").trim()
        if (first.isEmpty() && last.isEmpty()) return null
        return if ((first + last).any { it in '가'..'힣' }) {
            last + first
        } else {
            listOf(first, last).filter { it.isNotEmpty() }.joinToString(" ")
        }
    }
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
