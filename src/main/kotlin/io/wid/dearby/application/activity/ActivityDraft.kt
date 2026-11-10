package io.wid.dearby.application.activity

import io.wid.dearby.domain.activity.Moment
import io.wid.dearby.domain.activity.MomentRange
import io.wid.dearby.domain.activity.Place
import io.wid.dearby.domain.activity.ScheduleId
import io.wid.dearby.domain.activity.SchedulePhase
import io.wid.dearby.domain.activity.StatusKind
import io.wid.dearby.domain.activity.StatusOptionId
import io.wid.dearby.domain.program.ProgramId

// 관리자가 활동을 만들거나 고칠 때 보내는 값(POST·PUT /v1/activities). 형식(길이·주소·좌표 범위)은 요청 DTO가 먼저 확인하고
// 정리와 규칙은 Activity가 맡는다. 고치기도 전체 바꾸기라 비운 칸은 지워지고 빠진 일정은 지워진다
data class ActivityDraft(
    val programId: ProgramId,
    val name: String,
    val recruitment: MomentRange,
    val period: MomentRange,
    val place: Place?,
    val applyUrl: String?,
    val officialUrl: String?,
    val eligibility: List<String>,
    val fee: String?,
    val benefits: List<String>,
    val schedules: List<ScheduleDraft>,
)

// 일정 하나. id가 있으면 그 활동의 그 일정을 고치는 것이고(행과 id가 그대로 남는다) 없으면 새 일정이다
data class ScheduleDraft(
    val id: ScheduleId?,
    val phase: SchedulePhase,
    val title: String,
    val from: Moment?,
    val to: Moment?,
    val dateLabel: String?,
    val statusOptions: List<StatusOptionDraft>,
)

// 상태 선택지 하나. id가 있으면 그 일정의 그 선택지를 고치는 것이고 없으면 새 선택지다
data class StatusOptionDraft(val id: StatusOptionId?, val kind: StatusKind, val label: String)
