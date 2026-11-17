package io.wid.dearby.domain.participation

import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.activity.Activity
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.activity.JoinMode
import io.wid.dearby.domain.activity.ScheduleId
import io.wid.dearby.domain.activity.StatusKind
import io.wid.dearby.domain.activity.StatusOptionId
import io.wid.dearby.domain.activity.TrackId
import io.wid.dearby.domain.activity.TrackMode
import java.time.OffsetDateTime
import java.util.UUID

// 참가 기록(docs/api/participation.md, #104): 사용자와 활동의 관계 하나. 담은 방식, 그 활동에서 고른 구분 항목, 선발 단계마다 스스로 남긴 결과.
// 모두 사용자가 남기는 기록이고 주최 측 확인이 아니다. 화면 상태(선발 중·참여 중·끝남)와 참가자인지는 값으로 두지 않고
// ParticipationState가 계산한다(참여 확정은 남긴 단계 결과에서 나온다).
// trackIds는 묶음마다 하나까지이고 그 활동의 항목이다. records에는 지금 고른 구분의 해석 결과에 없는 일정의 기록도 남아 있다
// (지우지 않고 계산과 응답에서만 뺀다. 항목을 되돌리면 다시 보인다).
// 불변이고 바꾸기는 메서드가 새 기록으로 돌려준다(#35). 활동(Activity)은 application이 잠그고 읽어 넘긴다
data class Participation(
    val userId: UserId,
    val activityId: ActivityId,
    val saveType: SaveType,
    val trackIds: List<TrackId>,
    val records: List<StageRecord>,
    val savedAt: OffsetDateTime, // 처음 담은 시각
    val application: Application? = null, // 앱 참여 활동에 한 신청(#117). null이면 본인 기록이다
    val completion: Completion? = null, // 수료 표시(Completion.kt). 지원함일 때만
    // 팀으로 지원했으면 그 팀(docs/api/team.md "팀으로 지원하기"). 신청에만 붙는다. 신청을 둔 채 그 팀에서 빠지면(호스트가 빼거나 옮김,
    // 활동 안 팀 꾸리기 기간에 스스로 나감) 비운다(leftTeam): 지금도 지원한 팀에 있는 사람만 팀 단위 결정 · 취소를 따른다
    val teamId: UUID? = null,
    // 수집한 활동(바깥 신청)에 "참여했어요"를 누른 때(docs/api/participation.md "지난 활동 추가"). 본인 기록의 참가 확정이다:
    // 선발 단계 기록과 관계없이 참가자다(ParticipationState). 지원함이고 신청이 아닌 기록에만 있다
    val attendedAt: OffsetDateTime? = null,
) {

    // 지원한 팀(teamId)에서 빠졌다: 신청은 그대로 두고 팀 묶음만 푼다. 다른 팀이면 그대로다
    fun leftTeam(teamId: UUID): Participation = if (this.teamId == teamId) copy(teamId = null) else this

    // 담은 방식과 고른 구분을 통째로 바꾼다(지원함 ↔ 찜 ↔ 캘린더에만, 구분 바꾸기). 단계 기록은 그대로 둔다:
    // 지원함이 아닌 동안과 해석 결과에서 빠진 일정의 기록은 숨겨질 뿐이다
    @Throws(InvalidInputException::class)
    fun save(
        activity: Activity,
        saveType: SaveType,
        trackIds: Collection<TrackId>,
        approvedByTrack: Map<TrackId, Int> = emptyMap(),
        tracksLocked: Boolean = false,
    ): Participation {
        val chosen = chosen(activity, trackIds, this.trackIds)
        requireTrackChange(activity, chosen, approvedByTrack, tracksLocked)
        return copy(
            saveType = saveType,
            trackIds = chosen,
            // 수료는 확정된(지원함) 기록에 붙는 표시다: 지원함이 아니게 되면 지운다
            completion = completion.takeIf { saveType == SaveType.APPLIED },
            attendedAt = attendedAt.takeIf { saveType == SaveType.APPLIED },
        )
    }

    /**
     * 앱 참여 신청의 "지원할 때 고름" 구분 항목을 바꿀 때의 규칙(계약 02 "지원할 때 고른 트랙은 모집 마감 전까지 지원자가 바꿀 수 있습니다. 그 뒤에는
     * 호스트만 바꿉니다", "트랙마다 정원"). 신청이 아니거나(본인 기록) 바뀌지 않으면 보지 않는다. tracksLocked는 모집이 끝났는지(application이 정한다).
     * @throws ConflictException 팀으로 낸 신청(TEAM_APPLICATION), 모집이 끝남(TRACK_CHANGE_CLOSED), 확정된 사람의 새 트랙 정원이 참(TRACK_FULL)
     */
    @Throws(ConflictException::class)
    fun requireTrackChange(
        activity: Activity,
        after: Collection<TrackId>,
        approvedByTrack: Map<TrackId, Int>,
        tracksLocked: Boolean,
    ) {
        val current = application ?: return
        if (current.status == ApprovalStatus.REJECTED) return
        val applyTracks = activity.trackGroups.filter {
            it.mode == TrackMode.APPLY
        }.flatMap { g -> g.tracks.map { it.id } }.toSet()
        val added = after.filter { it in applyTracks } - trackIds.toSet()
        if (added.isEmpty() && trackIds.filter { it in applyTracks }.all { it in after }) return
        if (teamId != null) {
            throw ConflictException(
                "팀으로 지원한 신청은 팀장이 팀 지원으로 바꿉니다",
                "Team application changed alone: $activityId $userId",
                "TEAM_APPLICATION",
            )
        }
        if (tracksLocked) {
            throw ConflictException(
                "모집이 끝난 뒤에는 호스트만 트랙을 바꿉니다",
                "Track change after recruitment: $activityId $userId",
                "TRACK_CHANGE_CLOSED",
            )
        }
        if (current.status == ApprovalStatus.APPROVED) requireTrackSeats(activity, added, approvedByTrack)
    }

    /**
     * 선발 단계의 결과를 남기거나 바꾼다(그 일정의 상태 선택지 하나).
     * @throws ConflictException 지원함으로 담은 활동이 아닐 때(NOT_APPLIED), 그 일정이 지금 고른 구분으로 해석한 일정에 없을 때
     *   (STAGE_NOT_IN_MY_SCHEDULES)
     * @throws InvalidInputException 그 일정의 상태 선택지가 아닐 때
     */
    @Throws(ConflictException::class, InvalidInputException::class)
    fun record(
        activity: Activity,
        scheduleId: ScheduleId,
        statusOptionId: StatusOptionId,
        at: OffsetDateTime,
    ): Participation {
        // 앱 참여 활동(#117)의 참여는 개설자의 승인이 정한다. 본인 단계 기록과 섞지 않는다
        if (activity.joining.mode != JoinMode.EXTERNAL) {
            throw ConflictException(
                "앱에서 참여하는 활동에는 단계 결과를 남기지 않습니다",
                "Stage record on app join activity: $activityId",
                "APP_JOIN_ACTIVITY",
            )
        }
        if (saveType != SaveType.APPLIED) {
            throw ConflictException(
                "지원함으로 담은 활동에만 단계 결과를 남길 수 있습니다",
                "Not applied: $activityId",
                "NOT_APPLIED",
            )
        }
        val stage = activity.resolve(trackIds).schedules.firstOrNull { it.id == scheduleId }
            ?: throw ConflictException(
                "지금 고른 구분의 일정이 아닙니다",
                "Schedule $scheduleId is not in the resolved schedules of $activityId",
                "STAGE_NOT_IN_MY_SCHEDULES",
            )
        if (stage.statusOptions.none { it.id == statusOptionId }) {
            throw InvalidInputException("요청 값이 올바르지 않습니다: statusOptionId")
        }
        // 탈락을 남기면 "참여했어요"(본인 확정)를 거둔다: 참여하지 않았다는 기록이 뒤에 왔다
        val failed = stage.statusOptions.first { it.id == statusOptionId }.kind == StatusKind.FAILED
        return copy(
            records = records.filter { it.scheduleId != scheduleId } + StageRecord(scheduleId, statusOptionId, at),
            attendedAt = attendedAt.takeUnless { failed },
        )
    }

    /**
     * 개설자(participant.decide)의 승인 · 거절(#117). 승인은 정원(approved: 지금 승인된 수, 이 기록 빼고)을 넘을 수 없다.
     * 승인 ↔ 거절은 오갈 수 있고 대기로 되돌리지는 않는다.
     * approvedByTrack은 트랙마다 지금 확정된 수(이 기록 빼고)다.
     * @throws ConflictException 정원이 찼을 때(FULL), 그 사람 트랙의 정원이 찼을 때(TRACK_FULL)
     */
    @Throws(ConflictException::class)
    fun decide(
        activity: Activity,
        status: ApprovalStatus,
        by: UserId,
        at: OffsetDateTime,
        approved: Int,
        approvedByTrack: Map<TrackId, Int> = emptyMap(),
    ): Participation {
        val current = checkNotNull(application) { "신청이 아닌 기록" }
        require(status != ApprovalStatus.PENDING) { "대기로는 되돌리지 않는다" }
        if (status == current.status) return this
        // 참여 확인 요청은 호스트가 확인 요청 주소로만 결정한다(Participation.decideConfirmation, 선발과 섞지 않는다)
        if (current.confirmationRequest) {
            throw ConflictException(
                "참여 확인 요청은 참여 확인 요청 목록에서 확인 · 거절합니다",
                "Decide confirmation request as application: $activityId $userId",
                "USE_CONFIRMATION_REQUEST",
            )
        }
        if (status == ApprovalStatus.APPROVED) {
            requireSeat(activity, approved)
            requireTrackSeats(activity, trackIds, approvedByTrack)
        }
        // 거절(내보내기)되면 수료 표시도 지운다(확정된 신청에 붙는 표시다)
        return copy(
            application = current.copy(status = status, decidedBy = by, decidedAt = at),
            completion = completion.takeIf { status == ApprovalStatus.APPROVED },
        )
    }

    /**
     * 호스트(participant.decide)가 이 참가자의 구분 항목을 정한다(계약 "호스트가 배정", "그 뒤에는 호스트만 바꿉니다").
     * 골라 담기가 아닌 구분의 항목을 묶음마다 하나까지 넣고, 넣지 않은 구분은 비운다.
     * 확정된 참가자를 정원이 찬 트랙으로 옮기지 않는다(approvedByTrack: 트랙마다 지금 확정된 수, 이 기록 빼고).
     * @throws InvalidInputException 그 활동의 항목이 아니거나 골라 담기 구분의 항목일 때, 한 묶음에서 둘 이상
     * @throws ConflictException 확정된 참가자를 정원이 찬 트랙으로 옮길 때(TRACK_FULL)
     */
    @Throws(InvalidInputException::class, ConflictException::class)
    fun assign(
        activity: Activity,
        trackIds: Collection<TrackId>,
        approvedByTrack: Map<TrackId, Int> = emptyMap(),
    ): Participation {
        val ids = trackIds.toSet()
        val assigned = activity.trackGroups.map { group ->
            group.tracks.filter { it.id in ids && group.mode != TrackMode.PICK }
        }
        if (assigned.any { it.size > 1 } || assigned.sumOf { it.size } != ids.size) {
            throw InvalidInputException("요청 값이 올바르지 않습니다: trackIds")
        }
        val after = assigned.flatten().map { it.id }
        if (application?.status == ApprovalStatus.APPROVED) {
            requireTrackSeats(activity, after - this.trackIds.toSet(), approvedByTrack)
        }
        return copy(trackIds = after)
    }

    companion object {
        /**
         * 앱 참여 신청(#117, POST /v1/activities/{id}/applications). current는 지금 기록(없으면 null), approved는 지금 승인된 수(이 사람 빼고).
         * 바로 참여(INSTANT)는 정원 안이면 바로 승인, 개설자 승인(APPROVAL)은 대기다. 이미 대기 · 승인이면 고른 구분만 바꾼다.
         * 거절된 뒤 다시 신청하면 개설자 승인은 다시 대기가 되고, 바로 참여는 받지 않는다(거절을 우회하지 않게).
         * 담은 방식은 지원함이 된다(찜이었으면 올린다). 모집 상태는 application이 본다. 트랙별 정원(approvedByTrack: 트랙마다 지금 확정된 수,
         * 이 사람 빼고)은 확정될 때(바로 참여)와 확정된 사람이 트랙을 바꿀 때 본다.
         * @throws ConflictException 앱 참여 활동이 아닐 때(NOT_APP_JOIN), 정원이 찼을 때(FULL), 고른 트랙의 정원이 찼을 때(TRACK_FULL),
         *   바로 참여에서 거절된 뒤(APPLICATION_REJECTED)
         * @throws InvalidInputException 그 활동의 항목이 아닌 trackIds
         */
        @Throws(ConflictException::class, InvalidInputException::class)
        fun apply(
            current: Participation?,
            userId: UserId,
            activity: Activity,
            trackIds: Collection<TrackId>,
            at: OffsetDateTime,
            approved: Int,
            approvedByTrack: Map<TrackId, Int> = emptyMap(),
            teamId: UUID? = null,
            tracksLocked: Boolean = false,
        ): Participation {
            val mode = activity.joining.mode
            if (mode == JoinMode.EXTERNAL) {
                throw ConflictException(
                    "앱에서 참여하는 활동이 아닙니다(신청 링크로 지원해 주세요)",
                    "Not app join: ${activity.id}",
                    "NOT_APP_JOIN",
                )
            }
            val base = (current ?: create(userId, activity, SaveType.APPLIED, trackIds, at))
                .copy(saveType = SaveType.APPLIED, trackIds = chosen(activity, trackIds, current?.trackIds.orEmpty()))
            val previous = current?.application
            // 대기 · 확정인 신청이 트랙을 바꾸면 모집이 끝났는지와 새 트랙의 정원을 본다
            current?.requireTrackChange(activity, base.trackIds, approvedByTrack, tracksLocked)
            if (previous != null && previous.status != ApprovalStatus.REJECTED) return base
            if (previous != null && mode == JoinMode.INSTANT) {
                throw ConflictException(
                    "거절된 신청은 다시 할 수 없습니다",
                    "Rejected instant application: ${activity.id} $userId",
                    "APPLICATION_REJECTED",
                )
            }
            val application = if (mode == JoinMode.INSTANT) {
                requireSeat(activity, approved)
                requireTrackSeats(activity, base.trackIds, approvedByTrack)
                Application(ApprovalStatus.APPROVED, at, null, at)
            } else {
                Application(ApprovalStatus.PENDING, at, null, null)
            }
            return base.copy(application = application, teamId = teamId)
        }

        private fun requireSeat(activity: Activity, approved: Int) {
            val capacity = activity.joining.capacity ?: return
            if (approved >= capacity) {
                throw ConflictException("정원이 찼습니다", "Full: ${activity.id} $approved/$capacity", "FULL")
            }
        }

        /**
         * 트랙별 정원(계약 "지원할 때 고름인 구분은 트랙마다 정원을 둘 수 있습니다"): 확정되는 그 트랙들(trackIds) 가운데 정원이 있는 트랙에
         * 이미 정원만큼 확정됐으면(approvedByTrack, 확정되는 사람 빼고) 받지 않는다. 활동 정원과 같은 방식이다(확정된 수로 센다).
         * @throws ConflictException 정원이 찬 트랙이 있을 때(TRACK_FULL, detail에 그 트랙 id)
         */
        @Throws(ConflictException::class)
        fun requireTrackSeats(activity: Activity, trackIds: Collection<TrackId>, approvedByTrack: Map<TrackId, Int>) {
            val full = activity.trackGroups.filter { it.mode == TrackMode.APPLY }.flatMap { it.tracks }
                .firstOrNull { track ->
                    track.id in trackIds && track.capacity?.let { (approvedByTrack[track.id] ?: 0) >= it } == true
                } ?: return
            throw ConflictException(
                "정원이 찬 트랙입니다: ${full.id}",
                "Track full: ${activity.id} ${full.id}",
                "TRACK_FULL",
                mapOf("trackId" to full.id, "trackName" to full.name),
            )
        }

        /**
         * 지원한 팀에 새로 든 팀원의 신청(계약 "팀원 추가: 모집 마감 전 가능"): 같은 팀 팀원의 신청(template)을 그대로 따른다(상태 · 단계 결과 · 구분).
         * 확정된 팀이면 정원(활동 · 트랙)을 본다. 모집 상태는 application이 본다.
         * @throws ConflictException 정원이 찼을 때(FULL, TRACK_FULL)
         */
        @Throws(ConflictException::class)
        fun joinTeam(
            current: Participation?,
            userId: UserId,
            activity: Activity,
            template: Participation,
            at: OffsetDateTime,
            approved: Int,
            approvedByTrack: Map<TrackId, Int>,
        ): Participation {
            val application = checkNotNull(template.application) { "팀의 신청이 아님" }
            if (application.status == ApprovalStatus.APPROVED) {
                requireSeat(activity, approved)
                requireTrackSeats(activity, template.trackIds, approvedByTrack)
            }
            val base = current ?: Participation(userId, activity.id, SaveType.APPLIED, emptyList(), emptyList(), at)
            return base.copy(
                saveType = SaveType.APPLIED,
                trackIds = template.trackIds,
                application = application.copy(appliedAt = at),
                completion = null,
                teamId = template.teamId,
            )
        }

        // 처음 담는 참가 기록. 시각은 application이 정한다
        @Throws(InvalidInputException::class)
        fun create(
            userId: UserId,
            activity: Activity,
            saveType: SaveType,
            trackIds: Collection<TrackId>,
            at: OffsetDateTime,
        ) = Participation(userId, activity.id, saveType, chosen(activity, trackIds), emptyList(), at)

        // 고른 항목을 묶음 순서로. 이 활동의 항목이 아니거나 한 묶음에서 둘 이상 고르면 받지 않는다(같은 id를 두 번 보낸 것은 하나로 본다).
        // 지원자가 고를 수 있는 것은 지원할 때 고르는 구분(APPLY)의 항목뿐이다: 골라 담기 구분(PICK)에는 아무도 속하지 않고,
        // 호스트가 배정하는 구분(ASSIGN)의 항목은 호스트가 넣는다(assigned: 지금 배정된 항목은 그대로 남긴다)
        private fun chosen(
            activity: Activity,
            trackIds: Collection<TrackId>,
            assigned: Collection<TrackId> = emptyList(),
        ): List<TrackId> {
            val ids = trackIds.toSet()
            val applied = activity.trackGroups.map { group ->
                group.tracks.filter { it.id in ids && (group.mode == TrackMode.APPLY || it.id in assigned) }
            }
            if (applied.any { it.size > 1 } || applied.sumOf { it.size } != ids.size) {
                throw InvalidInputException("요청 값이 올바르지 않습니다: trackIds")
            }
            return merged(activity, applied.flatten().map { it.id }, assigned)
        }

        // 고른 항목에 호스트가 배정한 항목(ASSIGN 구분)을 더해 묶음 순서로
        private fun merged(
            activity: Activity,
            chosen: Collection<TrackId>,
            assigned: Collection<TrackId>,
        ): List<TrackId> = activity.trackGroups.mapNotNull { group ->
            group.tracks.firstOrNull {
                if (group.mode == TrackMode.ASSIGN) it.id in assigned else it.id in chosen
            }?.id
        }
    }
}

// 담은 방식. 하나만이다. DB(activity_participations.save_type)·JSON에 이름 그대로 쓴다
enum class SaveType {
    APPLIED, // 지원함("신청했어요"): 밖에서 지원했다는 사용자의 기록. 내 활동
    BOOKMARKED, // 찜("나중에 볼게요"). 내 활동
    CALENDAR_ONLY, // 캘린더에만 추가: 내 활동에 담지 않고 캘린더 집합에만 넣었다(docs/api/calendar-feed.md)
}

// 앱 참여 신청의 상태(#117). 대기 → 승인 · 거절, 승인 ↔ 거절. 바로 참여는 신청하면 바로 승인이다
enum class ApprovalStatus { PENDING, APPROVED, REJECTED }

// 신청 하나: 상태, 신청한 시각, 결정한 사람(바로 참여의 자동 승인과 결정한 사람의 계정이 지워진 경우는 null)과 시각,
// 선발 단계마다 호스트가 정한 결과(docs/api/participation.md "선발 결과 발표"). 거절된 뒤 다시 신청하면 새 신청이라 결과가 비워진다
data class Application(
    val status: ApprovalStatus,
    val appliedAt: OffsetDateTime,
    val decidedBy: UserId?,
    val decidedAt: OffsetDateTime?,
    val results: List<StageResult> = emptyList(),
    // 호스트가 연 활동에 "참여했어요"로 낸 참여 확인 요청(docs/api/participation.md "지난 활동 추가"). 선발 단계에 서지 않고 정원을 보지 않는다
    val confirmationRequest: Boolean = false,
    // 참여 확인 요청에 "수료했어요"를 함께 골랐는지. 호스트가 확인하면 수료 표시가 된다
    val requestedCompletion: Boolean = false,
) {
    // 호스트의 확인을 기다리는 참여 확인 요청: 선발(표시 · 발표 · 승인 대기 · 지원 중)에 섞지 않는다(docs/api/participation.md "지난 활동 추가")
    val pendingConfirmation: Boolean get() = confirmationRequest && status == ApprovalStatus.PENDING
}

// 선발 단계 하나에 사용자가 남긴 결과: 그 일정의 상태 선택지 하나와 남긴 시각
data class StageRecord(val scheduleId: ScheduleId, val statusOptionId: StatusOptionId, val recordedAt: OffsetDateTime)
