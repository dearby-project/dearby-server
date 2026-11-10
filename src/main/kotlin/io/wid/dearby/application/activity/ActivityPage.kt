package io.wid.dearby.application.activity

import io.wid.dearby.domain.activity.Activity

// 한 프로그램에 딸린 활동 목록의 한 쪽과 그 프로그램의 전체 활동 수
data class ActivityPage(val activities: List<Activity>, val totalCount: Int)
