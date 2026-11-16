-- 알림 종류: 동아리 등록 요청의 결과(CLUB_REQUEST_RESULT, docs/api/affiliation.md "동아리 등록 요청"). 요청한 회원에게 승인 · 거절을 알린다.
-- check 제약에 값을 더하기만 한다(이전 서버는 이 종류를 만들지 않는다)
alter table notifications
    drop constraint notifications_type_check,
    add constraint notifications_type_check check (type in (
        'STAGE_QUESTION', 'NEW_RECRUITMENT', 'RECRUITMENT_DEADLINE', 'EVENT_REMINDER', 'CARD_EXCHANGE_REQUEST',
        'REVIEW_REQUEST', 'NOTICE', 'ASSIGNMENT_EVALUATED', 'MIN_HEADCOUNT', 'OCCURRENCE_CANCELLED',
        'OCCURRENCE_SKIPPED', 'TIMETABLE_MORNING', 'ACTIVITY_SPACE_APPROVAL', 'CARD_EXCHANGED', 'RECRUITMENT_OPENED',
        'SELECTION_RESULT', 'ASSIGNMENT_POSTED', 'ASSIGNMENT_DUE', 'CLUB_REQUEST_RESULT'
        ));
