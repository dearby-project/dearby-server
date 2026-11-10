package io.wid.dearby.application.inquiry

import io.wid.dearby.domain.inquiry.Inquiry

// 최신순 문의 목록의 한 쪽과 같은 조건(처리 상태)의 전체 문의 수
data class InquiryPage(val inquiries: List<Inquiry>, val totalCount: Int)
