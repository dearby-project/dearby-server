package io.wid.dearby.adaptor.identity.discord

import io.wid.dearby.adaptor.identity.ClientOrigins
import io.wid.dearby.adaptor.identity.claimValidator
import io.wid.dearby.adaptor.identity.cleanDisplayName
import io.wid.dearby.adaptor.identity.decodeIdToken
import io.wid.dearby.adaptor.identity.idTokenDecoder
import io.wid.dearby.adaptor.identity.requireSubject
import io.wid.dearby.application.auth.required.ExternalIdentity
import io.wid.dearby.application.auth.required.LoginProvider
import io.wid.dearby.application.auth.required.ProviderCredential
import io.wid.dearby.domain.AuthenticationFailedException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.UpstreamFailedException
import io.wid.dearby.domain.user.IdentityProvider
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size
import org.slf4j.LoggerFactory
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.client.ClientHttpRequestFactory
import org.springframework.security.oauth2.jwt.JwtClaimNames
import org.springframework.stereotype.Component
import org.springframework.util.LinkedMultiValueMap
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientException
import org.springframework.web.client.RestClientResponseException
import tools.jackson.databind.JsonNode

// 디스코드 로그인 확인(docs/api/auth.md "디스코드", 2026-11-08 사용자 결정: 구글·애플과 같은 ID 토큰 구조).
// 앱·웹이 PKCE(S256)로 받은 인가 코드를 client secret과 code_verifier로 바꾸고 → id_token 확인(디스코드 공개키 서명, iss https://discord.com,
// aud = DISCORD_CLIENT_ID, 만료) → sub로 계정 → /users/@me(같은 사용자인지, 이름·아바타·인증된 이메일·사용자 이름).
// state는 클라이언트가 확인하고 서버 상태는 없다. 디스코드 토큰은 저장하지 않는다. 토큰·인가 코드·응답 본문은 로그에 남기지 않는다(상태 코드와 디스코드 오류 이름만)
@Component
@EnableConfigurationProperties(DiscordProperties::class, ClientOrigins::class)
class DiscordLoginProvider(
    private val discordProperties: DiscordProperties,
    clientOrigins: ClientOrigins,
    restClientBuilder: RestClient.Builder,
    clientHttpRequestFactory: ClientHttpRequestFactory,
) : LoginProvider {

    override val provider = IdentityProvider.DISCORD

    private val log = LoggerFactory.getLogger(javaClass)

    // 받을 redirect_uri(docs/api/auth.md "redirect URI 허용 목록"): 웹·어드민 주소의 콜백, iOS·Android 앱 주소(디스코드 문서의 모바일 모양,
    // 로컬·운영 같다), DISCORD_REDIRECT_URIS. 기동할 때 한 번 남긴다
    private val allowedRedirectUris = clientOrigins.redirectUris(
        CALLBACK_PATH,
        discordProperties.redirectUris + listOfNotNull(
            discordProperties.clientId?.takeUnless(String::isBlank)?.let { "discord-$it:/authorize/callback" },
        ),
    ).also { log.info("Discord redirect URIs: {}", it) }

    private val http = restClientBuilder.baseUrl(discordProperties.apiBaseUrl)
        .defaultHeader(HttpHeaders.USER_AGENT, USER_AGENT)
        .build()
    private val decoder = idTokenDecoder(
        discordProperties.jwkSetUri,
        clientHttpRequestFactory,
        claimValidator(JwtClaimNames.ISS) { it.getClaimAsString(JwtClaimNames.ISS) == ISSUER },
        claimValidator(JwtClaimNames.AUD) { it.audience.orEmpty().contains(discordProperties.clientId) },
    )

    // 꺼져 있으면 503, 허용하지 않은 redirectUri면 디스코드를 부르지 않고 400(형식 검사는 요청 DTO가 먼저 한다)
    override fun verify(credential: ProviderCredential): DiscordIdentity {
        check(credential is DiscordCredential) { "Not a Discord credential: ${credential.provider}" }
        if (!discordProperties.isConfigured()) {
            throw LoginProvider.disabled(
                NAME,
                "dearby.discord client-id·client-secret(DISCORD_*) missing",
            )
        }
        if (credential.redirectUri !in allowedRedirectUris) {
            throw InvalidInputException("허용하지 않은 redirectUri입니다", "Discord redirectUri not in allowed list")
        }

        val token = exchange(credential)
        val scopes = token.text("scope")?.split(' ')?.toSet()
        if (scopes != null && !scopes.containsAll(REQUIRED_SCOPES)) {
            throw InvalidInputException(
                "디스코드 인가 요청의 scope에 openid identify가 있어야 합니다",
                "Discord scope without openid identify: $scopes",
            )
        }
        val idToken = token.text("id_token")
            ?: throw InvalidInputException(
                "디스코드 인가 요청의 scope에 openid가 있어야 합니다",
                "Discord token response without id_token",
            )
        val accessToken = token.text("access_token") ?: throw unavailable("Discord token response without access_token")
        val subject = decoder.decodeIdToken(idToken, NAME).requireSubject(NAME)
        val user = currentUser(accessToken)
        if (user.text("id") != subject) {
            throw AuthenticationFailedException(FAILED, "Discord /users/@me id differs from id_token sub")
        }
        // 인증되지 않은 이메일은 저장하지 않는다(email scope가 없으면 오지 않는다)
        val email = user.text("email")?.takeIf { user.path("verified").asBoolean(false) }
        val avatarUrl = user.text("avatar")?.let { "$CDN/avatars/$subject/$it.png" }
        return DiscordIdentity(
            subject,
            email,
            cleanDisplayName(user.text("global_name") ?: user.text("username")),
            avatarUrl,
            user.text("username"),
        )
    }

    // 400(invalid_grant: 코드 만료·이미 씀, verifier·redirect_uri 불일치)은 로그인 실패, 그 밖(401 invalid_client = 설정 오류, 429, 5xx, 네트워크)은 502
    private fun exchange(credential: DiscordCredential): JsonNode {
        val form = LinkedMultiValueMap<String, String>().apply {
            add("client_id", discordProperties.clientId)
            add("client_secret", discordProperties.clientSecret)
            add("grant_type", "authorization_code")
            add("code", credential.code)
            add("redirect_uri", credential.redirectUri)
            add("code_verifier", credential.codeVerifier)
        }
        return try {
            http.post().uri("/oauth2/token").contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .accept(MediaType.APPLICATION_JSON)
                .body(form).retrieve().body(JsonNode::class.java) ?: throw unavailable("Discord token response empty")
        } catch (e: RestClientResponseException) {
            val error = runCatching { e.getResponseBodyAs(JsonNode::class.java)?.text("error") }.getOrNull()
            if (e.statusCode.value() == HttpStatus.BAD_REQUEST.value()) {
                throw AuthenticationFailedException(
                    FAILED,
                    "Discord token exchange rejected: ${error ?: e.statusCode.value()}",
                    cause = e,
                )
            }
            log.warn("Discord token exchange failed: status {} error {}", e.statusCode.value(), error)
            throw unavailable("Discord token exchange failed: ${e.statusCode.value()}", e)
        } catch (e: RestClientException) {
            log.warn("Discord token exchange failed: {}", e.javaClass.simpleName)
            throw unavailable("Discord token exchange failed: ${e.javaClass.simpleName}", e)
        }
    }

    // 401이면 access token에 identify가 없거나 무효(로그인 실패), 그 밖은 502
    private fun currentUser(accessToken: String): JsonNode = try {
        http.get().uri("/users/@me").header(HttpHeaders.AUTHORIZATION, "Bearer $accessToken")
            .accept(MediaType.APPLICATION_JSON)
            .retrieve().body(JsonNode::class.java) ?: throw unavailable("Discord /users/@me empty")
    } catch (e: RestClientResponseException) {
        if (e.statusCode.value() == HttpStatus.UNAUTHORIZED.value()) {
            throw AuthenticationFailedException(FAILED, "Discord /users/@me 401", cause = e)
        }
        log.warn("Discord /users/@me failed: status {}", e.statusCode.value())
        throw unavailable("Discord /users/@me failed: ${e.statusCode.value()}", e)
    } catch (e: RestClientException) {
        log.warn("Discord /users/@me failed: {}", e.javaClass.simpleName)
        throw unavailable("Discord /users/@me failed: ${e.javaClass.simpleName}", e)
    }

    private fun unavailable(logMessage: String, cause: Throwable? = null) =
        UpstreamFailedException("$NAME 로그인을 지금 확인할 수 없습니다. 잠시 뒤 다시 시도해 주세요", logMessage, cause)

    private fun JsonNode.text(field: String): String? =
        path(field).takeIf { it.isString }?.stringValue()?.takeIf { it.isNotBlank() }

    private companion object {
        const val NAME = "디스코드"
        const val FAILED = "디스코드 로그인을 확인하지 못했습니다"
        const val ISSUER = "https://discord.com"
        const val CDN = "https://cdn.discordapp.com"

        // 웹·어드민이 디스코드 인가 뒤 돌아오는 경로(dearby-web·dearby-admin features/auth/config.ts DISCORD_CALLBACK_PATH)
        const val CALLBACK_PATH = "/auth/discord/callback"

        // 디스코드는 API 요청에 "DiscordBot (url, version)" 모양의 User-Agent를 요구한다(디스코드 연결 구현과 같은 값)
        const val USER_AGENT = "DiscordBot (https://dearby.wid.io.kr, 1)"
        val REQUIRED_SCOPES = setOf("openid", "identify")
    }
}

// 디스코드가 redirectUri로 돌려준 인가 코드, 인가 요청의 code_challenge(S256)를 만든 원래 값(RFC 7636 형식: 영문·숫자와 - . _ ~ 로 된 43~128자),
// 인가 요청에 쓴 주소 그대로(허용 목록 중 하나). 로그인·연결의 요청 본문이고 핸들러는 @Valid로 형식만 본다
data class DiscordCredential(
    @field:NotBlank @field:Size(max = 512) val code: String,
    @field:Pattern(regexp = "^[A-Za-z0-9._~-]{43,128}$") val codeVerifier: String,
    @field:NotBlank val redirectUri: String,
) : ProviderCredential {
    override val provider: IdentityProvider get() = IdentityProvider.DISCORD
}

// 디스코드 계정: id_token의 sub(사용자 id), /users/@me의 인증된 email, global_name 또는 username, 아바타 주소,
// 친구 추가에 쓰는 username(프로필 연락처의 디스코드, #49). username은 디스코드가 준 그대로이고 형식을 보지 않는다
data class DiscordIdentity(
    override val subject: String,
    override val email: String?,
    override val displayName: String?,
    override val avatarUrl: String?,
    override val username: String?,
) : ExternalIdentity {
    override val provider: IdentityProvider get() = IdentityProvider.DISCORD
}
