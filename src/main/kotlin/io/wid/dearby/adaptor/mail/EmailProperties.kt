package io.wid.dearby.adaptor.mail

import org.springframework.boot.context.properties.ConfigurationProperties

// 인증 메일 설정(application.yaml dearby.email, docs/api/email-verification.md "설정"). 메일 서버 접속은 Spring 표준 spring.mail.*(MAIL_HOST 등)이다.
// from·webOrigin이 비었거나 메일 서버의 host·username이 비었으면 인증 요청만 503 EMAIL_DISABLED이고 서버는 그대로 뜬다
@ConfigurationProperties("dearby.email")
data class EmailProperties(
    val from: String? = null, // 보내는 사람(MAIL_FROM). "Dearby <주소>"처럼 표시 이름을 붙여도 된다
    val webOrigin: String? = null, // 메일 링크가 여는 웹 주소(DEARBY_WEB_ORIGIN). 이 뒤에 /verify-email?token=을 붙인다
    // 로컬 개발용: 보내지 않고 링크와 코드를 서버 로그에 남긴다(application-local.yaml만 켠다. 운영 설정에는 이 키가 없다)
    val logOnly: Boolean = false,
) {
    private val origin: String? get() = webOrigin?.trim()?.trimEnd('/')?.ifEmpty { null }

    fun hasWebOrigin(): Boolean = origin != null

    // 메일 링크(웹 /verify-email 페이지). 웹 주소가 없으면 null
    fun verifyLink(token: String): String? = origin?.let { "$it/verify-email?token=$token" }
}
