package io.wid.dearby.application.myactivity

import io.wid.dearby.application.activity.ActivityView
import io.wid.dearby.domain.myactivity.MyActivity
import io.wid.dearby.domain.myactivity.MyActivityState

// 응답에 보여 줄 내 활동: 담은 기록, 지금 시각으로 계산한 상태(고른 구분으로 해석한 값 포함), 그 활동(프로그램·모집 상태)
data class MyActivityView(val myActivity: MyActivity, val state: MyActivityState, val activity: ActivityView)

// 내 활동 목록의 한 쪽과 조건에 맞는 전체 수
data class MyActivityPage(val myActivities: List<MyActivityView>, val totalCount: Int)

// 프로필의 활동 섹션(시안 ㉗-a): 참여 중(다음 일정이 가까운 순)과 지난 활동(끝난 날이 최근인 순)
data class ProfileActivities(val participating: List<MyActivityView>, val past: List<MyActivityView>)

// 목록의 순서
enum class MyActivitySort {
    DATE, // 참여 이력(시안 ⑧-0): 날짜 오름차순
    STATUS, // 홈의 내 활동 묶음(시안 ①): 참여 중 → 대기 중 → 선발 중 → 찜 → 끝남, 같은 상태 안에서는 다음 일정이 가까운 순
}
