package io.wid.dearby.domain.report

// 처리 상태. 접수하면 PENDING이고 관리자가 RESOLVED나 DISMISSED로 표시한다(되돌리지 않는다). DB(reports.status)·JSON에 이름 그대로 쓴다
enum class ReportStatus {
    PENDING, // 처리 전
    RESOLVED, // 처리함
    DISMISSED, // 기각
}
