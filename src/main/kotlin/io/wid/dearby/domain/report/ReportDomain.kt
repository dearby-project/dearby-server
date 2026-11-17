package io.wid.dearby.domain.report

// 신고 도메인: 무엇을 신고하는지(2026-11-09 사용자 결정: 신고 주소는 /v1/reports/{도메인}). 주소에는 복수형 자원 이름(profiles)을,
// DB(reports.report_domain)에는 이름 그대로(PROFILE)를 쓴다. 도메인을 더하면 여기에 값 하나, application/report에 ReportTargetResolver
// 구현 하나, 테이블의 check에 이름 하나, 신고 본문(ReportDraft)에 그 대상 식별자 칸을 더한다
enum class ReportDomain(val apiName: String) {
    PROFILE("profiles"),
    TEAM_INVITATION("team-invitations"), // 팀 초대 · 합류 요청의 메시지(V76, docs/api/report.md "팀 초대")
    ;

    companion object {
        fun fromApiName(value: String): ReportDomain? = entries.firstOrNull { it.apiName == value }
    }
}
