-- 발견의 "열리면 알림"(docs/api/discover.md "열리면 알림", dearby-contracts product/02-states-policies.md "발견").
-- 새 표 하나와 알림 종류 하나만 더한다. 기존 행은 바꾸지 않는다.

-- 모집 예정인 활동에 건 알림: 회원과 활동마다 한 행. 모집이 시작되면 서버가 알림을 한 번 보내고 이 행을 지운다.
-- 모집 시작 시각은 여기 두지 않는다(활동의 모집 기간을 그때그때 본다): 시작일이 바뀌면 바뀐 날에 나간다.
-- 활동을 지우면 함께 지워지고(on delete cascade), 모집을 닫았거나 모집 기간이 없어진 활동의 행은 보내지 않고 지운다.
-- 계정 행을 지우면(탈퇴 2년 뒤) 함께 지워진다. 탈퇴한 계정의 행은 그 전에도 탈퇴 30일 뒤 파기 작업이 지운다
create table recruitment_alerts
(
    user_id     uuid                     not null,
    activity_id uuid                     not null,
    created_at  timestamp with time zone not null,
    constraint recruitment_alerts_pkey primary key (user_id, activity_id),
    constraint recruitment_alerts_user_id_fkey foreign key (user_id) references users (id) on delete cascade,
    constraint recruitment_alerts_activity_id_fkey foreign key (activity_id) references activities (id) on delete cascade
);
-- 그 활동에 건 사람 수(호스트), 보낼 차례인 행 찾기
create index recruitment_alerts_activity_id_idx on recruitment_alerts (activity_id);

-- 알림 종류 RECRUITMENT_OPENED(알림을 건 활동의 모집이 시작됨, docs/api/notification.md "종류")를 더한다.
-- V53과 같은 방식으로 같은 이름의 check를 다시 만든다. 기존 값은 그대로라 기존 행은 모두 통과한다
alter table notifications
    drop constraint notifications_type_check,
    add constraint notifications_type_check check (type in (
        'STAGE_QUESTION', 'NEW_RECRUITMENT', 'RECRUITMENT_DEADLINE', 'EVENT_REMINDER', 'CARD_EXCHANGE_REQUEST',
        'REVIEW_REQUEST', 'NOTICE', 'ASSIGNMENT_EVALUATED', 'MIN_HEADCOUNT', 'OCCURRENCE_CANCELLED',
        'OCCURRENCE_SKIPPED', 'TIMETABLE_MORNING', 'ACTIVITY_SPACE_APPROVAL', 'CARD_EXCHANGED', 'RECRUITMENT_OPENED'
        ));
