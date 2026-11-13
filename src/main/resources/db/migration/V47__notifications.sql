-- 알림 기록과 알림 설정(fixabley/dearby-server#110). 규칙은 docs/api/notification.md
-- 알림 하나는 받는 사람에게 보낸 때의 글이다(이메일·푸시처럼): 목록 한 줄의 글(subject로 시작하는 message)과 그림 주소를
-- 보낸 때 그대로 둔다. 활동 이름이 바뀌거나 로고를 바꿔도 옛 알림은 그대로이고, 다른 도메인의 표를 읽지 않는다.
-- activity_id는 누르면 열 활동이다. 외래 키를 두지 않는다: 알림은 보낸 기록이라 활동을 지워도 남고, 화면은 그 활동이 없으면(404) 알린다.
-- data는 종류마다의 문자열 키·값(STAGE_QUESTION의 scheduleId 등)이고 푸시의 data에도 그대로 싣는다.
-- 파기: 탈퇴 30일 뒤, 그리고 만든 지 90일 뒤(docs/api/auth.md "보관과 파기")
create table notifications
(
    id            uuid primary key,
    user_id       uuid                     not null references users (id) on delete cascade,
    type          varchar(40)              not null check (type in (
        'STAGE_QUESTION', 'NEW_RECRUITMENT', 'RECRUITMENT_DEADLINE', 'EVENT_REMINDER', 'CARD_EXCHANGE_REQUEST',
        'REVIEW_REQUEST', 'NOTICE', 'ASSIGNMENT_EVALUATED', 'MIN_HEADCOUNT', 'OCCURRENCE_CANCELLED',
        'OCCURRENCE_SKIPPED', 'TIMETABLE_MORNING', 'ACTIVITY_SPACE_APPROVAL'
        )),
    subject       varchar(200)             not null,
    message       varchar(500)             not null,
    icon_url      varchar(2048),
    thumbnail_url varchar(2048),
    activity_id   uuid,
    data          jsonb                    not null default '{}' check (jsonb_typeof(data) = 'object'),
    created_at    timestamp with time zone not null,
    read_at       timestamp with time zone
);
-- 내 알림 목록(최신순, 같은 시각이면 id 순)과 안 읽은 수(한 사람의 90일 안 알림에서 센다)
create index notifications_user_id_created_at_idx on notifications (user_id, created_at desc, id desc);
-- 하루 한 번 파기(만든 지 90일)
create index notifications_created_at_idx on notifications (created_at);

-- 사용자마다의 알림 설정. 행이 없으면 모두 켜짐이다(처음 바꿀 때 만든다). 켜고 끄는 것은 푸시만이고 알림 목록에는 늘 남는다
create table notification_settings
(
    user_id           uuid primary key references users (id) on delete cascade,
    new_recruitment   boolean not null default true,
    stage_question    boolean not null default true,
    event_in_progress boolean not null default true
);
