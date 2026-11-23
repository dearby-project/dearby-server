package io.wid.dearby.domain.calendar

import io.wid.dearby.domain.activity.Activity
import io.wid.dearby.domain.activity.Moment
import io.wid.dearby.domain.activity.MomentRange
import io.wid.dearby.domain.activity.Place
import io.wid.dearby.domain.activity.ResolvedActivity
import io.wid.dearby.domain.activity.Schedule
import io.wid.dearby.domain.activity.ScheduleId
import io.wid.dearby.domain.activity.SchedulePhase
import io.wid.dearby.domain.activity.SelectionStage
import io.wid.dearby.domain.activity.StageRole
import io.wid.dearby.domain.activity.StatusKind
import io.wid.dearby.domain.activity.announcesByTitle
import io.wid.dearby.domain.participation.Participation
import io.wid.dearby.domain.participation.ParticipationState
import io.wid.dearby.domain.participation.SaveType
import io.wid.dearby.domain.participation.SelectionStatus
import io.wid.dearby.domain.timetable.MyChoice
import io.wid.dearby.domain.timetable.MyEntry
import io.wid.dearby.domain.timetable.MyItem
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

// 참가 기록 하나가 구독 주소에 넣는 캘린더 항목(docs/api/calendar-feed.md "무엇이 들어가나", 계약 "캘린더로 내보내기"의 상태별 표).
// 계약의 이름을 지금 서버의 자료로 옮긴 것이다:
// - 확정(참가자, ParticipationState.participant): 활동 일정(ACTIVITY)을 바쁨으로. 일정이 하나도 없는 이벤트(와 기간이 14일 안인 활동)는 활동 기간 하나를 낸다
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
    // now는 서울 벽시계 시각이다(ParticipationState와 같다). myEntries는 확정된 참가자의 "내 일정"을 전체 시간마다(일정 id, 활동의
    // 전체 시간은 null) 모은 것이고 그 일정의 설명에 순서대로 적는다(계약 "공통 항목과 담은 항목은 그 항목의 설명에 순서대로 적습니다")
    @Suppress("LongParameterList") // 참가 기록 하나를 캘린더 항목으로 옮기는 데 드는 값이다
    fun of(
        activity: Activity,
        participation: Participation,
        state: ParticipationState,
        event: Boolean,
        now: LocalDateTime,
        pageUrl: String?,
        myEntries: Map<ScheduleId?, List<MyEntry>> = emptyMap(),
    ): List<IcsEvent> {
        val context = Context(activity, state, pageUrl, myEntries)
        return when {
            participation.saveType != SaveType.APPLIED -> listOfNotNull(context.deadlineEvent())

            // 확인을 기다리는 참여 확인 요청(지난 활동 추가)은 선발 단계를 내지 않는다
            participation.application?.pendingConfirmation == true -> emptyList()

            state.selectionStatus == SelectionStatus.DONE -> context.activityEvents(event)

            state.selectionStatus == SelectionStatus.REMAINING ->
                context.currentStage(participation, now).mapNotNull(context::stageEvent)

            else -> emptyList()
        }
    }

    private class Context(
        val activity: Activity,
        val state: ParticipationState,
        val pageUrl: String?,
        val myEntries: Map<ScheduleId?, List<MyEntry>>,
    ) {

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
            if (schedules.isEmpty() && (event || shortPeriod(state.resolved.period))) {
                return listOfNotNull(wholeEvent())
            }
            return schedules.flatMap { schedule ->
                val start = schedule.from ?: return@flatMap emptyList()
                // 일정에 장소도 접속 링크도 없으면 활동의 장소를 물려받는다(계약 "장소와 온라인": 비우면 위의 것)
                val place = schedule.place ?: state.resolved.place.takeIf { schedule.onlineUrl == null }
                val main = IcsEvent(
                    uid = uid("schedule", schedule.id.toString()),
                    summary = "${schedule.title} · ${activity.name}",
                    start = start,
                    end = schedule.to,
                    busy = true,
                    place = place,
                    onlineUrl = schedule.onlineUrl,
                    pageUrl = pageUrl,
                    repeat = schedule.repeat,
                    agenda = agenda(schedule.id),
                    exdates = schedule.holidayDates(),
                )
                listOf(main) + exceptionEvents(schedule, main, activity.name)
            }
        }

        // 일정이 없는 활동의 전체 시간: 활동 기간(periodEvent)
        private fun wholeEvent(): IcsEvent? = periodEvent(activity, state.resolved, true, pageUrl, agenda(null))

        // 그 전체 시간의 내 일정을 설명에 적을 줄로: "10:00 기조연설 · 그랜드볼룸". 여러 날에 걸친 시간표는 "2일차 10:00 …"처럼 날을 붙인다.
        // 고를 것이 남은 시간대는 제목 없이 "13:00 고를 항목 2개"다(고르는 화면이 아닌 곳에는 고를 항목의 제목을 내지 않는다)
        private fun agenda(scheduleId: ScheduleId?): List<String> {
            val entries = myEntries[scheduleId].orEmpty()
            val days = entries.any { it.start.day > 0 }
            return entries.map { entry ->
                val at = (if (days) "${entry.start.day + 1}일차 " else "") + entry.start.time.format(AGENDA_TIME)
                when (entry) {
                    is MyItem ->
                        listOfNotNull("$at ${entry.item.title}", entry.item.place?.displayName()).joinToString(" · ")

                    is MyChoice -> "$at 고를 항목 ${entry.count}개"
                }
            }
        }

        // 지금 단계의 일정: 남은 선발 일정을 순서대로 보다가 단계를 끝맺는 발표(SelectionStage.isAnnouncement)를 만나면 거기까지.
        // 본인 기록(EXTERNAL)은 ParticipationState가 정한 지금 단계(currentStageId)부터 세고, 결과를 묻는 일정은 통과를 남길 때까지 남는다.
        // 앱 참여 신청(대기)은 단계 기록이 없어 날짜로만 본다: 지난 일정은 뺀다
        // 선발 단계를 따로 적은 활동은 묶인 단계(ResolvedActivity.stages)에서 지금 단계를 찾는다
        fun currentStage(participation: Participation, now: LocalDateTime): List<Schedule> {
            if (activity.stages.isNotEmpty()) {
                val applied = participation.application != null
                // 앱 참여 신청은 호스트가 발표한 결과로 정한 지금 단계(SelectionProgress)가 있으면 그 단계다(선발 결과 발표)
                val decided = state.selection.currentStageId?.takeIf { applied }
                val stage =
                    state.resolved.stages.firstOrNull { it.id == decided }
                        ?: state.resolved.stages.firstOrNull { stage ->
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
            val announcement = remaining.indexOfFirst { it.endsStage() }
            return if (announcement < 0) remaining else remaining.take(announcement + 1)
        }

        // 진행 일시는 일정 그대로 바쁨, 발표 예정일은 날짜만 남긴 종일 항목에 한가함이다. 선발 일정은 반복하지 않는다(Schedule의 규칙).
        // 선발 일정의 장소는 활동의 장소를 물려받지 않는다(발표나 온라인 시험에 활동 장소가 붙지 않게)
        fun stageEvent(stage: Schedule): IcsEvent? {
            val start = stage.from ?: return null
            val announcement = stage.stage?.let { it.role == StageRole.ANNOUNCEMENT } ?: stage.endsStage()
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

        // 결과를 묻는 일정인지(ParticipationState와 같은 기준: 통과로 남길 선택지가 있다). 통과를 남길 때까지 남는 일정이다
        private fun Schedule.asksResult(): Boolean = statusOptions.any { it.kind == StatusKind.PASSED }

        // 단계를 적지 않은 활동에서 단계를 끝맺는 발표인지(선발 과정 카드의 묶기와 같은 기준, SelectionStage.of)
        private val byTitle = activity.announcesByTitle()

        private fun Schedule.endsStage(): Boolean = SelectionStage.isAnnouncement(this, byTitle)

        // 지난 일정인지. 날짜를 모르는 일정은 지난 것으로 보지 않는다. 시각을 모르면 그날 끝까지로 본다
        private fun Schedule.isOver(now: LocalDateTime): Boolean = (to ?: from)?.let { now > it.end() } ?: false

        private fun Moment.end(): LocalDateTime = date.atTime(time ?: LocalTime.MAX)
    }

    // 일정이 없는 활동의 전체 시간: 활동 기간 하나. 시작을 모르면 놓을 수 없다. 한쪽에만 시각이 있으면 종일로 낸다.
    // 장소는 해석한 활동의 장소(구분 항목이 바꿨으면 그것)다. 구독 주소와 파일로 받기가 같이 쓴다
    internal fun periodEvent(
        activity: Activity,
        resolved: ResolvedActivity,
        busy: Boolean,
        pageUrl: String?,
        agenda: List<String> = emptyList(),
    ): IcsEvent? {
        val period = resolved.period
        val start = period.from ?: return null
        val timed = start.time != null && period.to?.time != null
        return IcsEvent(
            uid = uid("activity", activity.id.toString()),
            summary = activity.name,
            start = if (timed || period.to == null) start else start.copy(time = null),
            end = period.to?.let { if (timed) it else it.copy(time = null) },
            busy = busy,
            place = resolved.place,
            pageUrl = pageUrl,
            agenda = agenda,
        )
    }

    // 구독 주소에서 일정이 없는 이벤트가 아닌 활동(프로그램 종류)의 활동 기간을 낼지: 며칠짜리(공모전 · 전시처럼 기간이 곧 일정)만.
    // 몇 달짜리 활동 기간이 캘린더를 덮지 않게 한다
    internal fun shortPeriod(period: MomentRange): Boolean {
        val from = period.from ?: return false
        val to = period.to ?: return true
        return ChronoUnit.DAYS.between(from.date, to.date) < SHORT_PERIOD_DAYS
    }

    // "이 일정만" 고치거나 취소한 회차: 같은 UID에 그 회차의 원래 시작(RECURRENCE-ID)으로 적은 예외 항목(계약 "캘린더로 내보내기"의 반복 표).
    // 취소는 STATUS:CANCELLED다. 쉬는 날이 된 회차는 EXDATE로 빠지므로 예외 항목을 내지 않는다. main은 그 반복 묶음의 항목이다
    internal fun exceptionEvents(
        schedule: Schedule,
        main: IcsEvent,
        activityName: String,
        links: Boolean = true,
    ): List<IcsEvent> {
        if (schedule.repeat == null) return emptyList()
        val start = schedule.from!!
        val days = schedule.to?.let { ChronoUnit.DAYS.between(start.date, it.date) } ?: 0
        return schedule.exceptions.changes.values.sortedBy { it.date }
            .filter { schedule.startsOn(it.date) }
            .map { change ->
                val to = schedule.to?.let { Moment(change.date.plusDays(days), change.toTime ?: it.time) }
                main.copy(
                    summary = "${change.title ?: schedule.title} · $activityName",
                    start = Moment(change.date, change.fromTime ?: start.time),
                    end = to,
                    place = change.place ?: main.place,
                    onlineUrl = if (links) change.onlineUrl ?: main.onlineUrl else null,
                    repeat = null,
                    exdates = emptyList(),
                    recurrenceId = Moment(change.date, start.time),
                    cancelled = change.cancelled,
                )
            }
    }

    // 항목의 UID: 같은 일정은 늘 같은 값이라 캘린더 앱이 새 항목이 아니라 바뀐 항목으로 안다. 일정 id는 활동을 고쳐도 그대로다
    internal fun uid(kind: String, id: String) = "$kind-$id@$UID_DOMAIN"

    private fun Place.displayName(): String? = name ?: address ?: short

    private const val SHORT_PERIOD_DAYS = 14
    private const val UID_DOMAIN = "dearby.wid.io.kr"
    private val AGENDA_TIME = DateTimeFormatter.ofPattern("HH:mm")
}
