-- 활동 구분(fixabley/dearby-server#96, docs/api/activity.md "구분"): 활동 안에서 지원자가 묶음마다 하나씩 고르는 갈래
-- (SSAFY의 캠퍼스·트랙, 카카오테크의 트랙)와 항목별 덮어쓰기. 새 테이블 둘과 activity_schedules의 칸 둘을 더한다.
-- 기존 행의 값은 바꾸지 않는다. activity_schedules.activity_id의 not null만 풀고(항목 일정은 활동이 아니라 항목에 딸린다)
-- 기존 행은 모두 activity_id가 있어 새 check를 그대로 지난다. 제약 이름은 직접 적는다(저장소가 이름으로 가린다)

-- 구분 묶음(시안 ③·③-c·③-e). label은 묶음의 종류, name은 화면에 보이는 이름("캠퍼스", "트랙"), icon은 앱에 내장된 아이콘 키다.
-- 활동마다 0개 이상이고 보낸 순서(position, 0부터)가 해석의 순서다(같은 칸을 덮어쓰면 뒤 묶음이 이긴다)
create table activity_track_groups
(
    id          uuid        not null,
    activity_id uuid        not null,
    position    integer     not null,
    label       varchar(20) not null,
    name        varchar(20) not null,
    icon        varchar(20),
    constraint activity_track_groups_pkey primary key (id),
    constraint activity_track_groups_activity_id_fkey foreign key (activity_id) references activities (id) on delete cascade,
    constraint activity_track_groups_label_check check (label in ('TRACK', 'FIELD', 'JOB_FAMILY', 'REGION', 'CUSTOM')),
    constraint activity_track_groups_icon_check check (icon in ('FORK', 'LAYERS', 'BRIEFCASE', 'PIN', 'SCHOOL', 'BOOK'))
);
create index activity_track_groups_activity_id_idx on activity_track_groups (activity_id, position);

-- 구분 항목(시안 ③-f·③-g). 덮어쓰기 칸이 null이면 그 칸은 활동의 기본값을 따른다(덮어쓰지 않음).
-- 장소는 다섯 칸 가운데 하나라도 있으면, 활동 기간은 날짜 둘 가운데 하나라도 있으면 덮어쓴 것이다.
-- 덮어쓴 목록은 비어 있지 않다(빈 덮어쓰기는 저장할 때 null로 맞춘다). 항목의 일정은 activity_schedules의 track_id로 딸린다.
-- id는 활동을 고쳐도 그대로다(뒤 이슈의 내 활동 기록 trackIds가 가리킨다)
create table activity_tracks
(
    id               uuid         not null,
    group_id         uuid         not null,
    position         integer      not null,
    name             varchar(30)  not null,
    place_name       varchar(100),
    place_address    varchar(200),
    place_short      varchar(30),
    place_lat        double precision,
    place_lng        double precision,
    eligibility      varchar(100)[],
    fee              varchar(50),
    benefits         varchar(30)[],
    period_from_date date,
    period_from_time time,
    period_to_date   date,
    period_to_time   time,
    constraint activity_tracks_pkey primary key (id),
    constraint activity_tracks_group_id_fkey foreign key (group_id) references activity_track_groups (id) on delete cascade,
    constraint activity_tracks_time_check check (
        (period_from_time is null or period_from_date is not null)
            and (period_to_time is null or period_to_date is not null)),
    constraint activity_tracks_range_check check (period_to_date >= period_from_date),
    constraint activity_tracks_place_check check (
        num_nonnulls(place_lat, place_lng) in (0, 2)
            and place_lat between -90 and 90 and place_lng between -180 and 180),
    constraint activity_tracks_list_check check (cardinality(eligibility) > 0 and cardinality(benefits) > 0)
);
create index activity_tracks_group_id_idx on activity_tracks (group_id, position);

-- 항목의 일정: 기본 일정과 같은 표에 두고 활동 대신 항목(track_id)을 가리킨다. 뒤 이슈의 단계 기록·상태 선택지 기록이 표 하나를
-- 외래 키로 가리키게 하려는 것이다. 이전 서버(V24까지)는 activity_id로만 읽고 지우므로 항목 일정을 보지도 지우지도 않는다.
-- replaces_schedule_id는 그 항목을 고르면 이 일정이 대신하는 기본 일정이다(null이면 기본 일정에 더해지는 일정).
-- 대신하는 일정이 남은 기본 일정은 지울 수 없다. 검사는 커밋 때 한다(deferrable initially deferred): 활동 지우기는 기본 일정과
-- 항목 일정을 서로 다른 연쇄 삭제로 지우는데, 즉시 검사하면 기본 일정이 먼저 지워지는 순간 걸린다(no action으로 확인함)
alter table activity_schedules
    alter column activity_id drop not null,
    add column track_id uuid,
    add column replaces_schedule_id uuid,
    add constraint activity_schedules_track_id_fkey foreign key (track_id) references activity_tracks (id) on delete cascade,
    add constraint activity_schedules_replaces_schedule_id_fkey foreign key (replaces_schedule_id)
        references activity_schedules (id) deferrable initially deferred,
    -- 기본 일정(활동에 딸림)이거나 항목 일정(항목에 딸림) 가운데 하나다. 대신하기는 항목 일정만 한다
    add constraint activity_schedules_owner_check check (
        num_nonnulls(activity_id, track_id) = 1 and (replaces_schedule_id is null or track_id is not null));
create index activity_schedules_track_id_idx on activity_schedules (track_id, position);
-- 기본 일정을 지울 때 외래 키가 대신하는 일정을 찾는 열
create index activity_schedules_replaces_schedule_id_idx on activity_schedules (replaces_schedule_id);
