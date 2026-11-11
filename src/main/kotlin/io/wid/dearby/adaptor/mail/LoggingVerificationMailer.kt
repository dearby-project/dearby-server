package io.wid.dearby.adaptor.mail

import io.wid.dearby.application.emailverification.required.VerificationMail
import io.wid.dearby.application.emailverification.required.VerificationMailer
import io.wid.dearby.domain.ServiceUnavailableException
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Profile
import org.springframework.stereotype.Component

// 로컬 개발용 인증 메일 발송기(#163): 메일을 보내지 않고 받는 주소·링크·코드를 서버 로그에 남긴다.
// local 프로필이고 dearby.email.log-only가 true일 때만 쓴다(둘 중 하나만 맞으면 발송기가 없어 서버가 뜨지 않는다). 그 값은 application-local.yaml에만 있고(EMAIL_LOG_ONLY로 끌 수 있다) 운영 설정에는 없다.
// 코드·토큰이 로그에 남으므로 운영에서 켜지 않는다. 켜져 있으면 기동할 때 경고를 남긴다
@Component
@EnableConfigurationProperties(EmailProperties::class)
@ConditionalOnProperty(prefix = "dearby.email", name = ["log-only"], havingValue = "true")
@Profile("local")
class LoggingVerificationMailer(private val emailProperties: EmailProperties) : VerificationMailer {

    private val log = LoggerFactory.getLogger(javaClass)

    init {
        log.warn("Email verification mails are not sent: links and codes go to this log (dearby.email.log-only)")
    }

    override val enabled: Boolean get() = emailProperties.hasWebOrigin()

    override fun send(verificationMail: VerificationMail) {
        val link = emailProperties.verifyLink(verificationMail.token) ?: throw ServiceUnavailableException(
            "지금은 인증 메일을 보낼 수 없습니다",
            "dearby.email.web-origin(DEARBY_WEB_ORIGIN) missing",
            ServiceUnavailableException.EMAIL_DISABLED,
        )
        log.info(
            "Email verification (log only) to {} for @{}: code {} link {} expires {}",
            verificationMail.to,
            verificationMail.handle,
            verificationMail.code,
            link,
            verificationMail.expiresAt,
        )
    }
}
