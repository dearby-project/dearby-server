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

    // 불러온 항목의 확인 기록을 확인 시각부터 두는 기간(#82). 목록을 받은 뒤 프로젝트를 저장할 때까지만 필요하다.
    // 저장할 때도 이 기간 안의 기록만 인정한다
    val VERIFIED_ITEM: Duration = Duration.ofDays(7)

    // 지원팀 문의를 처리 표시(처리함·닫음)한 날부터 두는 기간(2026-11-10 사용자 결정, #75). 처리 전 문의는 지우지 않는다
    val INQUIRY: Period = Period.ofYears(1)

    // 이메일 인증 요청을 만든 때부터 두는 기간(#163). 받는 주소마다 하루 횟수 제한을 이 표로 세므로 하루보다 짧으면 안 된다.
    // 남의 주소일 수 있어 그보다 길게 두지 않는다. 탈퇴 여부와 관계없이 지운다
    val EMAIL_VERIFICATION: Duration = Duration.ofDays(1)

    // 휴대폰 인증 기록(쓴 Firebase ID 토큰의 해시)을 만든 때부터 두는 기간(#164). 같은 토큰 다시 쓰기(토큰 수명 1시간)와
    // 사용자마다 하루 횟수를 이 표로 보므로 하루보다 짧으면 안 된다. 탈퇴 여부와 관계없이 지운다
    val PHONE_VERIFICATION: Duration = Duration.ofDays(1)
}
