package io.wid.dearby.domain.activity

// 활동의 일정 하나(시안 ③·④의 일정 카드의 한 줄). 선발 과정(SELECTION)이나 활동 일정(ACTIVITY)에 속한다.
// 날짜가 정해졌으면 from(끝이 있으면 to까지), 정해지지 않았으면 글자 날짜 dateLabel("12월 중") 가운데 하나만 둔다
// (시안: 날짜 없이 dateLabel만 있는 일정은 날짜 미정 목록에 둔다). 끝이 있으면 시작과 끝의 시각은 둘 다 있거나 둘 다 없다
// (하루 종일이거나 시각이 있는 일정: 달력에 놓을 수 있는 두 가지뿐이다).
// statusOptions는 선발 단계에서 사용자가 남길 수 있는 결과의 선택지다. 선발 과정의 일정에만 둘 수 있고
// PASSED·FAILED 종류는 하나씩까지다(시안 ㉖: 통과 버튼은 그 단계의 PASSED 종류 상태로 기록한다).
// id는 활동을 고쳐도 그대로다. 불변이고 규칙은 init이 보므로 copy로도 어길 수 없다(#35)
data class Schedule(
    val id: ScheduleId,
    val phase: SchedulePhase,
    val title: String,
    val from: Moment?,
    val to: Moment?,
    val dateLabel: String?,
    val statusOptions: List<StatusOption>,
) {
    init {
        requireValid(isOneLine(title, TITLE_MAX_LENGTH), "schedules.title")
        requireValid(dateLabel == null || isOneLine(dateLabel, DATE_LABEL_MAX_LENGTH), "schedules.dateLabel")
        requireValid((from == null) != (dateLabel == null), "schedules.from, schedules.dateLabel")
        requireValid(to == null || (from != null && !to.isBefore(from)), "schedules.to")
        requireValid(to == null || (from?.time == null) == (to.time == null), "schedules.from.time, schedules.to.time")
        requireValid(
            statusOptions.size <= MAX_STATUS_OPTION_COUNT &&
                (phase == SchedulePhase.SELECTION || statusOptions.isEmpty()) &&
                SINGLE_KINDS.all { kind -> statusOptions.count { it.kind == kind } <= 1 },
            "schedules.statusOptions",
        )
    }

    companion object {
        // 요청 DTO의 형식 검사도 이 값을 쓴다(인가보다 먼저 400)
        const val TITLE_MAX_LENGTH = 100 // activity_schedules.title
        const val DATE_LABEL_MAX_LENGTH = 30 // activity_schedules.date_label
        const val MAX_STATUS_OPTION_COUNT = 10

        // 한 단계에 하나씩만 둘 수 있는 종류
        private val SINGLE_KINDS = listOf(StatusKind.PASSED, StatusKind.FAILED)

        // 제목과 글자 날짜를 정리한 일정(NFC, 앞뒤 공백. 글자 날짜가 비면 없는 것으로). id는 application이 정한다:
        // 고치는 일정은 그 일정의 id, 새 일정은 새 id
        fun create(
            id: ScheduleId,
            phase: SchedulePhase,
            title: String,
            from: Moment?,
            to: Moment?,
            dateLabel: String?,
            statusOptions: List<StatusOption>,
        ) = Schedule(
            id = id,
            phase = phase,
            title = cleaned(title),
            from = from,
            to = to,
            dateLabel = dateLabel?.let(::cleaned)?.ifEmpty { null },
            statusOptions = statusOptions,
        )
    }
}

// 일정이 속한 묶음(시안 ③·④ 일정 카드의 두 노드). DB(activity_schedules.phase)·JSON에 이름 그대로 쓴다
enum class SchedulePhase {
    SELECTION, // 선발 과정
    ACTIVITY, // 활동 일정
}
