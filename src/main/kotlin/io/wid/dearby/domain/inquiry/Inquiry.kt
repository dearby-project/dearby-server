package io.wid.dearby.domain.inquiry

import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.UserId
import java.time.OffsetDateTime

// 지원팀 문의(docs/api/inquiry.md, #70). 2026-11-10 사용자 결정: 비로그인도 보낼 수 있고 답은 운영자가 이메일로 직접 한다.
// 다른 도메인과 따로 두고 사용자 id만 참조한다. 보낸 사람(senderId)은 로그인한 요청일 때만 있고, 보낸 사람·처리한 관리자의
// 사용자 행이 지워지면 그 id는 null이다. 규칙은 이 객체에 둔다(#35): 입력 규칙은 받을 때(received) 보고,
// 처리 표시는 메서드가 새 객체를 돌려준다(시각은 application이 넘긴다)
data class Inquiry(
    val id: InquiryId,
    val senderId: UserId?,
    val email: String, // 답장 받을 이메일
    val content: String,
    val status: InquiryStatus,
    val createdAt: OffsetDateTime,
    val reviewerId: UserId?, // 처리(처리함·닫음)한 관리자. 처리 전이면 null
    val reviewedAt: OffsetDateTime?,
) {
    init {
        // 처리 전이면 처리한 관리자·시각이 없고, 처리했으면 시각이 있다(관리자는 그 사용자 행이 지워지면 null).
        // inquiries의 check와 같다. 이메일·내용의 입력 규칙은 받을 때(received)만 본다: DB에서 읽은 행에는 다시 돌지 않아
        // 나중에 규칙을 좁혀도 옛 문의를 읽을 수 있다
        val reviewMatches = if (status == InquiryStatus.PENDING) {
            reviewerId == null && reviewedAt == null
        } else {
            reviewedAt != null
        }
        check(reviewMatches) { "Inquiry $id: review fields do not match status $status" }
    }

    /**
     * 처리함(RESOLVED)이나 닫음(DISMISSED)으로 표시한 문의. 신고와 같다: 이미 그 상태면 이 문의를 그대로 돌려주고
     * (처리한 관리자·시각 그대로), 다른 상태면 처리한 관리자와 시각을 바꾼 새 문의를 돌려준다. 처리 전(PENDING)으로는 되돌리지 않는다.
     * @throws InvalidInputException 처리 상태로 PENDING을 보냈을 때
     */
    @Throws(InvalidInputException::class)
    fun review(status: InquiryStatus, reviewerId: UserId, at: OffsetDateTime): Inquiry {
        if (status == InquiryStatus.PENDING) {
            throw InvalidInputException("처리 상태는 RESOLVED나 DISMISSED로만 바꿀 수 있습니다")
        }
        if (status == this.status) return this
        return copy(status = status, reviewerId = reviewerId, reviewedAt = at)
    }

    companion object {
        // inquiries.email. 이메일 주소의 가장 긴 길이(RFC 5321의 경로 256자에서 꺾쇠 둘)
        const val EMAIL_MAX_LENGTH = 254
        const val CONTENT_MAX_LENGTH = 2000 // inquiries.content

        // 답장을 보낼 수 있는 모양인지만 본다: 공백·@ 없는 앞부분, @, 점이 든 도메인. 실제로 받는 주소인지는 확인하지 않는다
        private val EMAIL = Regex("""[^\s@]+@[^\s@.]+(\.[^\s@.]+)+""")

        /**
         * 방금 받은 처리 전 문의. 이메일과 내용은 앞뒤 공백을 지우고 입력 규칙을 본다.
         * @throws InvalidInputException 이메일 모양이 아니거나 내용이 비었거나 길이·문자 규칙에 맞지 않을 때
         */
        @Throws(InvalidInputException::class)
        fun received(id: InquiryId, senderId: UserId?, email: String, content: String, at: OffsetDateTime) = Inquiry(
            id = id,
            senderId = senderId,
            email = validEmail(email.trim()),
            content = validContent(content.trim()),
            status = InquiryStatus.PENDING,
            createdAt = at,
            reviewerId = null,
            reviewedAt = null,
        )

        // 길이는 UTF-16 단위(String.length)로 잰다. DB varchar는 유니코드 문자 단위라 이 값을 넘지 않는다.
        // 공백류·보이지 않는 문자(U+3000, U+200B 등)와 제어 문자가 하나라도 있으면 받지 않는다
        private fun validEmail(email: String): String {
            val valid = email.length <= EMAIL_MAX_LENGTH && EMAIL.matches(email) &&
                email.codePoints().noneMatch { isInvisible(it) || Character.isISOControl(it) }
            if (!valid) throw InvalidInputException("이메일 주소가 올바르지 않습니다", "Invalid inquiry email")
            return email
        }

        // 글자 수는 유니코드 문자(code point) 단위로 DB varchar와 같다. 공백류·보이지 않는 문자뿐이면 빈 것으로 본다
        private fun validContent(content: String): String {
            if (content.codePoints().allMatch(::isInvisible)) {
                throw InvalidInputException("문의 내용을 넣어 주세요")
            }
            if (content.codePointCount(0, content.length) > CONTENT_MAX_LENGTH) {
                throw InvalidInputException("문의 내용은 ${CONTENT_MAX_LENGTH}자까지 쓸 수 있습니다")
            }
            // 줄바꿈·탭 밖의 제어 문자는 받지 않는다(NUL은 PostgreSQL이 저장하지 못해 500이 된다)
            if (content.any { it.isISOControl() && it !in "\t\n\r" }) {
                throw InvalidInputException("문의 내용에 쓸 수 없는 문자가 있습니다")
            }
            return content
        }

        // 공백류(Character.isWhitespace·isSpaceChar)와 서식 문자(FORMAT 범주: 폭 없는 공백 U+200B 등)
        private fun isInvisible(codePoint: Int) = Character.isWhitespace(codePoint) ||
            Character.isSpaceChar(codePoint) ||
            Character.getType(codePoint) == Character.FORMAT.toInt()
    }
}
