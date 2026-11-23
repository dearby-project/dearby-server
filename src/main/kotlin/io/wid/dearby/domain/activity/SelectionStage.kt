package io.wid.dearby.domain.activity

import java.util.UUID

// 선발 단계 하나(docs/api/participation.md "선발 단계", 계약 "선발 단계"): 화면의 진행 막대 한 칸이고 날짜 목록의 한 줄이다.
// 한 사람(고른 항목 조합)에게 맞는 선발 일정을 단계로 묶은 것이다. 묶는 법은 둘이다(Activity.stagesOf).
//  · 선발 단계를 따로 적은 활동(Activity.stages): 일정이 가리키는 단계와 역할(Schedule.stage)로 묶는다. id · name은 적은 단계의 것이다.
//    그 조합에 일정이 없고 다른 항목에는 있는 단계는 건너뛰고(목록에 없다), 어느 항목에도 일정이 없는 단계는 날짜 없이 이름만 있다.
//  · 적지 않은 활동(지금까지의 활동): 일정의 순서와 발표로 읽는 일정으로 묶는다(of). id는 그 단계의 마지막 일정의 id, name은 첫 진행 일정의 제목이다.
data class SelectionStage(val id: UUID, val name: String, val steps: List<Schedule>, val announcement: Schedule?) {

    val schedules: List<Schedule> get() = steps + listOfNotNull(announcement)

    companion object {
        // 선발 단계를 따로 적지 않은 활동의 묶기: 발표로 읽는 일정(isAnnouncement)이 단계를 끝맺고, 그 밖의 일정은 진행(시험 날 · 면접 기간)이다.
        // 진행 일정들을 차례로 모으다가 발표를 만나면 거기까지가 한 단계다(서류처럼 진행 없이 발표만 있어도 한 단계).
        // 끝에 발표 없이 남은 진행 일정들은 발표가 없는 한 단계다. byTitle은 발표를 제목으로 읽는지다(Activity.announcesByTitle).
        // 제목으로 읽을 때는 진행 일정을 단계마다 하나까지만 둔다: 진행이 이어지면 앞 진행은 발표 없는 한 단계다("HRD-Net 수강신청",
        // "인성검사"가 이어지면 두 단계). 화면은 단계 줄의 제목으로 단계 이름(첫 진행 일정의 제목)만 쓰므로 둘째 진행부터는 제목 없이
        // 날짜만 붙는다. 단계를 적은 활동처럼(단계마다 진행 하나) 일정마다 제목이 있는 줄이 되게 한다
        fun of(schedules: List<Schedule>, byTitle: Boolean = false): List<SelectionStage> {
            val stages = mutableListOf<SelectionStage>()
            var steps = mutableListOf<Schedule>()
            schedules.filter { it.phase == SchedulePhase.SELECTION }.forEach { schedule ->
                if (isAnnouncement(schedule, byTitle)) {
                    stages += stage(steps, schedule)
                    steps = mutableListOf()
                } else {
                    if (byTitle && steps.isNotEmpty()) {
                        stages += stage(steps, null)
                        steps = mutableListOf()
                    }
                    steps += schedule
                }
            }
            if (steps.isNotEmpty()) stages += stage(steps, null)
            return stages
        }

        // 단계를 끝맺는 발표인지. 통과 선택지(PASSED)로 읽으면 결과를 묻는 일정(ParticipationState와 같은 기준)이고,
        // 제목으로 읽으면(통과 선택지를 하나도 달지 않은 수집 활동) 제목이 발표 · 결과를 말하는 일정이다(readsAsAnnouncement)
        fun isAnnouncement(schedule: Schedule, byTitle: Boolean): Boolean =
            if (byTitle) readsAsAnnouncement(schedule.title) else schedule.asksResult()

        // 제목이 발표 · 결과를 말하는지: "초록 심사 결과 발표", "1차 합격자 발표", "서류 발표", "최종 선정", "Accepted Organizations Announced".
        // 띄어쓰기와 대소문자는 보지 않는다. 발표를 하는 자리("발표 심사", "발표회", "중간 발표")와 "결과물"은 발표로 읽지 않는다
        fun readsAsAnnouncement(title: String): Boolean {
            val words = NOT_ANNOUNCEMENT.fold(title.lowercase().filterNot { it.isWhitespace() }) { text, word ->
                text.replace(word, " ")
            }
            return ANNOUNCEMENT.any { it in words }
        }

        private val ANNOUNCEMENT = listOf("발표", "합격", "결과", "선정", "announce", "result")
        private val NOT_ANNOUNCEMENT = listOf("발표심사", "발표평가", "발표회", "발표대회", "중간발표", "결과물")

        // 단계를 가리키는 값은 그 단계의 마지막 일정(발표, 없으면 마지막 진행 일정)의 id다(일정 id는 활동을 고쳐도 그대로다).
        // 이름은 첫 진행 일정의 제목, 진행이 없으면 발표의 제목이다
        private fun stage(steps: List<Schedule>, announcement: Schedule?) = SelectionStage(
            id = (announcement ?: steps.last()).id,
            name = (steps.firstOrNull() ?: announcement!!).title,
            steps = steps,
            announcement = announcement,
        )

        // 결과를 묻는 일정인지: 통과로 남길 선택지가 있다(ParticipationState와 같은 기준)
        private fun Schedule.asksResult(): Boolean = statusOptions.any { it.kind == StatusKind.PASSED }
    }
}
