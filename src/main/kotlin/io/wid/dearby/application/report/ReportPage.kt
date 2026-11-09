package io.wid.dearby.application.report

import io.wid.dearby.domain.report.Report

// 최신순 신고 목록의 한 쪽과 같은 조건(처리 상태)의 전체 신고 수
data class ReportPage(val reports: List<Report>, val totalCount: Int)
