package io.wid.dearby.application.report

import io.wid.dearby.application.team.TeamService
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.report.ReportDomain
import org.springframework.stereotype.Component

// 팀 초대 신고의 대상 찾기(계약 02 "초대 메시지는 신고할 수 있습니다"): 본문의 invitationId로 TeamService.reportableMessage를 부른다.
// 그 초대 · 합류 요청을 받은 쪽(초대는 받은 사람, 합류 요청은 그 팀의 팀장)만 찾는다. 대상 id는 초대 id, 주인은 보낸 사람,
// 표시 이름은 보낸 사람의 지금 핸들과 팀 이름, 사본은 그 메시지다(report → team 한 방향)
@Component
class TeamInvitationReportTargetResolver(private val teamService: TeamService) : ReportTargetResolver {

    override val reportDomain = ReportDomain.TEAM_INVITATION

    override fun resolve(reportDraft: ReportDraft): ReportTarget {
        val invitationId = reportDraft.invitationId
            ?: throw InvalidInputException("신고할 초대의 id를 넣어 주세요")
        val message = teamService.reportableMessage(checkNotNull(reportDraft.reporterId), invitationId)
        return ReportTarget(
            id = invitationId,
            displayName = "${message.senderHandle} · ${message.teamName}".take(DISPLAY_NAME_MAX_LENGTH),
            ownerId = message.senderId,
            content = message.message,
        )
    }

    private companion object {
        const val DISPLAY_NAME_MAX_LENGTH = 100 // reports.target_display_name
    }
}
