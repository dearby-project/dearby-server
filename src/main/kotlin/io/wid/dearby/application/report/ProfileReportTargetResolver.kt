package io.wid.dearby.application.report

import io.wid.dearby.application.profile.ProfileService
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.report.ReportDomain
import org.springframework.stereotype.Component

// 프로필 신고의 대상 찾기: 본문의 handle로 ProfileService.findByHandle을 부른다(대소문자 무시, 30일 안에 놓인 옛 핸들이면 지금 주인).
// 대상 id와 주인은 그 사용자 id이고 표시 이름은 찾은 프로필의 지금 핸들이다(옛 핸들로 신고해도 그때의 지금 핸들)
@Component
class ProfileReportTargetResolver(private val profileService: ProfileService) : ReportTargetResolver {

    override val reportDomain = ReportDomain.PROFILE

    override fun resolve(reportDraft: ReportDraft): ReportTarget {
        val handle = reportDraft.handle
        if (handle.isNullOrBlank()) throw InvalidInputException("신고할 프로필의 핸들을 넣어 주세요")
        val profile = profileService.findByHandle(handle)
        return ReportTarget(id = profile.userId, displayName = profile.handle, ownerId = profile.userId)
    }
}
