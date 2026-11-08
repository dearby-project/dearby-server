package io.wid.dearby.adaptor.persistence

import io.wid.dearby.adaptor.persistence.jooq.tables.references.APPLE_TOKENS
import io.wid.dearby.application.auth.StoredAppleToken
import io.wid.dearby.application.auth.required.AppleTokenRepository
import io.wid.dearby.domain.user.IdentityProvider
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime
import java.time.ZoneOffset

// 애플 토큰(apple_tokens, auth 소유). 기존 서비스처럼 평문으로 둔다
@Repository
class JooqAppleTokenRepository(private val dsl: DSLContext) : AppleTokenRepository {

    override fun save(subject: String, clientId: String, refreshToken: String) {
        val now = OffsetDateTime.now(ZoneOffset.UTC)
        dsl.insertInto(APPLE_TOKENS)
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

    override fun find(subject: String): StoredAppleToken? =
        dsl.select(APPLE_TOKENS.CLIENT_ID, APPLE_TOKENS.REFRESH_TOKEN).from(APPLE_TOKENS)
            .where(APPLE_TOKENS.PROVIDER.eq(IdentityProvider.APPLE.name), APPLE_TOKENS.SUBJECT.eq(subject))
            .fetchOne { StoredAppleToken(it.value1()!!, it.value2()!!) }
}
