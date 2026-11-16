package io.wid.dearby.domain.team

import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.activity.ActivityId
import java.time.OffsetDateTime
import java.util.UUID

typealias TeamInvitationId = UUID

// 초대(팀장이 회원을)와 합류 요청(팀이 없는 참가자가 팀에). DB(team_invitations.kind)·JSON에 이름 그대로 쓴다
enum class InvitationKind { INVITE, JOIN_REQUEST }

// DB(team_invitations.status)·JSON에 이름 그대로 쓴다
enum class InvitationStatus { PENDING, ACCEPTED, DECLINED, CANCELLED }

/**
 * 초대 · 합류 요청 하나(계약 "초대에는 메시지를 적어 보낼 수 있습니다(300자까지). 받은 참가자는 수락하거나 거절하면서 답 메시지를 적을 수 있습니다",
 * "한 번 주고받는 것으로 끝납니다"). userId는 팀원이 될 사람, senderId는 보낸 사람(초대는 팀장, 요청은 userId와 같다).
 * 답하는 사람은 초대면 userId, 요청이면 그 팀의 팀장이다(application이 본다)
 */
data class TeamInvitation(
    val id: TeamInvitationId,
    val teamId: TeamId,
    val activityId: ActivityId,
    val kind: InvitationKind,
    val userId: UserId,
    val senderId: UserId?,
    val message: String?,
    val reply: String?,
    val status: InvitationStatus,
    val createdAt: OffsetDateTime,
    val answeredAt: OffsetDateTime?,
) {
    init {
        valid(message == null || message.length <= MESSAGE_MAX_LENGTH, "message")
        valid(reply == null || reply.length <= MESSAGE_MAX_LENGTH, "reply")
    }

    val pending: Boolean get() = status == InvitationStatus.PENDING

    /**
     * 수락하거나(accept) 거절한다. 답 메시지는 한 번이다.
     * @throws ConflictException 이미 답했거나 거둔 것일 때(INVITATION_CLOSED)
     */
    fun answer(accept: Boolean, reply: String?, at: OffsetDateTime): TeamInvitation {
        requirePending()
        return copy(
            status = if (accept) InvitationStatus.ACCEPTED else InvitationStatus.DECLINED,
            reply = reply?.let(::cleaned)?.ifEmpty { null },
            answeredAt = at,
        )
    }

    // 보낸 사람이 거두거나, 팀이 지원해 사라진다(계약 "아직 답하지 않은 초대는 지원하는 순간 사라집니다")
    fun cancelled(at: OffsetDateTime) = copy(status = InvitationStatus.CANCELLED, answeredAt = at)

    fun requirePending() {
        if (!pending) throw ConflictException("이미 답했거나 거둔 초대입니다", "Invitation closed: $id", "INVITATION_CLOSED")
    }

    companion object {
        const val MESSAGE_MAX_LENGTH = 300
        const val MAX_PENDING_PER_SENDER = 10 // 계약 "한 참가자가 답을 기다리는 초대는 10건까지"

        @Suppress("LongParameterList")
        fun create(
            id: TeamInvitationId,
            team: Team,
            kind: InvitationKind,
            userId: UserId,
            senderId: UserId,
            message: String?,
            at: OffsetDateTime,
        ) = TeamInvitation(
            id = id,
            teamId = team.id,
            activityId = team.activityId,
            kind = kind,
            userId = userId,
            senderId = senderId,
            message = message?.let(::cleaned)?.ifEmpty { null },
            reply = null,
            status = InvitationStatus.PENDING,
            createdAt = at,
            answeredAt = null,
        )
    }
}
