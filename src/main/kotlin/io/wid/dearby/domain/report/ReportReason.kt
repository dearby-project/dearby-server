package io.wid.dearby.domain.report

// 신고 사유. DB(reports.reason)·JSON에 이름 그대로 쓴다. 늘릴 때는 테이블의 check도 함께 바꾼다
enum class ReportReason {
    IMPERSONATION, // 사칭
    SPAM, // 스팸
    INAPPROPRIATE, // 부적절한 내용
    OTHER, // 기타
}
