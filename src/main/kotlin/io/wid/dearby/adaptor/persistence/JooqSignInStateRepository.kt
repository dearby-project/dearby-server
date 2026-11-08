package io.wid.dearby.adaptor.persistence

import io.wid.dearby.adaptor.persistence.jooq.tables.references.SIGN_IN_STATES
import io.wid.dearby.application.auth.AppleIdentity
import io.wid.dearby.application.auth.SignInState
import io.wid.dearby.application.auth.SignInStep
import io.wid.dearby.application.auth.required.SignInStateRepository
import io.wid.dearby.application.auth.required.SignInStateRepository.Companion.TTL
import io.wid.dearby.domain.user.IdentityProvider
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

@Repository
class JooqSignInStateRepository(private val dsl: DSLContext) : SignInStateRepository {

    override fun issue(step: SignInStep, state: SignInState, id: UUID): UUID {
        val now = now()
        // 쓰지 않고 만료된 상태를 함께 정리한다
        dsl.deleteFrom(SIGN_IN_STATES).where(SIGN_IN_STATES.EXPIRES_AT.le(now)).execute()
        dsl.insertInto(SIGN_IN_STATES)
            .set(SIGN_IN_STATES.ID, id)
            .set(SIGN_IN_STATES.PROVIDER, state.provider.name)
            .set(SIGN_IN_STATES.STEP, step.name)
            .set(SIGN_IN_STATES.NONCE, state.nonce)
            .set(SIGN_IN_STATES.VERIFIER_HASH, state.verifierHash)
            .set(SIGN_IN_STATES.SUBJECT, state.identity?.subject)
            .set(SIGN_IN_STATES.EMAIL, state.identity?.email)
            .set(SIGN_IN_STATES.DISPLAY_NAME, state.identity?.displayName)
            .set(SIGN_IN_STATES.CLIENT_ID, state.identity?.clientId)
            .set(SIGN_IN_STATES.REFRESH_TOKEN, state.identity?.refreshToken)
            .set(SIGN_IN_STATES.EXPIRES_AT, now.plus(TTL))
            .execute()
        return id
    }

    // 조건부 delete라 같은 id로 동시에 요청해도 한 번만 성공
    override fun consume(id: UUID, step: SignInStep, provider: IdentityProvider): SignInState? =
        dsl.deleteFrom(SIGN_IN_STATES)
            .where(
                SIGN_IN_STATES.ID.eq(id),
                SIGN_IN_STATES.STEP.eq(step.name),
                SIGN_IN_STATES.PROVIDER.eq(provider.name),
                SIGN_IN_STATES.EXPIRES_AT.gt(now()),
            )
            .returning()
            .fetchOne()
            ?.let {
                SignInState(
                    provider = provider,
                    nonce = it.nonce,
                    verifierHash = it.verifierHash,
                    identity = it.subject?.let { subject ->
                        AppleIdentity(subject, it.email, it.displayName, checkNotNull(it.clientId), it.refreshToken)
                    },
                )
            }

    private fun now() = OffsetDateTime.now(ZoneOffset.UTC)
}
