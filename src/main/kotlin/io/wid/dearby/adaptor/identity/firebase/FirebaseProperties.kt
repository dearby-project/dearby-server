package io.wid.dearby.adaptor.identity.firebase

import org.springframework.boot.context.properties.ConfigurationProperties

// 연락처(이메일·전화) 인증 설정(application.yaml dearby.firebase, docs/api/phone-verification.md "설정"). 비밀 키는 없다.
// projectId(FIREBASE_PROJECT_ID)가 비면 두 인증만 503 EMAIL_·PHONE_VERIFICATION_DISABLED이고 서버는 그대로 뜬다.
// localJwkSetUri는 로컬 확인용으로 공개 키 주소를 바꾸는 값이다(application-local.yaml에만 있다). 쓰는 조건은 FirebaseTokenVerifier가 본다
@ConfigurationProperties("dearby.firebase")
data class FirebaseProperties(val projectId: String? = null, val localJwkSetUri: String? = null)
