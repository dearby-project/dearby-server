package io.wid.dearby.domain.notification

// 알림 종류(docs/api/notification.md "종류"). DB(notifications.type)·JSON·푸시 data의 type에 이름 그대로 쓴다.
// 배지와 행 안 버튼은 화면이 이 이름으로 고른다. 종류를 더하면 check 제약(V47, V53 · V55 · V60 · V62 · V70 · V73 · V82가 다시 만든 notifications_type_check)도 함께 바꾼다
enum class NotificationType(
    // 시스템 알림에 행동 버튼이 있다(iOS는 길게 눌러 보이는 카테고리 액션, Android는 앱이 그리는 버튼).
    // iOS는 버튼이 숨어 있어 본문 앞에 "꾹 눌러 "를 붙인다(시안 ㉖-a · ㉖-e)
    val pushActions: Boolean = false,
) {
    STAGE_QUESTION(pushActions = true), // 선발 결과 묻기(#112): 통과 · 탈락
    NEW_RECRUITMENT, // 팔로우한 곳의 새 모집(#111)
    RECRUITMENT_DEADLINE, // 모집 마감 임박(#111)
    EVENT_REMINDER, // 행사 D-n(#111)
    CARD_EXCHANGE_REQUEST, // 받은 명함 교환 요청(㉘-f)
    RECRUITMENT_OPENED, // "열리면 알림"을 건 활동의 모집이 시작됨(docs/api/discover.md "열리면 알림")
    CARD_EXCHANGED, // 내 QR을 찍어 명함 교환이 이뤄짐, 코드를 만든 사람에게(docs/api/card-exchange.md "알림")
    REVIEW_REQUEST, // 후기 요청(#143)
    NOTICE, // 개설자의 공지(#146)
    ASSIGNMENT_EVALUATED, // 과제 평가(#150)
    MIN_HEADCOUNT, // 최소 인원 미달, 개설자에게(#144)
    OCCURRENCE_CANCELLED, // 회차 취소(#144)
    OCCURRENCE_SKIPPED, // 이 회차 쉬기(#145)
    TIMETABLE_MORNING, // 시간표 아침 알림(#154)
    ACTIVITY_SPACE_APPROVAL, // 활동 공간 승인 결과, 개설자에게(#157, 정할 것 D17)
    ASSIGNMENT_POSTED, // 과제가 생기거나 마감이 바뀜, 대상 참가자에게(docs/api/assignment.md, V62)
    ASSIGNMENT_DUE, // 과제 마감 24시간 전, 아직 내지 않은 대상 참가자에게(V62)
    SELECTION_RESULT, // 앱 참여 신청의 선발 결과 발표: 단계 통과 · 확정 · 거절(docs/api/participation.md "선발 결과 발표", V60)
    CLUB_REQUEST_RESULT, // 동아리 등록 요청의 승인 · 거절, 요청한 회원에게(docs/api/affiliation.md "동아리 등록 요청", V70)
    TEAM_INVITED, // 팀 초대를 받음(docs/api/team.md "알림", V73)
    TEAM_JOIN_REQUESTED, // 내가 팀장인 팀에 합류 요청이 옴(V73)
    TEAM_ASSIGNED, // 호스트가 나를 팀에 넣거나 옮김(V73)
    TEAM_BELOW_MIN, // 팀원이 나가 팀이 최소 인원보다 적어짐, 호스트에게(V73)
    CONFIRMATION_REQUESTED, // 호스트가 연 활동에 "참여했어요"로 참여 확인을 요청함, 호스트에게(docs/api/participation.md "지난 활동 추가", V82)
    CONFIRMATION_RESULT, // 호스트가 참여 확인 요청을 확인 · 거절함, 요청한 회원에게(V82)
    PAST_ACTIVITY_REQUEST_RESULT, // 운영자가 지난 활동 등록 요청을 활동에 이음 · 반려함, 요청한 회원에게(V82)
}
