package io.wid.dearby.domain.calendar

import io.wid.dearby.domain.activity.Activity
import io.wid.dearby.domain.activity.Moment
import io.wid.dearby.domain.activity.Schedule
import io.wid.dearby.domain.activity.SchedulePhase
import io.wid.dearby.domain.activity.StageRole
import io.wid.dearby.domain.activity.StatusKind
import io.wid.dearby.domain.participation.Participation
import io.wid.dearby.domain.participation.ParticipationState
import io.wid.dearby.domain.participation.SaveType
import io.wid.dearby.domain.participation.SelectionStatus
import java.time.LocalDateTime
import java.time.LocalTime

// 참가 기록 하나가 구독 주소에 넣는 캘린더 항목(docs/api/calendar-feed.md "무엇이 들어가나", 계약 "캘린더로 내보내기"의 상태별 표).
// 계약의 이름을 지금 서버의 자료로 옮긴 것이다:
// - 확정(참가자, ParticipationState.participant): 활동 일정(ACTIVITY)을 바쁨으로. 일정이 하나도 없는 이벤트는 활동 기간 하나를 낸다
// - 승인 대기(지원함이고 선발 단계가 남음): 지금 단계만. 서버의 선발 일정에는 진행 일시와 발표 예정일이 따로 없어, 결과를 묻지 않는
//   일정(시험 날 · 면접)을 진행 일시(바쁨)로, 결과를 묻는 일정(통과 선택지가 있다)을 발표 예정일(종일, 한가함)로 본다.
//   지금 단계는 남은 첫 일정부터 처음 만나는 결과를 묻는 일정까지다. 활동 일정은 넣지 않는다
// - 거절 · 탈락: 아무것도 넣지 않는다(취소는 참가 기록을 지우므로 기록이 없다)
// - 찜 · 캘린더에만: 지원 마감일(모집 기간의 끝)만 종일 항목에 한가함으로. 일정은 넣지 않는다. 모집 마감을 모르거나 개설자가
//   모집을 닫은 활동은 아무것도 넣지 않는다. 지원하면 위 규칙을 따른다
// 제목은 "일정 제목 · 활동 이름"이다(좁은 달력 칸에서 일정 제목이 먼저 보이게). 일정이 없는 이벤트는 활동 이름만 적는다
// 날짜가 글자뿐인 일정(dateLabel)은 캘린더에 놓을 수 없어 뺀다. 일정은 고른 구분으로 해석한 것이다(ParticipationState.resolved)
object CalendarEntries {

    // event는 그 활동의 프로그램이 이벤트 종류인지(ProgramMode.EVENT), pageUrl은 활동 페이지 링크(웹 주소 설정이 없으면 null)다.
    // now는 서울 벽시계 시각이다(ParticipationState와 같다)
    fun of(
        activity: Activity,
        participation: Participation,
        state: ParticipationState,
        event: Boolean,
        now: LocalDateTime,
        pageUrl: String?,
    ): List<IcsEvent> {
        val context = Context(activity, state, pageUrl)
        return when {
            participation.saveType != SaveType.APPLIED -> listOfNotNull(context.deadlineEvent())

            state.selectionStatus == SelectionStatus.DONE -> context.activityEvents(event)

            state.selectionStatus == SelectionStatus.REMAINING ->
                context.currentStage(participation, now).mapNotNull(context::stageEvent)

            else -> emptyList()
        }
    }

    private class Context(val activity: Activity, val state: ParticipationState, val pageUrl: String?) {

        private val stages = state.resolved.schedules.filter { it.phase == SchedulePhase.SELECTION }

        // 지원 마감일: 모집 기간의 끝 날짜를 종일 항목으로(시각이 있어도 날짜만). 접속 링크와 장소는 싣지 않는다
        fun deadlineEvent(): IcsEvent? {
            val deadline = activity.recruitment.to?.takeIf { activity.closedAt == null } ?: return null
            return IcsEvent(
                uid = uid("recruitment-end", activity.id.toString()),
                summary = "지원 마감 · ${activity.name}",
                start = deadline.copy(time = null),
                end = null,
                busy = false,
                pageUrl = pageUrl,
            )
        }

        // 확정된 참가자의 일정은 바쁨이고 접속 링크를 싣는다(계약 "장소와 온라인": 접속 링크는 확정된 참가자에게 보인다)
        fun activityEvents(event: Boolean): List<IcsEvent> {
            val schedules = state.resolved.schedules.filter { it.phase == SchedulePhase.ACTIVITY }
            if (schedules.isEmpty() && event) return listOfNotNull(wholeEvent())
            return schedules.mapNotNull { schedule ->
                val start = schedule.from ?: return@mapNotNull null
                // 일정에 장소도 접속 링크도 없으면 활동의 장소를 물려받는다(계약 "장소와 온라인": 비우면 위의 것)
                val place = schedule.place ?: state.resolved.place.takeIf { schedule.onlineUrl == null }
                IcsEvent(
                    uid = uid("schedule", schedule.id.toString()),
                    summary = "${schedule.title} · ${activity.name}",
                    start = start,
                    end = schedule.to,
                    busy = true,
                    place = place,
                    onlineUrl = schedule.onlineUrl,
                    pageUrl = pageUrl,
                    repeat = schedule.repeat,
                )
            }
        }

        // 일정이 없는 이벤트의 전체 시간: 활동 기간. 시작을 모르면 놓을 수 없다. 한쪽에만 시각이 있으면 종일로 낸다
        private fun wholeEvent(): IcsEvent? {
            val period = state.resolved.period
            val start = period.from ?: return null
            val timed = start.time != null && period.to?.time != null
            return IcsEvent(
                uid = uid("activity", activity.id.toString()),
                summary = activity.name,
                start = if (timed || period.to == null) start else start.copy(time = null),
                end = period.to?.let { if (timed) it else it.copy(time = null) },
                busy = true,
                place = state.resolved.place,
                pageUrl = pageUrl,
            )
        }

        // 지금 단계의 일정: 남은 선발 일정을 순서대로 보다가 결과를 묻는 일정(발표)을 만나면 거기까지.
        // 본인 기록(EXTERNAL)은 ParticipationState가 정한 지금 단계(currentStageId)부터 세고, 결과를 묻는 일정은 통과를 남길 때까지 남는다.
        // 앱 참여 신청(대기)은 단계 기록이 없어 날짜로만 본다: 지난 일정은 뺀다
        // 선발 단계를 따로 적은 활동은 묶인 단계(ResolvedActivity.stages)에서 지금 단계를 찾는다
        fun currentStage(participation: Participation, now: LocalDateTime): List<Schedule> {
            if (activity.stages.isNotEmpty()) {
                val applied = participation.application != null
                val stage = state.resolved.stages.firstOrNull { stage ->
                    stage.schedules.any { if (applied) !it.isOver(now) else it.id == state.currentStageId }
                }
                return stage?.schedules.orEmpty().filter { (!applied && it.asksResult()) || !it.isOver(now) }
            }
            val remaining = if (participation.application != null) {
                stages.filter { !it.isOver(now) }
            } else {
                val current = stages.indexOfFirst { it.id == state.currentStageId }
                if (current < 0) return emptyList()
                stages.drop(current).filter { it.asksResult() || !it.isOver(now) }
            }
            val announcement = remaining.indexOfFirst { it.asksResult() }
            return if (announcement < 0) remaining else remaining.take(announcement + 1)
        }

        // 진행 일시는 일정 그대로 바쁨, 발표 예정일은 날짜만 남긴 종일 항목에 한가함이다. 선발 일정은 반복하지 않는다(Schedule의 규칙).
        // 선발 일정의 장소는 활동의 장소를 물려받지 않는다(발표나 온라인 시험에 활동 장소가 붙지 않게)
        fun stageEvent(stage: Schedule): IcsEvent? {
            val start = stage.from ?: return null
            val announcement = stage.stage?.let { it.role == StageRole.ANNOUNCEMENT } ?: stage.asksResult()
            return IcsEvent(
                uid = uid("schedule", stage.id.toString()),
                summary = "${stage.title} · ${activity.name}",
                start = if (announcement) start.copy(time = null) else start,
                end = stage.to?.let { if (announcement) it.copy(time = null) else it },
                busy = !announcement,
                place = stage.place,
                onlineUrl = stage.onlineUrl,
                pageUrl = pageUrl,
            )
        }

        // 결과를 묻는 일정인지(ParticipationState와 같은 기준: 통과로 남길 선택지가 있다)
        private fun Schedule.asksResult(): Boolean = statusOptions.any { it.kind == StatusKind.PASSED }

        // 지난 일정인지. 날짜를 모르는 일정은 지난 것으로 보지 않는다. 시각을 모르면 그날 끝까지로 본다
        private fun Schedule.isOver(now: LocalDateTime): Boolean = (to ?: from)?.let { now > it.end() } ?: false

        private fun Moment.end(): LocalDateTime = date.atTime(time ?: LocalTime.MAX)
    }

    // 항목의 UID: 같은 일정은 늘 같은 값이라 캘린더 앱이 새 항목이 아니라 바뀐 항목으로 안다. 일정 id는 활동을 고쳐도 그대로다
    private fun uid(kind: String, id: String) = "$kind-$id@$UID_DOMAIN"

    private const val UID_DOMAIN = "dearby.wid.io.kr"
}
