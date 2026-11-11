package io.wid.dearby.application.inquiry

import io.wid.dearby.application.inquiry.required.InquiryRepository
import io.wid.dearby.domain.AuthenticationFailedException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.Retention
import io.wid.dearby.domain.TooManyRequestsException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.inquiry.Inquiry
import io.wid.dearby.domain.inquiry.InquiryId
import io.wid.dearby.domain.inquiry.InquiryStatus
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Duration
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

// 지원팀 문의(docs/api/inquiry.md, #70): 문의 받기(비로그인도 된다), 관리자의 목록과 처리 표시. 답은 운영자가 이메일로 직접 하고
// 서버는 저장만 한다(알림·앱 안 답변 없음). 다른 도메인을 부르지 않고 사용자 id만 참조한다
@Service
class InquiryService(private val inquiryRepository: InquiryRepository) {

    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * 문의를 받는다. senderId는 로그인한 요청이면 그 사용자, 비로그인이면 null이다. 내용 규칙은 Inquiry가 본다.
     * 횟수 제한(최근 한 시간, 저장된 문의를 센다): 로그인 사용자는 한 사람에 5건, 비로그인은 모두 합쳐 30건.
     * 답장 이메일로는 세지 않는다: 확인되지 않은 주소라 남의 주소로 보내 그 주인을 막을 수 있다.
     * 운영에서는 서버가 실제 클라이언트 주소를 알 수 없어(docs/api/inquiry.md "횟수 제한") 주소 단위 대신 비로그인 전체를 센다.
     * 받기를 잠가 세므로 동시에 보내도 넘지 않는다.
     * @throws InvalidInputException 이메일·내용이 규칙에 맞지 않을 때
     * @throws TooManyRequestsException 횟수 제한에 걸렸을 때(INQUIRY_RATE_LIMITED)
     * @throws AuthenticationFailedException 보낸 사람의 계정이 지워졌을 때
     */
    @Throws(
        InvalidInputException::class,
        TooManyRequestsException::class,
        AuthenticationFailedException::class,
    )
    @Transactional
    fun receive(senderId: UserId?, email: String, content: String): Inquiry {
        val at = now()
        val inquiry = Inquiry.received(UUID.randomUUID(), senderId, email, content, at)
        val since = at - RATE_WINDOW
        inquiryRepository.lockReceiving()
        val senderLimit = if (senderId == null) ANONYMOUS_LIMIT else USER_LIMIT
        if (inquiryRepository.countBySenderSince(senderId, since) >= senderLimit) {
            throw rateLimited("sender ${senderId ?: "anonymous"}")
        }
        return inquiryRepository.create(inquiry)
    }

    /**
     * 처리 상태로 거른(null이면 모두) 최신순 목록의 한 쪽(page는 0부터)과 같은 조건의 전체 문의 수.
     * @throws InvalidInputException page가 음수이거나 size가 1~100 밖일 때
     */
    @Throws(InvalidInputException::class)
    @Transactional(readOnly = true)
    fun list(status: InquiryStatus?, page: Int, size: Int): InquiryPage {
        if (page < 0) throw InvalidInputException("요청 값이 올바르지 않습니다: page")
        if (size !in 1..MAX_PAGE_SIZE) throw InvalidInputException("요청 값이 올바르지 않습니다: size")
        val inquiries = inquiryRepository.findPage(status, page.toLong() * size, size)
        return InquiryPage(inquiries, inquiryRepository.count(status))
    }

    /**
     * 문의를 처리함(RESOLVED)이나 닫음(DISMISSED)으로 표시한다. 규칙은 Inquiry.review가 정한다(신고와 같다: 처리한 문의도
     * 다른 상태로 고칠 수 있고 이미 그 상태면 바꾸지 않는다). 행을 잠가 불러오므로 두 관리자가 동시에 고치면 차례로 보낸 것과 같다.
     * @throws NotFoundException 없는 문의일 때
     * @throws InvalidInputException 처리 상태로 PENDING을 보냈을 때
     * @throws AuthenticationFailedException 다른 상태로 바꾸는데 관리자 계정이 지워졌을 때
     */
    @Throws(
        NotFoundException::class,
        InvalidInputException::class,
        AuthenticationFailedException::class,
    )
    @Transactional
    fun review(inquiryId: InquiryId, reviewerId: UserId, status: InquiryStatus): Inquiry {
        val inquiry = inquiryRepository.findForUpdate(inquiryId)
            ?: throw NotFoundException("문의를 찾을 수 없습니다", "Inquiry not found: $inquiryId")
        val reviewed = inquiry.review(status, reviewerId, now())
        // 이미 그 상태라 바뀐 것이 없으면 쓰지 않는다
        return if (reviewed == inquiry) inquiry else inquiryRepository.updateReview(reviewed)
    }

    // 하루 한 번 파기(#75): 처리 표시한 지 1년 지난 문의와 접수한 지 3년 지난 처리 전 문의(#167).
    // 처리한 문의를 다른 상태로 고치면 처리 시각이 바뀌어 그날부터 다시 센다
    @Transactional
    fun destroyExpired(at: OffsetDateTime) {
        val deleted = inquiryRepository.deleteReviewedBefore(at - Retention.INQUIRY)
        val deletedPending = inquiryRepository.deletePendingCreatedBefore(at - Retention.PENDING_INQUIRY)
        log.info("Retention inquiries: deleted {} reviewed, {} pending inquiries", deleted, deletedPending)
    }

    private fun rateLimited(by: String) = TooManyRequestsException(
        "지금은 문의를 보낼 수 없습니다. 잠시 뒤 다시 보내 주세요",
        "Inquiry rate limited by $by",
        "INQUIRY_RATE_LIMITED",
    )

    private fun now() = OffsetDateTime.now(ZoneOffset.UTC)

    private companion object {
        val RATE_WINDOW: Duration = Duration.ofHours(1)
        const val USER_LIMIT = 5 // 로그인 사용자 한 사람
        const val ANONYMOUS_LIMIT = 30 // 비로그인 모두 합쳐
        const val MAX_PAGE_SIZE = 100
    }
}
