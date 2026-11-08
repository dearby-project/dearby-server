package io.wid.dearby.application.user

import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.user.IdentityProvider

// 외부 계정 연결 충돌(409의 code). 저장소 구현은 유일 키 충돌을 이 예외로 바꾸고, AuthService는 IDENTITY_ALREADY_LINKED로 동시 가입을 가린다
object IdentityConflicts {
    const val IDENTITY_ALREADY_LINKED = "IDENTITY_ALREADY_LINKED"
    const val PROVIDER_ALREADY_LINKED = "PROVIDER_ALREADY_LINKED"
    const val LAST_SIGN_IN_METHOD = "LAST_SIGN_IN_METHOD"

    fun identityAlreadyLinked(provider: IdentityProvider) = ConflictException(
        "이 계정은 이미 다른 Dearby 계정에 연결되어 있습니다",
        "$provider identity already linked",
        IDENTITY_ALREADY_LINKED,
    )

    fun providerAlreadyLinked(provider: IdentityProvider) = ConflictException(
        "같은 서비스의 다른 계정이 이미 연결되어 있습니다. 먼저 연결을 해제해 주세요",
        "User already has a $provider identity",
        PROVIDER_ALREADY_LINKED,
    )
}
