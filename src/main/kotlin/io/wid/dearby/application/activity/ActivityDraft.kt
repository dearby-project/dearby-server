package io.wid.dearby.application.activity

import io.wid.dearby.domain.activity.Joining
import io.wid.dearby.domain.activity.Moment
import io.wid.dearby.domain.activity.MomentRange
import io.wid.dearby.domain.activity.Place
import io.wid.dearby.domain.activity.Repeat
import io.wid.dearby.domain.activity.ScheduleId
import io.wid.dearby.domain.activity.SchedulePhase
import io.wid.dearby.domain.activity.StatusKind
import io.wid.dearby.domain.activity.StatusOptionId
import io.wid.dearby.domain.activity.TrackGroupIcon
import io.wid.dearby.domain.activity.TrackGroupId
import io.wid.dearby.domain.activity.TrackGroupLabel
import io.wid.dearby.domain.activity.TrackId
import io.wid.dearby.domain.activity.TrackMode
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
    val preferredEligibility: List<String>,
    val fee: String?,
    val benefits: List<String>,
    val schedules: List<ScheduleDraft>,
    val trackGroups: List<TrackGroupDraft>,
    val joining: Joining,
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
    val place: Place?,
    val onlineUrl: String?,
    val repeat: Repeat?,
)

// 상태 선택지 하나. id가 있으면 그 일정의 그 선택지를 고치는 것이고 없으면 새 선택지다
data class StatusOptionDraft(val id: StatusOptionId?, val kind: StatusKind, val label: String)

// 구분 묶음 하나. id가 있으면 그 활동의 그 묶음을 고치는 것이고 없으면 새 묶음이다. 항목·항목 일정·선택지도 같다
data class TrackGroupDraft(
    val id: TrackGroupId?,
    val label: TrackGroupLabel,
    val name: String,
    val icon: TrackGroupIcon?,
    val tracks: List<TrackDraft>,
    val mode: TrackMode = TrackMode.APPLY,
)

// 구분 항목 하나. id는 같은 묶음에 원래 있던 항목만 가리킬 수 있다(항목을 다른 묶음으로 옮기지 않는다)
data class TrackDraft(val id: TrackId?, val name: String, val overrides: TrackOverridesDraft)

// 항목의 덮어쓰기. null인 칸은 덮어쓰지 않는다
data class TrackOverridesDraft(
    val place: Place?,
    val eligibility: List<String>?,
    val preferredEligibility: List<String>?,
    val fee: String?,
    val benefits: List<String>?,
    val period: MomentRange?,
    val schedules: List<TrackScheduleDraft>,
    val skips: List<Int> = emptyList(), // 건너뛰는 기본 일정의 자리(replaces와 같은 방식)
)

// 항목 일정 하나. replaces는 이 본문의 기본 일정(schedules)의 자리(0부터)다: 만들기 한 번에 새 기본 일정도 가리킬 수 있게
// id가 아니라 자리로 받는다. null이면 기본 일정에 더하는 일정이다
// alsoTrackIds는 짝지은 항목의 id다(이미 있는 다른 묶음의 항목만 가리킬 수 있다)
data class TrackScheduleDraft(
    val schedule: ScheduleDraft,
    val replaces: Int?,
    val alsoTrackIds: List<TrackId> = emptyList(),
)
