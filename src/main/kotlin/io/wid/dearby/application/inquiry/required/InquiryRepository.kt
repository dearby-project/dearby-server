package io.wid.dearby.application.inquiry.required

import io.wid.dearby.domain.AuthenticationFailedException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.inquiry.Inquiry
import io.wid.dearby.domain.inquiry.InquiryId
import io.wid.dearby.domain.inquiry.InquiryStatus
import java.time.OffsetDateTime

// 문의 저장소(inquiries). 구현은 adaptor/persistence
interface InquiryRepository {

    // 문의 받기를 이 트랜잭션이 끝날 때까지 한 번에 하나만 하게 잠근다. 횟수를 세고 저장하는 사이에 다른 요청이 끼어들지 못한다
    fun lockReceiving()

    // since 뒤에 받은 문의 수: 그 사용자가 보낸 것(senderId가 null이면 비로그인으로 보낸 것 모두)
    fun countBySenderSince(senderId: UserId?, since: OffsetDateTime): Int

    /**
     * 문의를 저장하고 저장한 행을 돌려준다(시각은 DB에 저장된 값이라 목록과 같다).
     * @throws AuthenticationFailedException 보낸 사람의 계정이 없을 때(토큰은 맞지만 계정이 지워졌다)
     */
    @Throws(AuthenticationFailedException::class)
    fun create(inquiry: Inquiry): Inquiry

    // 문의를 행을 잠가(select for update) 불러온다. 같은 트랜잭션에서 고쳐 쓰면 동시에 고쳐도 차례로 쓴다. 없으면 null
    fun findForUpdate(id: InquiryId): Inquiry?

    // 처리 상태로 거른(null이면 모두) 최신순 목록의 offset번째부터 limit개
    fun findPage(status: InquiryStatus?, offset: Long, limit: Int): List<Inquiry>

    // 처리 상태로 거른(null이면 모두) 문의 수
    fun count(status: InquiryStatus?): Int

    /**
     * 문의의 처리 상태·처리한 관리자·시각을 저장하고 저장한 행을 돌려준다.
     * @throws AuthenticationFailedException 처리한 관리자의 계정이 없을 때(토큰은 맞지만 계정이 지워졌다)
     */
    @Throws(AuthenticationFailedException::class)
    fun updateReview(inquiry: Inquiry): Inquiry

    // before 전에 처리 표시한 문의를 지우고 그 수를 돌려준다(#75). 처리 전(PENDING) 문의는 처리 시각이 없어 지우지 않는다
    fun deleteReviewedBefore(before: OffsetDateTime): Int

    // before 전에 접수한 처리 전(PENDING) 문의를 지우고 그 수를 돌려준다(#167)
    fun deletePendingCreatedBefore(before: OffsetDateTime): Int
}
