package io.wid.dearby.domain.calendar

import io.wid.dearby.domain.activity.Activity
import io.wid.dearby.domain.activity.Moment
import io.wid.dearby.domain.activity.RecruitmentStatus
import io.wid.dearby.domain.assignment.Assignment
import java.time.format.DateTimeFormatter

// 과제 마감의 캘린더 항목(계약 "캘린더로 내보내기": 확정된 참가자에게 마감 시각에 짧은 일정을 "한가함"으로, 마감이 같은 과제들은 항목 하나로).
// 시작이 마감 시각이고 끝은 적지 않는다(길이 0인 항목). 시각을 모르는 마감은 그날 23:59다
object AssignmentDeadlines {

    private val KEY = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmm")

    fun events(activity: Activity, assignments: List<Assignment>, pageUrl: String?): List<IcsEvent> = assignments
        .groupBy { Moment(it.dueAt.date, it.dueAt.time ?: RecruitmentStatus.UNKNOWN_END) }
        .map { (due, same) ->
            val title = same.singleOrNull()?.let { "${it.title} 마감" } ?: "과제 ${same.size}개 마감"
            IcsEvent(
                uid = "assignment-due-${activity.id}-${due.date.atTime(due.time).format(KEY)}@dearby.wid.io.kr",
                summary = "$title · ${activity.name}",
                start = due,
                end = null,
                busy = false,
                pageUrl = pageUrl,
            )
        }
}
