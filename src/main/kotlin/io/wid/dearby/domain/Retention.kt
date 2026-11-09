package io.wid.dearby.domain

import java.time.Duration
import java.time.Period

// 지운 것을 두는 기간(2026-11-09 사용자 결정, #22). 지나면 하루 한 번 작업(RetentionService)이 파기한다
object Retention {
    // 탈퇴 뒤 복구할 수 있는 기간. 지나면 내용(프로필·프로젝트, 연결의 이메일·이름·사진)을 파기하고 연결을 떼어 낸다
    val RESTORE: Duration = Duration.ofDays(30)

    // 계정은 두고 하나만 지운 것(프로젝트, 연결 해제)을 두는 기간
    val DELETED_ITEM: Duration = Duration.ofDays(30)

    // 탈퇴한 계정의 최소 정보(계정 id, 연결된 로그인 식별자, 핸들)는 탈퇴한 날부터, 신고 기록은 만든 날부터 두는 기간
    val RECORD: Period = Period.ofYears(2)
}
