-- 시간표(docs/api/timetable.md, dearby-contracts product/02-states-policies.md "일정과 시간표", #109). 새 표 넷만 더한다.
-- 기존 행은 바꾸지 않는다. 네 표는 timetable이 쓴다.

-- 활동의 시간표 설정: 호스트가 고른 기본 보기(격자 · 목록). 행이 없으면 목록이다
create table activity_timetables
(
    activity_id uuid                     not null,
    view        varchar(10)              not null,
    updated_at  timestamp with time zone not null,
    constraint activity_timetables_pkey primary key (activity_id),
    constraint activity_timetables_activity_id_fkey foreign key (activity_id) references activities (id) on delete cascade,
    constraint activity_timetables_view_check check (view in ('GRID', 'LIST'))
);

-- 시간표 항목: 전체 시간 안을 나눈 한 칸(기조연설, 트랙별 발표, 점심).
--   schedule_id: 그 항목이 든 일정. null이면 활동(이벤트)의 전체 시간에 바로 딸린 항목이다. 일정을 지우면 함께 지워진다.
--     반복 일정이면 이 항목들이 묶음의 시간표이고 모든 회차에 똑같이 적용된다
--   start_day · start_time · end_day · end_time: 그 일정(활동)의 시작 날짜에서 며칠째(0부터)와 시각. 날짜를 직접 두지 않아
--     일정의 날짜가 바뀌거나 반복되어도 그대로 따라간다. 자정을 넘기는 항목은 end_day가 start_day보다 크다
--   kind: ITEM(일반 항목) · BREAK(쉬는 시간: 제목과 시각만)
--   speakers · parts: 발표자와 파트의 목록(JSON 배열). 글자로만 적는 값이라 표를 나누지 않았다
create table timetable_items
(
    id            uuid                     not null,
    activity_id   uuid                     not null,
    schedule_id   uuid,
    position      integer                  not null,
    kind          varchar(10)              not null,
    title         varchar(100)             not null,
    description   varchar(2000),
    start_day     integer                  not null,
    start_time    time                     not null,
    end_day       integer                  not null,
    end_time      time                     not null,
    place_name    varchar(100),
    place_address varchar(200),
    place_lat     double precision,
    place_lng     double precision,
    online_url    varchar(500),
    label         varchar(30),
    audience      varchar(200),
    source_url    varchar(500),
    tags          varchar(20)[]            not null default '{}',
    speakers      jsonb                    not null default '[]',
    parts         jsonb                    not null default '[]',
    created_at    timestamp with time zone not null,
    updated_at    timestamp with time zone not null,
    constraint timetable_items_pkey primary key (id),
    constraint timetable_items_activity_id_fkey foreign key (activity_id) references activities (id) on delete cascade,
    constraint timetable_items_schedule_id_fkey foreign key (schedule_id) references activity_schedules (id) on delete cascade,
    constraint timetable_items_kind_check check (kind in ('ITEM', 'BREAK'))
);
create index timetable_items_activity_id_idx on timetable_items (activity_id, position);
create index timetable_items_schedule_id_idx on timetable_items (schedule_id);

-- 항목의 대상 항목. 행이 없으면 공통 항목이다. 읽는 법은 일정그룹과 같다(서로 다른 구분은 "그리고", 같은 구분은 "또는").
-- 구분 항목을 지우면 그 대상이 떨어진다
create table timetable_item_tracks
(
    item_id  uuid not null,
    track_id uuid not null,
    constraint timetable_item_tracks_pkey primary key (item_id, track_id),
    constraint timetable_item_tracks_item_id_fkey foreign key (item_id) references timetable_items (id) on delete cascade,
    constraint timetable_item_tracks_track_id_fkey foreign key (track_id) references activity_tracks (id) on delete cascade
);
create index timetable_item_tracks_track_id_idx on timetable_item_tracks (track_id);

-- 담은 항목: 확정된 참가자가 내 시간표에 넣으려고 고른 항목. 신청이 아니고 정원도 없다. 항목이나 계정 행을 지우면 함께 지워진다
create table timetable_item_picks
(
    user_id    uuid                     not null,
    item_id    uuid                     not null,
    created_at timestamp with time zone not null,
    constraint timetable_item_picks_pkey primary key (user_id, item_id),
    constraint timetable_item_picks_user_id_fkey foreign key (user_id) references users (id) on delete cascade,
    constraint timetable_item_picks_item_id_fkey foreign key (item_id) references timetable_items (id) on delete cascade
);
create index timetable_item_picks_item_id_idx on timetable_item_picks (item_id);
