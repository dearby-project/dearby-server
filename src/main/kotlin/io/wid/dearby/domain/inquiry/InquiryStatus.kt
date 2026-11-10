package io.wid.dearby.domain.inquiry

// 처리 상태. 받으면 PENDING이고 관리자가 RESOLVED나 DISMISSED로 표시한다. 둘 사이는 고칠 수 있고 PENDING으로는
// 되돌리지 않는다(Inquiry.review, 신고와 같다). DB(inquiries.status)·JSON에 이름 그대로 쓴다
enum class InquiryStatus {
    PENDING, // 처리 전
    RESOLVED, // 처리함(이메일로 답했다)
    DISMISSED, // 답하지 않고 닫음(스팸 등)
}
