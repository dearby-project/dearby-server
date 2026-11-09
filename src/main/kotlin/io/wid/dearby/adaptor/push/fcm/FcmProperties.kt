package io.wid.dearby.adaptor.push.fcm

import org.springframework.boot.context.properties.ConfigurationProperties

// 알림 보내기 설정(application.yaml dearby.fcm). 서비스 계정 키가 없거나 읽지 못하면 알림 경로는 503(이 설정이 없어도 기동한다)
@ConfigurationProperties("dearby.fcm")
data class FcmProperties(
    // Firebase 프로젝트의 서비스 계정 키(JSON) 파일 경로. 보낼 Firebase 프로젝트도 이 키의 project_id로 정한다. 저장소에 넣지 않는다
    val serviceAccountPath: String? = null,
    // 웹 주소(예: https://dearby.wid.io.kr). 브라우저 시스템 알림을 누르면 이 주소를 연다(webpush.fcm_options.link).
    // FCM은 https 주소만 받아서 비었거나 https가 아니면(로컬 http://localhost) 링크 없이 보낸다
    val webOrigin: String? = null,
    val apiBaseUrl: String = "https://fcm.googleapis.com", // 보내기(/v1/projects/{projectId}/messages:send)
)
