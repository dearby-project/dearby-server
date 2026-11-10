package io.wid.dearby.domain

import java.time.Duration
import java.time.Period

// 지운 것을 두는 기간(2026-11-09 사용자 결정, #22. 탈퇴 복구는 2026-11-10에 없앴다, #71). 지나면 하루 한 번 작업(RetentionService)이 파기한다
object Retention {
    // 탈퇴한 계정의 내용(프로필·프로젝트, 연결의 이메일·이름·사진)을 감춘 채 두는 기간. 지나면 파기한다
    val WITHDRAWN_CONTENT: Duration = Duration.ofDays(30)

    // 계정은 두고 하나만 지운 것(프로젝트, 연결 해제)을 두는 기간
    val DELETED_ITEM: Duration = Duration.ofDays(30)

    // 탈퇴한 계정의 최소 정보(계정 id, 연결된 로그인 식별자, 핸들)는 탈퇴한 날부터, 신고 기록은 만든 날부터 두는 기간
    val RECORD: Period = Period.ofYears(2)

    // 지원팀 문의를 처리 표시(처리함·닫음)한 날부터 두는 기간(2026-11-10 사용자 결정, #75). 처리 전 문의는 지우지 않는다
    val INQUIRY: Period = Period.ofYears(1)
}
