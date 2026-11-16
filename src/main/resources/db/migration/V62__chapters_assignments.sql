-- 챕터와 과제(docs/api/assignment.md, dearby-contracts product/02-states-policies.md "챕터와 과제", 01-domain "과제").
-- 새 표만 더한다. 기존 표와 행은 바꾸지 않는다(알림 종류 check만 다시 만든다).

-- 챕터: 프로그램의 일정과 과제를 묶는 단위. 순서(position)가 목록의 순서다
create table activity_chapters
(
    id          uuid        not null,
    activity_id uuid        not null,
    position    integer     not null,
    name        varchar(50) not null,
    created_at  timestamptz not null,
    constraint activity_chapters_pkey primary key (id),
    constraint activity_chapters_activity_id_fkey foreign key (activity_id) references activities (id) on delete cascade
);
create index activity_chapters_activity_id_idx on activity_chapters (activity_id, position);

-- 챕터에 속한 일정. 일정은 챕터 하나에만 속한다(기본 키). 챕터나 일정을 지우면 함께 지워진다(일정은 챕터 없이 남는다)
create table activity_chapter_schedules
(
    schedule_id uuid not null,
    chapter_id  uuid not null,
    constraint activity_chapter_schedules_pkey primary key (schedule_id),
    constraint activity_chapter_schedules_schedule_id_fkey foreign key (schedule_id) references activity_schedules (id) on delete cascade,
    constraint activity_chapter_schedules_chapter_id_fkey foreign key (chapter_id) references activity_chapters (id) on delete cascade
);
create index activity_chapter_schedules_chapter_id_idx on activity_chapter_schedules (chapter_id);

-- 과제. 마감 · 낼 수 있기 시작하는 때는 활동의 다른 날짜처럼 서울의 날짜와 (알면) 시각이다. reminded_at은 마감 24시간 전 알림을 보낸 때
-- (마감을 바꾸면 비운다). 챕터를 지우면 챕터 없이 남는다
create table activity_assignments
(
    id            uuid          not null,
    activity_id   uuid          not null,
    chapter_id    uuid,
    title         varchar(100)  not null,
    description   varchar(5000),
    how_to_submit varchar(500),
    opens_date    date,
    opens_time    time,
    due_date      date          not null,
    due_time      time,
    accept_late   boolean       not null,
    reminded_at   timestamptz,
    created_at    timestamptz   not null,
    updated_at    timestamptz   not null,
    constraint activity_assignments_pkey primary key (id),
    constraint activity_assignments_activity_id_fkey foreign key (activity_id) references activities (id) on delete cascade,
    constraint activity_assignments_chapter_id_fkey foreign key (chapter_id) references activity_chapters (id) on delete set null,
    constraint activity_assignments_opens_check check (opens_time is null or opens_date is not null)
);
create index activity_assignments_activity_id_idx on activity_assignments (activity_id, due_date);
create index activity_assignments_reminder_idx on activity_assignments (due_date) where reminded_at is null;

-- 과제의 대상 트랙(일정그룹과 같은 읽는 법). 트랙을 지우면 그 행만 지워진다
create table activity_assignment_tracks
(
    assignment_id uuid not null,
    track_id      uuid not null,
    constraint activity_assignment_tracks_pkey primary key (assignment_id, track_id),
    constraint activity_assignment_tracks_assignment_id_fkey foreign key (assignment_id) references activity_assignments (id) on delete cascade,
    constraint activity_assignment_tracks_track_id_fkey foreign key (track_id) references activity_tracks (id) on delete cascade
);
create index activity_assignment_tracks_track_id_idx on activity_assignment_tracks (track_id);

-- 낸 것: 참가자마다 과제 하나에 하나(마지막에 낸 것). 과제를 지우거나 참가 기록을 지우면(취소, 탈퇴 파기) 함께 지워진다
create table activity_assignment_submissions
(
    assignment_id uuid           not null,
    user_id       uuid           not null,
    activity_id   uuid           not null,
    links         varchar(500)[] not null default '{}',
    memo          varchar(500),
    submitted_at  timestamptz    not null,
    late          boolean        not null,
    constraint activity_assignment_submissions_pkey primary key (assignment_id, user_id),
    constraint activity_assignment_submissions_assignment_id_fkey foreign key (assignment_id) references activity_assignments (id) on delete cascade,
    constraint activity_assignment_submissions_participation_fkey foreign key (user_id, activity_id)
        references activity_participations (user_id, activity_id) on delete cascade
);
create index activity_assignment_submissions_user_idx on activity_assignment_submissions (user_id, activity_id);

-- 알림 종류: 과제가 생기거나 마감이 바뀜(ASSIGNMENT_POSTED), 마감 24시간 전(ASSIGNMENT_DUE)
alter table notifications
    drop constraint notifications_type_check,
    add constraint notifications_type_check check (type in (
        'STAGE_QUESTION', 'NEW_RECRUITMENT', 'RECRUITMENT_DEADLINE', 'EVENT_REMINDER', 'CARD_EXCHANGE_REQUEST',
        'REVIEW_REQUEST', 'NOTICE', 'ASSIGNMENT_EVALUATED', 'MIN_HEADCOUNT', 'OCCURRENCE_CANCELLED',
        'OCCURRENCE_SKIPPED', 'TIMETABLE_MORNING', 'ACTIVITY_SPACE_APPROVAL', 'CARD_EXCHANGED', 'RECRUITMENT_OPENED',
        'SELECTION_RESULT', 'ASSIGNMENT_POSTED', 'ASSIGNMENT_DUE'
        ));
