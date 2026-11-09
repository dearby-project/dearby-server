package io.wid.dearby.application.user

import io.wid.dearby.domain.user.IdentityProvider
import java.time.OffsetDateTime

// 가입일과 연결된 로그인 수단(GET /v1/accounts/me)
data class AccountSummary(val createdAt: OffsetDateTime, val providers: Set<IdentityProvider>)
