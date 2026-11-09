package io.wid.dearby.adaptor.persistence

import io.wid.dearby.adaptor.persistence.jooq.tables.records.PushTokensRecord
import io.wid.dearby.adaptor.persistence.jooq.tables.references.PUSH_TOKENS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.USERS
import io.wid.dearby.application.notification.required.PushTokenRepository
import io.wid.dearby.domain.AuthenticationFailedException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.notification.DevicePlatform
import io.wid.dearby.domain.notification.PushToken
import io.wid.dearby.domain.notification.PushTokenId
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.postgresql.util.PSQLException
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Repository

// 알림 받을 기기 토큰(push_tokens). 토큰이 유일 키라 덮어쓰기는 insert … on conflict 문장 하나다
@Repository
class JooqPushTokenRepository(private val dslContext: DSLContext) : PushTokenRepository {

    // 사용자 FK 위반은 계정이 지워진 것이다(토큰은 1분 동안 남는다)
    override fun save(pushToken: PushToken): PushToken = try {
        pushToken(
            dslContext.insertInto(PUSH_TOKENS)
                .set(PUSH_TOKENS.ID, pushToken.id)
                .set(PUSH_TOKENS.TOKEN, pushToken.token)
                .set(PUSH_TOKENS.USER_ID, pushToken.userId)
                .set(PUSH_TOKENS.PLATFORM, pushToken.platform.name)
                .set(PUSH_TOKENS.REGISTERED_AT, pushToken.registeredAt)
                .onConflict(PUSH_TOKENS.TOKEN)
                .doUpdate()
                .set(PUSH_TOKENS.USER_ID, pushToken.userId)
                .set(PUSH_TOKENS.PLATFORM, pushToken.platform.name)
                .set(PUSH_TOKENS.REGISTERED_AT, pushToken.registeredAt)
                .returning()
                .fetchSingle(),
        )
    } catch (e: DataIntegrityViolationException) {
        if (constraintOf(e) != USER_FOREIGN_KEY) throw e
        throw AuthenticationFailedException("계정을 찾을 수 없습니다", "User not found: ${pushToken.userId}", e)
    }

    override fun findAllByUser(userId: UserId): List<PushToken> = dslContext.selectFrom(PUSH_TOKENS)
        .where(PUSH_TOKENS.USER_ID.eq(userId), PUSH_TOKENS.USER_ID.notIn(withdrawnUsers()))
        .fetch(::pushToken)

    override fun delete(userId: UserId, pushTokenId: PushTokenId): Boolean = dslContext.deleteFrom(PUSH_TOKENS)
        .where(PUSH_TOKENS.ID.eq(pushTokenId), PUSH_TOKENS.USER_ID.eq(userId))
        .execute() == 1

    override fun deleteOfWithdrawnUsers(): Int =
        dslContext.deleteFrom(PUSH_TOKENS).where(PUSH_TOKENS.USER_ID.`in`(withdrawnUsers())).execute()

    // 탈퇴한 계정(users를 읽기만 한다)
    private fun withdrawnUsers() = DSL.select(USERS.ID).from(USERS).where(USERS.DELETED_AT.isNotNull)

    private fun pushToken(record: PushTokensRecord) = PushToken(
        id = record.id!!,
        token = record.token!!,
        userId = record.userId!!,
        platform = DevicePlatform.valueOf(record.platform!!),
        registeredAt = record.registeredAt!!,
    )

    // 제약 이름으로 어떤 위반인지 가린다(JooqProjectRepository와 같은 방식)
    private fun constraintOf(e: DataIntegrityViolationException): String? = generateSequence<Throwable>(e) { it.cause }
        .filterIsInstance<PSQLException>()
        .firstOrNull()
        ?.serverErrorMessage
        ?.constraint

    private companion object {
        const val USER_FOREIGN_KEY = "push_tokens_user_id_fkey" // PostgreSQL 기본 이름
    }
}
