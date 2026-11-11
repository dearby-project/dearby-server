package io.wid.dearby.adaptor.mail

import io.wid.dearby.application.emailverification.required.VerificationMail
import io.wid.dearby.domain.LocalizedText
import io.wid.dearby.domain.emailverification.EmailVerification
import org.springframework.web.util.HtmlUtils

// 인증 메일의 제목·글 본문·HTML 본문(#163). 언어는 요청의 Accept-Language로 고른 것(LocalizedText.pick: 고른 언어, 없으면 영어).
// 요청한 프로필 핸들을 적어 남이 내 주소를 자기 프로필에 넣으려는 것이면 알아보고 무시하게 한다.
// 링크는 웹 페이지를 열 뿐이고 페이지의 버튼을 눌러야 인증된다(메일 보안 검사기가 링크를 미리 열어도 인증되지 않는다)
data class VerificationMailContent(val subject: String, val text: String, val html: String) {
    companion object {
        fun of(verificationMail: VerificationMail, link: String): VerificationMailContent {
            val language = verificationMail.language
            val minutes = EmailVerification.TTL.toMinutes()
            val handle = "@${verificationMail.handle}"
            val intro = LocalizedText(
                "Dearby 프로필 $handle 에 이 주소를 이메일 연락처로 넣으려는 요청이 있었습니다.",
                "Someone asked to add this address as the email contact of the Dearby profile $handle.",
            ).pick(language)
            val codeLabel = LocalizedText("인증 코드", "Verification code").pick(language)
            val codeHint = LocalizedText("앱이나 웹의 입력 칸에 넣어 주세요.", "Enter it in the app or on the web.")
                .pick(language)
            val linkHint = LocalizedText(
                "또는 아래 링크를 열고 \"인증하기\"를 눌러 주세요.",
                "Or open the link below and press \"Verify\".",
            ).pick(language)
            val expiry = LocalizedText(
                "코드와 링크는 ${minutes}분 동안 한 번만 쓸 수 있습니다.",
                "The code and the link work once, for $minutes minutes.",
            ).pick(language)
            val ignore = LocalizedText(
                "직접 요청하지 않았다면 이 메일을 무시해 주세요. 아무것도 바뀌지 않습니다.",
                "If you did not ask for this, ignore this email. Nothing will change.",
            ).pick(language)
            val code = verificationMail.code
            val text = listOf(intro, "$codeLabel: $code", codeHint, "$linkHint\n$link", expiry, ignore)
                .joinToString("\n\n")
            val codeStyle = "font-size: 28px; letter-spacing: 4px;"
            val codeBlock = "${esc(
                codeLabel,
            )}<br><strong style=\"$codeStyle\">${esc(code)}</strong><br>${esc(codeHint)}"
            val html = """
                <!doctype html>
                <html><body style="font-family: -apple-system, sans-serif; line-height: 1.6; color: #111;">
                <p>${esc(intro)}</p>
                <p>$codeBlock</p>
                <p>${esc(linkHint)}<br><a href="${esc(link)}">${esc(link)}</a></p>
                <p>${esc(expiry)}</p>
                <p style="color: #666;">${esc(ignore)}</p>
                </body></html>
            """.trimIndent()
            return VerificationMailContent(
                LocalizedText("Dearby 이메일 인증", "Dearby email verification").pick(language),
                text,
                html,
            )
        }

        private fun esc(value: String): String = HtmlUtils.htmlEscape(value)
    }
}
