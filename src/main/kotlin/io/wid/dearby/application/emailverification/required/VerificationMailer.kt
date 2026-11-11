package io.wid.dearby.application.emailverification.required

import io.wid.dearby.domain.Language
import io.wid.dearby.domain.ServiceUnavailableException
import io.wid.dearby.domain.UpstreamFailedException
import java.time.OffsetDateTime

// 인증 메일 보내기(#163). 구현은 adaptor/mail: 메일 서버(SMTP)로 보내는 것과 로컬 개발용으로 로그에만 남기는 것 가운데 설정이 하나를 고른다.
// 메일의 웹 링크 주소와 문구(한국어·영어, 글과 HTML)는 구현이 만든다
interface VerificationMailer {

    // 보낼 수 있는지(설정이 다 있는지). 아니면 인증 요청은 횟수를 세기 전에 503 EMAIL_DISABLED다
    val enabled: Boolean

    /**
     * @throws ServiceUnavailableException 설정이 없을 때(EMAIL_DISABLED)
     * @throws UpstreamFailedException 메일 서버가 받지 않았거나 연결하지 못했을 때(하루 발송 한도 포함)
     */
    @Throws(ServiceUnavailableException::class, UpstreamFailedException::class)
    fun send(verificationMail: VerificationMail)
}

// 인증 메일 한 통: 받는 주소, 요청한 프로필의 핸들(남이 내 주소를 넣으려는 것인지 알아보게), 코드, 링크 토큰, 끝나는 시각, 글의 언어(null이면 고르지 않음)
data class VerificationMail(
    val to: String,
    val handle: String,
    val code: String,
    val token: String,
    val expiresAt: OffsetDateTime,
    val language: Language?,
)
