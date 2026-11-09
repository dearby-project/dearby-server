package io.wid.dearby.adaptor.web

import io.wid.dearby.domain.report.ReportDomain
import org.springframework.core.convert.converter.Converter
import org.springframework.stereotype.Component

// 경로 변수의 신고 도메인 이름(profiles)을 ReportDomain으로 바꾼다. 모르는 이름이면 400(ApiExceptionHandler)
@Component
class ReportDomainConverter : Converter<String, ReportDomain> {

    override fun convert(source: String): ReportDomain =
        ReportDomain.fromApiName(source) ?: throw IllegalArgumentException("Unknown report domain")
}
