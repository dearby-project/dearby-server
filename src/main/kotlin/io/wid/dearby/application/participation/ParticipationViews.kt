package io.wid.dearby.application.participation

import io.wid.dearby.application.activity.ActivityView
import io.wid.dearby.domain.participation.Participation
import io.wid.dearby.domain.participation.ParticipationState

// 응답에 보여 줄 내 활동: 참가 기록, 지금 시각으로 계산한 상태(고른 구분으로 해석한 값 포함), 그 활동(프로그램·모집 상태)
data class ParticipationView(
    val participation: Participation,
    val state: ParticipationState,
    val activity: ActivityView,
)

// 내 활동 목록의 한 쪽과 조건에 맞는 전체 수
data class ParticipationPage(val participations: List<ParticipationView>, val totalCount: Int)

// 프로필의 활동 섹션(시안 ㉗-a): 참여 중(다음 일정이 가까운 순)과 지난 활동(끝난 날이 최근인 순)
data class ProfileActivities(val participating: List<ParticipationView>, val past: List<ParticipationView>)

// 목록의 순서
enum class ParticipationSort {
    DATE, // 참여 이력(시안 ⑧-0): 날짜 오름차순
    STATUS, // 홈의 내 활동 묶음(시안 ①): 참여 중 → 대기 중 → 선발 중 → 찜 → 끝남, 같은 상태 안에서는 다음 일정이 가까운 순
}

// 신청자 한 사람과 프로필 사진의 공개 주소(#117 참가자 목록)
data class ApplicantView(val applicant: Applicant, val imageUrl: String?)
