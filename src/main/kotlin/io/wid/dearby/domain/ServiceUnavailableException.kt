package io.wid.dearby.domain

// 응답 503(adaptor/web/ApiExceptionHandler). 이 환경에 설정이 없어 쓸 수 없는 기능. code는 ProblemDetail의 code 속성(PROVIDER_DISABLED 등)
class ServiceUnavailableException(val detail: String, logMessage: String = detail, val code: String? = null) :
    RuntimeException(logMessage) {

    companion object {
        // 외부 제공자(로그인 제공자, GitHub 같은 소셜 링크 연결)의 설정이 비어 꺼짐. 앱은 이 code를 받으면 그 버튼을 숨긴다
        const val PROVIDER_DISABLED = "PROVIDER_DISABLED"
    }
}
