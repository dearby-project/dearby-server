package io.wid.dearby.adaptor.mail

import io.wid.dearby.application.emailverification.required.VerificationMail
import io.wid.dearby.application.emailverification.required.VerificationMailer
import io.wid.dearby.domain.ServiceUnavailableException
import io.wid.dearby.domain.UpstreamFailedException
import jakarta.mail.MessagingException
import jakarta.mail.internet.AddressException
import jakarta.mail.internet.InternetAddress
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.ObjectProvider
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.mail.MailException
import org.springframework.mail.MailSendException
import org.springframework.mail.javamail.JavaMailSender
import org.springframework.mail.javamail.JavaMailSenderImpl
import org.springframework.mail.javamail.MimeMessageHelper
import org.springframework.stereotype.Component

// 인증 메일을 메일 서버(SMTP)로 보낸다(#163). 운영은 구글 계정(Gmail · Google Workspace)의 smtp.gmail.com:587 STARTTLS와 앱 비밀번호다
// (2026-11-11 사용자 결정, AWS SES 대신). 접속은 Spring Boot가 spring.mail.*(MAIL_HOST·MAIL_PORT·MAIL_USERNAME·MAIL_PASSWORD)로 만든
// JavaMailSender를 쓰고, 보내는 사람은 MAIL_FROM이다. host·username·보내는 사람·웹 주소 가운데 하나라도 없으면 꺼진다(503 EMAIL_DISABLED).
// 글 본문과 HTML 본문을 함께 보낸다(multipart/alternative). 실패(구글 하루 발송 한도 포함)는 502이고, 로그에는 예외 이름과
// SMTP 응답 코드만 남긴다(주소·코드·토큰은 남기지 않는다)
@Component
@EnableConfigurationProperties(EmailProperties::class)
@ConditionalOnProperty(prefix = "dearby.email", name = ["log-only"], havingValue = "false", matchIfMissing = true)
class SmtpVerificationMailer(
    javaMailSender: ObjectProvider<JavaMailSender>,
    private val emailProperties: EmailProperties,
) : VerificationMailer {

    private val log = LoggerFactory.getLogger(javaClass)

    // spring.mail.host가 아예 없으면 Spring Boot가 JavaMailSender를 만들지 않는다. 빈 값이면 만들지만 쓸 수 없다
    private val mailSender: JavaMailSender? = javaMailSender.ifAvailable?.takeIf {
        it !is JavaMailSenderImpl || (!it.host.isNullOrBlank() && !it.username.isNullOrBlank())
    }
    private val from: InternetAddress? = parseFrom(emailProperties.from)

    override val enabled: Boolean get() = mailSender != null && from != null && emailProperties.hasWebOrigin()

    override fun send(verificationMail: VerificationMail) {
        val sender = mailSender ?: throw disabled()
        val sendFrom = from ?: throw disabled()
        val link = emailProperties.verifyLink(verificationMail.token) ?: throw disabled()
        val content = VerificationMailContent.of(verificationMail, link)
        try {
            val message = sender.createMimeMessage()
            MimeMessageHelper(message, true, Charsets.UTF_8.name()).apply {
                setFrom(sendFrom)
                setTo(verificationMail.to)
                setSubject(content.subject)
                setText(content.text, content.html)
            }
            sender.send(message)
        } catch (e: MailException) {
            throw failed(e)
        } catch (e: MessagingException) {
            throw failed(e)
        }
    }

    private fun failed(e: Exception): UpstreamFailedException {
        log.warn("Email send failed: {} smtp {}", e.javaClass.simpleName, smtpReturnCode(e))
        return UpstreamFailedException("인증 메일을 보내지 못했습니다. 잠시 뒤 다시 시도해 주세요", "Email send failed", e)
    }

    // 메일 서버가 돌려준 응답 코드(구글 하루 한도는 550 5.4.5·421 4.7.0 등). 원인 사슬과 메시지마다의 실패에서 찾고 없으면 null
    private fun smtpReturnCode(e: Exception): Int? {
        val roots = if (e is MailSendException) listOf<Throwable>(e) + e.messageExceptions else listOf(e)
        return roots.asSequence()
            .flatMap { root -> generateSequence(root) { (it as? MessagingException)?.nextException ?: it.cause } }
            .firstNotNullOfOrNull(::returnCodeOf)
    }

    // SMTP 실패 예외(Angus Mail의 SMTPSendFailedException·SMTPAddressFailedException)의 getReturnCode. 그 구현은 실행할 때만 있는
    // 의존성이라 이름으로 부른다. 없거나 다른 예외면 null
    private fun returnCodeOf(throwable: Throwable): Int? =
        runCatching { throwable.javaClass.getMethod("getReturnCode").invoke(throwable) as? Int }.getOrNull()

    // "Dearby <주소>"처럼 표시 이름이 붙은 꼴도 읽는다. 틀리면 꺼진 것으로 두고 경고를 남긴다(값은 남기지 않는다)
    private fun parseFrom(value: String?): InternetAddress? {
        if (value.isNullOrBlank()) return null
        return try {
            InternetAddress(value.trim(), true)
        } catch (_: AddressException) {
            log.warn("dearby.email.from(MAIL_FROM) is not an email address; email verification is disabled")
            null
        }
    }

    private fun disabled() = ServiceUnavailableException(
        "지금은 인증 메일을 보낼 수 없습니다",
        "Mail settings (MAIL_HOST·MAIL_USERNAME·MAIL_FROM·DEARBY_WEB_ORIGIN) missing",
        ServiceUnavailableException.EMAIL_DISABLED,
    )
}
