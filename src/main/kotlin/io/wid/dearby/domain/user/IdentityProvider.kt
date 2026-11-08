package io.wid.dearby.domain.user

// 간편 로그인 제공자. DB(user_identities.provider)에는 이름 그대로, API 경로·응답에는 소문자(google)로 쓴다
enum class IdentityProvider {
    GOOGLE;

    val apiName: String get() = name.lowercase()

    companion object {
        fun fromApiName(value: String): IdentityProvider? = entries.firstOrNull { it.apiName == value }
    }
}
