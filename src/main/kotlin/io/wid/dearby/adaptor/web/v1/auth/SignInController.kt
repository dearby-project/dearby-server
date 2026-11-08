package io.wid.dearby.adaptor.web.v1.auth

import io.wid.dearby.adaptor.identity.apple.AppleIdTokenCredential
import io.wid.dearby.adaptor.identity.apple.AppleWebCredential
import io.wid.dearby.adaptor.identity.discord.DiscordCredential
import io.wid.dearby.adaptor.identity.google.GoogleCredential
import io.wid.dearby.application.auth.AuthService
import io.wid.dearby.application.auth.TokenPair
import io.wid.dearby.domain.user.IdentityProvider
import jakarta.annotation.security.PermitAll
import jakarta.validation.Valid
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

// 간편 로그인(docs/api/auth.md). 본문이 제공자마다 달라 제공자별 엔드포인트로 받고, 모두 같은 AuthService.signIn을 부른다(제공자를 고르는 곳은 LoginProviders 한 곳).
// 연결된 외부 계정이면 그 사용자로, 처음 보는 외부 계정이면 사용자를 만들어 200 TokenPair. 토큰 없이 받는다(@PermitAll)
@RestController
@RequestMapping("/v1/auth")
class SignInController(private val authService: AuthService) {

    // 증표에 넣을 1회용 nonce(구글·애플, 10분). 모르는 제공자 이름·nonce를 쓰지 않는 제공자(디스코드) 400, 꺼져 있으면 503
    @PermitAll
    @PostMapping("/{provider}/nonce")
    fun nonce(@PathVariable("provider") provider: IdentityProvider) = NonceResponse(authService.issueNonce(provider))

    @PermitAll
    @PostMapping("/google")
    fun google(@Valid @RequestBody credential: GoogleCredential): TokenPair = authService.signIn(credential)

    @PermitAll
    @PostMapping("/apple")
    fun apple(@Valid @RequestBody credential: AppleIdTokenCredential): TokenPair = authService.signIn(credential)

    // 애플 웹 방식(Android)의 마지막 단계(AppleWebController의 start·callback 다음)
    @PermitAll
    @PostMapping("/apple/web/exchange")
    fun appleWeb(@Valid @RequestBody credential: AppleWebCredential): TokenPair = authService.signIn(credential)

    @PermitAll
    @PostMapping("/discord")
    fun discord(@Valid @RequestBody credential: DiscordCredential): TokenPair = authService.signIn(credential)
}

data class NonceResponse(val nonce: String)
