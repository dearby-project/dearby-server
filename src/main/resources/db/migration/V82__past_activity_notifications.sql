-- 알림 종류: 지난 활동 추가의 알림 셋(docs/api/participation.md "지난 활동 추가"의 "알림", docs/api/notification.md "종류").
--   CONFIRMATION_REQUESTED: 회원이 호스트가 연 활동에 "참여했어요"로 참여 확인을 요청함, 그 활동의 호스트(participant.decide)에게
--   CONFIRMATION_RESULT: 호스트가 참여 확인 요청을 확인 · 거절함, 요청한 회원에게
--   PAST_ACTIVITY_REQUEST_RESULT: 운영자가 지난 활동 등록 요청을 활동에 이음 · 반려함, 요청한 회원에게
-- check 제약에 값을 더하기만 한다(이전 서버는 이 종류를 만들지 않는다)
alter table notifications
    drop constraint notifications_type_check,
    add constraint notifications_type_check check (type in (
        'STAGE_QUESTION', 'NEW_RECRUITMENT', 'RECRUITMENT_DEADLINE', 'EVENT_REMINDER', 'CARD_EXCHANGE_REQUEST',
        'REVIEW_REQUEST', 'NOTICE', 'ASSIGNMENT_EVALUATED', 'MIN_HEADCOUNT', 'OCCURRENCE_CANCELLED',
        'OCCURRENCE_SKIPPED', 'TIMETABLE_MORNING', 'ACTIVITY_SPACE_APPROVAL', 'CARD_EXCHANGED', 'RECRUITMENT_OPENED',
        'SELECTION_RESULT', 'ASSIGNMENT_POSTED', 'ASSIGNMENT_DUE', 'CLUB_REQUEST_RESULT',
        'TEAM_INVITED', 'TEAM_JOIN_REQUESTED', 'TEAM_ASSIGNED', 'TEAM_BELOW_MIN',
        'CONFIRMATION_REQUESTED', 'CONFIRMATION_RESULT', 'PAST_ACTIVITY_REQUEST_RESULT'
        ));
