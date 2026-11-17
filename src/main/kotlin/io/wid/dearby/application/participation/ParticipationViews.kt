package io.wid.dearby.application.participation

import io.wid.dearby.application.activity.ActivityView
import io.wid.dearby.domain.activity.RecruitmentStatus
import io.wid.dearby.domain.activity.ResolvedActivity
import io.wid.dearby.domain.activity.SelectionStage
import io.wid.dearby.domain.activity.Track
import io.wid.dearby.domain.activity.TrackGroup
import io.wid.dearby.domain.activity.TrackId
import io.wid.dearby.domain.applicationform.Answer
import io.wid.dearby.domain.applicationform.ApplicationForm
import io.wid.dearby.domain.organization.OrganizationId
import io.wid.dearby.domain.participation.Completion
import io.wid.dearby.domain.participation.NextEvent
import io.wid.dearby.domain.participation.Participation
import io.wid.dearby.domain.participation.ParticipationState
import io.wid.dearby.domain.participation.ParticipationStatus
import io.wid.dearby.domain.participation.SelectionPosition
import io.wid.dearby.domain.participation.SelectionProgress
import io.wid.dearby.domain.pastactivity.PastActivityRequest
import io.wid.dearby.domain.pastactivity.PersonalRecordState
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.util.UUID

// 활동 기록 한 줄(docs/api/participation.md "지난 활동 추가"): 담은 활동(ParticipationView)이나 목록에 없는 활동의 개인 기록
// (PersonalRecordView). 내 활동 목록 · 프로필의 활동 섹션 · 명함의 활동 기록이 둘을 섞어 같은 순서로 놓는다
sealed interface ActivityRecordView {
    val recordStatus: ParticipationStatus? // 화면 상태(캘린더에만은 null)
    val recordDate: LocalDate // 참여 이력의 날짜
    val recordNext: NextEvent? // 다음 일정
    val recordSavedAt: OffsetDateTime // 처음 담은(적은) 때
    val recordPeriodEnd: LocalDate? // 활동 기간의 끝(지난 활동의 순서)
    val recordId: UUID // 같은 순서 안에서 마지막으로 견주는 값(활동 id · 요청 id)
}

// 응답에 보여 줄 내 활동: 참가 기록, 지금 시각으로 계산한 상태(고른 구분으로 해석한 값 포함), 그 활동(프로그램·모집 상태)
data class ParticipationView(
    val participation: Participation,
    val state: ParticipationState,
    val activity: ActivityView,
) : ActivityRecordView {
    override val recordStatus get() = state.status
    override val recordDate get() = state.date
    override val recordNext get() = state.next
    override val recordSavedAt get() = participation.savedAt
    override val recordPeriodEnd get() = state.resolved.period.to?.date
    override val recordId get() = participation.activityId

    // 호스트의 확인을 기다리는 참여 확인 요청(지난 활동 추가)
    val pendingConfirmation: Boolean
        get() = participation.application?.pendingConfirmation == true

    // 확인을 기다리는 참여 확인 요청이고 활동 기간이 끝났다(now는 서울 벽시계 시각). 프로필의 지난 활동 섹션에 든다
    fun pendingOver(now: LocalDateTime): Boolean = pendingConfirmation &&
        state.resolved.period.to?.let { now > it.date.atTime(it.time ?: RecruitmentStatus.UNKNOWN_END) } == true
}

// 개인 기록: 활동에 이어지지 않은 지난 활동 등록 요청(본인이 기록함)과 고른 조직(지금 이름, 지워졌거나 고르지 않았으면 null), 기간으로 정한 상태
data class PersonalRecordView(
    val request: PastActivityRequest,
    val organization: OrganizationRef?,
    val state: PersonalRecordState,
) : ActivityRecordView {
    override val recordStatus get() = state.status
    override val recordDate get() = state.date
    override val recordNext get() = state.next
    override val recordSavedAt get() = request.createdAt
    override val recordPeriodEnd get() = state.period.to?.date
    override val recordId get() = request.id
}

// 조직 한 줄(id와 지금 이름)
data class OrganizationRef(val id: OrganizationId, val name: String)

// 내 활동 목록의 한 쪽과 조건에 맞는 전체 수
data class ParticipationPage(val participations: List<ActivityRecordView>, val totalCount: Int)

// 프로필의 활동 섹션(시안 ㉗-a): 참여 중(다음 일정이 가까운 순)과 지난 활동(끝난 날이 최근인 순). 개인 기록도 섞인다
data class ProfileActivities(val participating: List<ActivityRecordView>, val past: List<ActivityRecordView>)

// 목록의 순서
enum class ParticipationSort {
    DATE, // 참여 이력(시안 ⑧-0): 날짜 오름차순
    STATUS, // 홈의 내 활동 묶음(시안 ①): 참여 중 → 대기 중 → 선발 중 → 찜 → 끝남, 같은 상태 안에서는 다음 일정이 가까운 순
}

// 신청자 한 사람과 프로필 사진의 공개 주소(#117 참가자 목록)
// trackIds는 그 사람의 지금 구분 항목(묶음 순서), position은 선발 자리(선발 결과 발표)
data class ApplicantView(
    val applicant: Applicant,
    val imageUrl: String?,
    val trackIds: List<TrackId> = emptyList(),
    val position: SelectionPosition? = null,
    val completion: Completion? = null,
    val teamId: java.util.UUID? = null, // 팀으로 지원했으면 그 팀
)

// 신청 하나의 자세한 것: 참가 기록(신청 · 고른 구분), 그 활동의 지원서 질문, 낸 답(질문 순서)
data class ApplicationDetail(val participation: Participation, val form: ApplicationForm, val answers: List<Answer>)

// 호스트가 보는 신청자 한 사람: 목록의 한 줄과 그 신청의 자세한 것
data class ApplicantDetail(val applicant: ApplicantView, val application: ApplicationDetail)

// 활동의 타임라인(docs/api/participation.md "활동의 타임라인"): 고른 구분 조합으로 해석한 선발 단계와 활동 일정.
// choiceGroups는 일정이 갈리는 구분(골라야 하는 구분), chosen은 이번 계산에 쓴 항목(묶음 순서), mine은 내 참가 기록이 고른 항목
// (기록이 없으면 null), isMine은 이번 계산이 내 구분으로 한 것인지(일정이 갈리는 구분의 항목이 같다)다. datesHidden이면 골라야 하는 구분을 다 고르지 않아 날짜를 주지 않는다(단계 이름만).
// progress는 내 진행 상태이고 지원함으로 담았고 chosen이 내 구분과 같을 때만 있다(다른 구분을 둘러볼 때는 null)
data class ActivityTimeline(
    val activity: ActivityView,
    val choiceGroups: List<TrackGroup>,
    val chosen: List<Track>,
    val mine: List<Track>?,
    val isMine: Boolean,
    val datesHidden: Boolean,
    val stages: List<SelectionStage>,
    val resolved: ResolvedActivity,
    val progress: SelectionProgress?,
)

// 승인 · 거절 하나: 그 신청자, 바뀌었는지(같은 결정이면 그대로다), 바뀐 기록
data class Decision(val applicant: ApplicantView, val changed: Boolean, val participation: Participation)

// "참여했어요" 하나: 그 뒤의 내 활동과, 호스트에게 참여 확인 요청을 새로 냈는지(알림을 보낸다)
data class Attended(val view: ParticipationView, val requested: Boolean)

// 확정된 참가자 한 사람과 그 사람의 해석된 구분 항목(과제의 대상을 정한다)
data class ConfirmedParticipant(val applicant: ApplicantView, val trackIds: List<TrackId>)

// 트랙 하나의 지금 확정된 수와 정원(없으면 null)
data class TrackCount(val trackId: TrackId, val name: String, val capacity: Int?, val confirmedCount: Int)
