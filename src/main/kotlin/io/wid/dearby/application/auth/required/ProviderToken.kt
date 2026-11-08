package io.wid.dearby.application.auth.required

// 제공자가 보관하는 토큰(연결 해제·계정 삭제 때 폐기한다). 모양은 제공자마다 달라 그 제공자의 adaptor가 정한다(LoginProvider.storedToken)
interface ProviderToken
