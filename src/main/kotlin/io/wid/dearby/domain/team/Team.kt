package io.wid.dearby.domain.team

import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.activity.ActivityId
import java.text.Normalizer
import java.time.OffsetDateTime
import java.util.UUID

typealias TeamId = UUID

// 팀을 꾸린 쪽(계약 01 `formedBy`). DB(teams.origin)·JSON에 이름 그대로 쓴다
enum class TeamOrigin {
    PRE_APPLY, // 지원 전에 참가자가 꾸린 팀(연락처를 나눈 사이끼리, 팀으로 지원한다)
    IN_ACTIVITY, // 활동 안에서 참가자가 꾸린 팀
    HOST, // 호스트가 나눈 팀(팀장이 없을 수 있다)
}

// 팀의 상태(계약 01 `status`, 해체한 팀은 지워진다). 저장하지 않고 꾸린 쪽과 지원한 시각으로 정한다
enum class TeamStatus {
    FORMING, // 꾸리는 중(지원 전 팀이 아직 지원하지 않음)
    APPLIED, // 지원함(지원 전 팀이 팀으로 지원함)
    ACTIVE, // 활동 중(활동 안에서 꾸리거나 호스트가 나눈 팀)
}

data class TeamMember(val userId: UserId, val joinedAt: OffsetDateTime)

/**
 * 팀(docs/api/team.md, 계약 01 "### 팀"): 활동 하나에 대해 꾸린다. 이름(30자), 소개(300자), 팀장(없을 수 있다), 팀원(수락한 사람).
 * 한 회원은 한 활동에서 팀 하나에만 든다(저장소의 유일 제약). 불변이고 바꾸기는 메서드가 새 팀을 돌려준다(#35)
 */
data class Team(
    val id: TeamId,
    val activityId: ActivityId,
    val name: String,
    val intro: String?,
    val leaderId: UserId?,
    val origin: TeamOrigin,
    val members: List<TeamMember>,
    val appliedAt: OffsetDateTime?,
    val createdAt: OffsetDateTime,
) {
    init {
        valid(isOneLine(name, NAME_MAX_LENGTH), "name")
        valid(intro == null || (intro.isNotEmpty() && intro.length <= INTRO_MAX_LENGTH), "intro")
        valid(members.map { it.userId }.distinct().size == members.size, "members")
        check(leaderId == null || members.any { it.userId == leaderId }) { "팀장이 팀원이 아니다: $id" }
        check(appliedAt == null || origin == TeamOrigin.PRE_APPLY) { "지원은 지원 전 팀만: $id" }
    }

    val status: TeamStatus
        get() = when {
            origin != TeamOrigin.PRE_APPLY -> TeamStatus.ACTIVE
            appliedAt != null -> TeamStatus.APPLIED
            else -> TeamStatus.FORMING
        }

    val memberIds: List<UserId> get() = members.map { it.userId }

    fun has(userId: UserId) = members.any { it.userId == userId }

    fun isLeader(userId: UserId) = leaderId == userId

    fun renamed(name: String, intro: String?) = copy(
        name = cleaned(name),
        intro = intro?.let(::cleaned)?.ifEmpty {
            null
        },
    )

    fun joined(userId: UserId, at: OffsetDateTime) = if (has(userId)) {
        this
    } else {
        copy(
            members =
            members + TeamMember(userId, at),
        )
    }

    // 팀원을 뺀다. 팀장이 빠지면 팀장이 없다(부르는 쪽이 넘길 사람을 먼저 정한다)
    fun without(userId: UserId) =
        copy(members = members.filter { it.userId != userId }, leaderId = leaderId.takeIf { it != userId })

    fun ledBy(userId: UserId?): Team {
        valid(userId == null || has(userId), "userId")
        return copy(leaderId = userId)
    }

    fun applied(at: OffsetDateTime?) = copy(appliedAt = at)

    companion object {
        const val NAME_MAX_LENGTH = 30 // teams.name
        const val INTRO_MAX_LENGTH = 300 // teams.intro

        fun create(
            id: TeamId,
            activityId: ActivityId,
            name: String,
            intro: String?,
            leaderId: UserId?,
            origin: TeamOrigin,
            memberIds: List<UserId>,
            at: OffsetDateTime,
        ) = Team(
            id = id,
            activityId = activityId,
            name = cleaned(name),
            intro = intro?.let(::cleaned)?.ifEmpty { null },
            leaderId = leaderId,
            origin = origin,
            members = memberIds.distinct().map { TeamMember(it, at) },
            appliedAt = null,
            createdAt = at,
        )
    }
}

internal fun cleaned(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFC).trim()

private fun isOneLine(text: String, maxLength: Int) =
    text.isNotEmpty() && text.length <= maxLength && text.none { it.isISOControl() }

internal fun valid(ok: Boolean, field: String) {
    if (!ok) throw InvalidInputException("요청 값이 올바르지 않습니다: $field")
}
