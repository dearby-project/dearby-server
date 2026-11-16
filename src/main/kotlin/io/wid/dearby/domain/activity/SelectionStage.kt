package io.wid.dearby.domain.activity

// 선발 단계 하나(docs/api/participation.md "선발 단계 묶기", 계약 "선발 단계"): 화면의 진행 막대 한 칸이고 날짜 목록의 한 줄이다.
// 서버의 선발 일정(phase SELECTION)에는 "진행 일시"와 "발표 예정일"이 따로 없어 일정의 순서와 통과 선택지로 묶는다:
// 통과 선택지(PASSED)가 없는 일정은 진행(시험 날 · 면접 기간), 있는 일정은 발표다. 진행 일정들을 차례로 모으다가 발표를 만나면
// 거기까지가 한 단계다(서류처럼 진행 없이 발표만 있어도 한 단계). 끝에 발표 없이 남은 진행 일정들은 발표가 없는 한 단계다.
// 캘린더 내보내기(CalendarEntries)의 "지금 단계"와 같은 규칙이다
data class SelectionStage(val steps: List<Schedule>, val announcement: Schedule?) {
    init {
        require(steps.isNotEmpty() || announcement != null) { "빈 단계는 없다" }
    }

    // 단계를 가리키는 값: 그 단계의 마지막 일정(발표, 없으면 마지막 진행 일정)의 id. 일정 id는 활동을 고쳐도 그대로다
    val id: ScheduleId get() = (announcement ?: steps.last()).id

    // 단계 이름: 첫 진행 일정의 제목, 진행이 없으면 발표의 제목
    val name: String get() = (steps.firstOrNull() ?: announcement!!).title

    val schedules: List<Schedule> get() = steps + listOfNotNull(announcement)

    companion object {
        // 일정 목록(활동의 기본 일정이나 고른 구분으로 해석한 일정)의 선발 일정을 그 순서대로 단계로 묶는다
        fun of(schedules: List<Schedule>): List<SelectionStage> {
            val stages = mutableListOf<SelectionStage>()
            var steps = mutableListOf<Schedule>()
            schedules.filter { it.phase == SchedulePhase.SELECTION }.forEach { schedule ->
                if (schedule.asksResult()) {
                    stages += SelectionStage(steps, schedule)
                    steps = mutableListOf()
                } else {
                    steps += schedule
                }
            }
            if (steps.isNotEmpty()) stages += SelectionStage(steps, null)
            return stages
        }

        // 결과를 묻는 일정(발표)인지: 통과로 남길 선택지가 있다(ParticipationState와 같은 기준)
        private fun Schedule.asksResult(): Boolean = statusOptions.any { it.kind == StatusKind.PASSED }
    }
}
