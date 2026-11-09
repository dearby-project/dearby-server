package io.wid.dearby.adaptor.identity.apple

import io.wid.dearby.adaptor.persistence.jooq.tables.references.APPLE_TOKENS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.USER_IDENTITIES
import io.wid.dearby.application.auth.required.ProviderToken
import io.wid.dearby.domain.user.IdentityProvider
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

// 보관한 애플 토큰: 그 토큰의 연결 행(identityId), 폐기할 refresh token과 그 토큰을 받은 앱(번들 ID 또는 Services ID)
data class StoredAppleToken(val identityId: UUID, val clientId: String, val refreshToken: String) : ProviderToken

// 애플 토큰(apple_tokens): 연결 해제·탈퇴·떼어 낼 때 폐기할 애플 refresh token. 기존 서비스처럼 평문으로 둔다.
// 연결 행(user_identities.id)을 가리키고, 저장·찾기는 그 애플 계정의 살아 있는 연결로 한다. 연결이 살아 있는 상태를 벗어나면
// 폐기를 시도한 뒤 행을 지운다(AppleLoginProvider.revoke). 연결 행을 실제로 지우면(2년 뒤) FK cascade로도 지워진다(#22)
@Repository
class AppleTokenRepository(private val dslContext: DSLContext) {

    // 로그인·연결 뒤 저장하거나 새 토큰으로 바꾼다(upsert). 그 애플 계정의 살아 있는 연결에 붙는다(끊은 연결이 함께 있어도)
    fun save(subject: String, clientId: String, refreshToken: String) {
        val now = OffsetDateTime.now(ZoneOffset.UTC)
        dslContext.insertInto(
            APPLE_TOKENS,
            APPLE_TOKENS.IDENTITY_ID,
            APPLE_TOKENS.CLIENT_ID,
            APPLE_TOKENS.REFRESH_TOKEN,
            APPLE_TOKENS.UPDATED_AT,
        )
            .select(
                DSL.select(USER_IDENTITIES.ID, DSL.`val`(clientId), DSL.`val`(refreshToken), DSL.`val`(now))
                    .from(USER_IDENTITIES)
                    .where(liveIdentity(subject)),
            )
            .onConflict(APPLE_TOKENS.IDENTITY_ID)
            .doUpdate()
            .set(APPLE_TOKENS.CLIENT_ID, clientId)
            .set(APPLE_TOKENS.REFRESH_TOKEN, refreshToken)
            .set(APPLE_TOKENS.UPDATED_AT, now)
            .execute()
    }

    fun find(subject: String): StoredAppleToken? =
        dslContext.select(APPLE_TOKENS.IDENTITY_ID, APPLE_TOKENS.CLIENT_ID, APPLE_TOKENS.REFRESH_TOKEN)
            .from(APPLE_TOKENS)
            .join(USER_IDENTITIES).on(USER_IDENTITIES.ID.eq(APPLE_TOKENS.IDENTITY_ID))
            .where(liveIdentity(subject))
            .fetchOne { StoredAppleToken(it.value1()!!, it.value2()!!, it.value3()!!) }

    fun delete(identityId: UUID) {
        dslContext.deleteFrom(APPLE_TOKENS).where(APPLE_TOKENS.IDENTITY_ID.eq(identityId)).execute()
    }

    private fun liveIdentity(subject: String) = USER_IDENTITIES.PROVIDER.eq(IdentityProvider.APPLE.name)
        .and(USER_IDENTITIES.SUBJECT.eq(subject))
        .and(USER_IDENTITIES.DELETED_AT.isNull)
}
