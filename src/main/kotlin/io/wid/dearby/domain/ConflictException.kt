package io.wid.dearby.domain

// 응답 409(adaptor/web/ApiExceptionHandler). code는 클라이언트가 구분해야 하는 경우(LAST_SIGN_IN_METHOD 등)에 ProblemDetail의 code 속성으로 실린다.
// properties는 본문에 더 실을 칸이다(TRACK_FULL의 trackId · trackName처럼 화면이 detail 글을 잘라 쓰지 않게)
class ConflictException(
    val detail: String,
    logMessage: String = detail,
    val code: String? = null,
    val properties: Map<String, Any?> = emptyMap(),
) : RuntimeException(logMessage)
