-- 쉬는 날과 반복 회차 예외(docs/api/activity.md "쉬는 날과 회차 예외", 계약 02 "반복 일정" · "쉬는 날과 보강").
-- 모두 활동 본문(PUT /v1/activities/{id})과 따로 둔다: 그 칸을 모르는 관리 화면의 고치기가 지우지 않게.

-- 활동의 쉬는 날: 하루나 기간, 이름은 선택. 모든 반복 일정이 그날 회차를 내지 않는다
create table activity_holidays
(
    id          uuid        not null,
    activity_id uuid        not null,
    position    integer     not null,
    from_date   date        not null,
    to_date     date        not null,
    name        varchar(30),
    created_at  timestamptz not null,
    constraint activity_holidays_pkey primary key (id),
    constraint activity_holidays_activity_id_fkey foreign key (activity_id) references activities (id) on delete cascade,
    constraint activity_holidays_dates_check check (to_date >= from_date)
);
create index activity_holidays_activity_id_idx on activity_holidays (activity_id);

-- 반복 일정의 회차 하나 고치기 · 취소("이 일정만"). occurrence_date는 그 회차의 원래 시작 날짜. 일정을 지우면 함께 지워진다
create table activity_schedule_exceptions
(
    schedule_id     uuid             not null,
    occurrence_date date             not null,
    cancelled       boolean          not null,
    title           varchar(100),
    from_time       time,
    to_time         time,
    place_name      varchar(100),
    place_address   varchar(200),
    place_short     varchar(30),
    place_lat       double precision,
    place_lng       double precision,
    online_url      varchar(500),
    updated_by      uuid,
    updated_at      timestamptz      not null,
    constraint activity_schedule_exceptions_pkey primary key (schedule_id, occurrence_date),
    constraint activity_schedule_exceptions_schedule_id_fkey foreign key (schedule_id) references activity_schedules (id) on delete cascade,
    constraint activity_schedule_exceptions_updated_by_fkey foreign key (updated_by) references users (id) on delete set null
);

-- 보강 표시: 반복과 상관없는 일정 하나를 보강으로
create table activity_schedule_makeups
(
    schedule_id uuid        not null,
    created_at  timestamptz not null,
    constraint activity_schedule_makeups_pkey primary key (schedule_id),
    constraint activity_schedule_makeups_schedule_id_fkey foreign key (schedule_id) references activity_schedules (id) on delete cascade
);
