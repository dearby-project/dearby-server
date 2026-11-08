package io.wid.dearby.adaptor.identity.apple

import io.wid.dearby.adaptor.persistence.jooq.tables.references.APPLE_TOKENS
import io.wid.dearby.application.auth.required.ProviderToken
import io.wid.dearby.domain.user.IdentityProvider
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime
import java.time.ZoneOffset

// 보관한 애플 토큰: 폐기할 refresh token과 그 토큰을 받은 앱(번들 ID 또는 Services ID)
data class StoredAppleToken(val clientId: String, val refreshToken: String) : ProviderToken

// 애플 토큰(apple_tokens): 연결 해제·계정 삭제 때 폐기할 애플 refresh token. 기존 서비스처럼 평문으로 둔다.
// 애플 외부 계정 연결이 지워지면(연결 해제·계정 삭제) FK cascade로 함께 지워진다
@Repository
class AppleTokenRepository(private val dslContext: DSLContext) {

    // 로그인·연결 뒤 저장하거나 새 토큰으로 바꾼다(upsert). 그 애플 계정이 사용자에게 연결돼 있어야 한다
    fun save(subject: String, clientId: String, refreshToken: String) {
        val now = OffsetDateTime.now(ZoneOffset.UTC)
        dslContext.insertInto(APPLE_TOKENS)
            .set(APPLE_TOKENS.PROVIDER, IdentityProvider.APPLE.name)
            .set(APPLE_TOKENS.SUBJECT, subject)
            .set(APPLE_TOKENS.CLIENT_ID, clientId)
            .set(APPLE_TOKENS.REFRESH_TOKEN, refreshToken)
            .set(APPLE_TOKENS.UPDATED_AT, now)
            .onConflict(APPLE_TOKENS.PROVIDER, APPLE_TOKENS.SUBJECT)
            .doUpdate()
            .set(APPLE_TOKENS.CLIENT_ID, clientId)
            .set(APPLE_TOKENS.REFRESH_TOKEN, refreshToken)
            .set(APPLE_TOKENS.UPDATED_AT, now)
            .execute()
    }

    fun find(subject: String): StoredAppleToken? =
        dslContext.select(APPLE_TOKENS.CLIENT_ID, APPLE_TOKENS.REFRESH_TOKEN).from(APPLE_TOKENS)
            .where(APPLE_TOKENS.PROVIDER.eq(IdentityProvider.APPLE.name), APPLE_TOKENS.SUBJECT.eq(subject))
            .fetchOne { StoredAppleToken(it.value1()!!, it.value2()!!) }
}
