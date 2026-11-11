package io.wid.dearby.domain

// 응답 503(adaptor/web/ApiExceptionHandler). 이 환경에 설정이 없어 쓸 수 없는 기능. code는 ProblemDetail의 code 속성(PROVIDER_DISABLED 등)
class ServiceUnavailableException(val detail: String, logMessage: String = detail, val code: String? = null) :
    RuntimeException(logMessage) {

    companion object {
        // 외부 제공자(로그인 제공자, GitHub 같은 소셜 링크 연결)의 설정이 비어 꺼짐. 앱은 이 code를 받으면 그 버튼을 숨긴다
        const val PROVIDER_DISABLED = "PROVIDER_DISABLED"

        // 파일 저장소(STORAGE_*) 설정이 비어 업로드가 꺼짐(docs/api/uploads.md). 제공자가 아니라 이 서버의 저장소라 PROVIDER_DISABLED와 따로 둔다
        const val STORAGE_DISABLED = "STORAGE_DISABLED"

        // 메일 발송(MAIL_*) 설정이 비어 이메일 인증 메일을 보낼 수 없음(docs/api/email-verification.md)
        const val EMAIL_DISABLED = "EMAIL_DISABLED"

        // Firebase 프로젝트(FIREBASE_PROJECT_ID) 설정이 비어 휴대폰 인증을 확인할 수 없음(docs/api/phone-verification.md)
        const val PHONE_VERIFICATION_DISABLED = "PHONE_VERIFICATION_DISABLED"
    }
}
