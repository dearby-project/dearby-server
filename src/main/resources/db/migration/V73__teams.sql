-- 팀(dearby-contracts 01 "### 팀", 02 "## 팀", docs/api/team.md). 새 표만 더하고 알림 종류 check에 값을 더한다(이전 서버는 이 표를 모른다).
-- 활동의 팀 설정: 지원 방식, 팀 인원의 최소 · 최대, 활동 안 팀 꾸리기와 그 기간(비우면 활동 기간). 행이 없으면 개인 지원만이고 활동 안 팀 꾸리기는 꺼짐
create table activity_team_settings
(
    activity_id        uuid primary key references activities (id) on delete cascade,
    apply_mode         varchar(20)              not null check (apply_mode in ('INDIVIDUAL', 'TEAM', 'EITHER')),
    min_members        integer,
    max_members        integer,
    in_activity        boolean                  not null default false,
    formation_from_date date,
    formation_from_time time,
    formation_to_date   date,
    formation_to_time   time,
    updated_by         uuid references users (id) on delete set null,
    updated_at         timestamp with time zone not null,
    check ((min_members is null) = (max_members is null)),
    check (min_members is null or (min_members between 1 and 50 and max_members between min_members and 50)),
    check ((apply_mode = 'INDIVIDUAL' and not in_activity) or min_members is not null),
    check (formation_from_time is null or formation_from_date is not null),
    check (formation_to_time is null or formation_to_date is not null)
);

-- 팀: 활동 하나에 대해 꾸린다. origin은 지원 전에 참가자가(PRE_APPLY), 활동 안에서 참가자가(IN_ACTIVITY), 호스트가(HOST) 꾸린 것.
-- 팀장이 없을 수 있다(호스트가 나눈 팀). applied_at은 지원 전 팀이 팀으로 지원한 시각
create table teams
(
    id          uuid primary key,
    activity_id uuid                     not null references activities (id) on delete cascade,
    name        varchar(30)              not null,
    intro       varchar(300),
    leader_id   uuid references users (id) on delete set null,
    origin      varchar(20)              not null check (origin in ('PRE_APPLY', 'IN_ACTIVITY', 'HOST')),
    applied_at  timestamp with time zone,
    created_at  timestamp with time zone not null,
    updated_at  timestamp with time zone not null,
    unique (id, activity_id),
    check (applied_at is null or origin = 'PRE_APPLY')
);

create index teams_activity_id_idx on teams (activity_id);

-- 팀원(수락한 사람). 한 회원은 한 활동에서 팀 하나에만(activity_id, user_id 유일). activity_id는 팀의 활동과 같다(복합 외래 키)
create table team_members
(
    team_id     uuid                     not null,
    activity_id uuid                     not null,
    user_id     uuid                     not null references users (id) on delete cascade,
    joined_at   timestamp with time zone not null,
    primary key (team_id, user_id),
    unique (activity_id, user_id),
    foreign key (team_id, activity_id) references teams (id, activity_id) on delete cascade
);

-- 초대(팀장 → 회원)와 합류 요청(회원 → 팀). user_id는 팀원이 될 사람, sender_id는 보낸 사람. 메시지 · 답은 한 번씩(300자)
create table team_invitations
(
    id          uuid primary key,
    team_id     uuid                     not null,
    activity_id uuid                     not null,
    kind        varchar(20)              not null check (kind in ('INVITE', 'JOIN_REQUEST')),
    user_id     uuid                     not null references users (id) on delete cascade,
    sender_id   uuid references users (id) on delete set null,
    message     varchar(300),
    reply       varchar(300),
    status      varchar(20)              not null check (status in ('PENDING', 'ACCEPTED', 'DECLINED', 'CANCELLED')),
    created_at  timestamp with time zone not null,
    answered_at timestamp with time zone,
    foreign key (team_id, activity_id) references teams (id, activity_id) on delete cascade,
    check ((status = 'PENDING') = (answered_at is null))
);

-- 같은 팀과 같은 사람 사이의 기다리는 초대 · 요청은 하나
create unique index team_invitations_pending_key on team_invitations (team_id, user_id) where status = 'PENDING';
create index team_invitations_user_idx on team_invitations (user_id) where status = 'PENDING';
create index team_invitations_sender_idx on team_invitations (sender_id) where status = 'PENDING';

-- 알림 종류: 팀 초대 · 합류 요청 · 호스트 배정 · 최소 인원 미달(docs/api/team.md "알림")
alter table notifications
    drop constraint notifications_type_check,
    add constraint notifications_type_check check (type in (
        'STAGE_QUESTION', 'NEW_RECRUITMENT', 'RECRUITMENT_DEADLINE', 'EVENT_REMINDER', 'CARD_EXCHANGE_REQUEST',
        'REVIEW_REQUEST', 'NOTICE', 'ASSIGNMENT_EVALUATED', 'MIN_HEADCOUNT', 'OCCURRENCE_CANCELLED',
        'OCCURRENCE_SKIPPED', 'TIMETABLE_MORNING', 'ACTIVITY_SPACE_APPROVAL', 'CARD_EXCHANGED', 'RECRUITMENT_OPENED',
        'SELECTION_RESULT', 'ASSIGNMENT_POSTED', 'ASSIGNMENT_DUE', 'CLUB_REQUEST_RESULT',
        'TEAM_INVITED', 'TEAM_JOIN_REQUESTED', 'TEAM_ASSIGNED', 'TEAM_BELOW_MIN'
        ));
