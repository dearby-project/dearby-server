-- 활동 1단계(fixabley/dearby-server#95, docs/api/activity.md): 프로그램에 딸린 활동(기수·회차), 활동의 일정, 선발 단계의 상태 선택지.
-- 새 테이블 셋과 programs의 칸 하나만 더한다. 기존 행은 바꾸지 않고 초기 데이터도 넣지 않는다(관리자 API로 만든다).
-- 제약 이름은 직접 적는다(저장소가 이름으로 가린다)

-- 프로그램의 공식 사이트(시안 ⑤ 맨 아래 링크, #94에서 미룬 칸). 기존 프로그램은 null이다
alter table programs
    add column website_url varchar(500);

-- 활동: 프로그램의 한 기수·회차(시안 ③·④ 활동 상세, ⑤의 활동 줄). 종류·태그·커버는 프로그램의 것을 쓴다.
-- 활동이 있는 프로그램은 지울 수 없다(program_id 외래 키, 기본 no action).
-- 날짜와 시각은 한국 시각의 달력 날짜(date)와 벽시계 시각(time) 두 칸으로 둔다. 시각을 모르면 null이다
-- (시안: 서버 데이터는 시각 없음 그대로이고 23:59·00:00으로 채우는 것은 표시 규칙).
-- 모집 중·모집 예정·지난 활동 같은 상태는 저장하지 않는다(기간과 지금 시각으로 정한다, 뒤 이슈)
create table activities
(
    id                uuid                     not null,
    program_id        uuid                     not null,
    name              varchar(100)             not null, -- "SSAFY 17기"
    -- 모집 기간. 끝만 알거나(마감만 공지) 시작만 알 수 있다
    recruit_from_date date,
    recruit_from_time time,
    recruit_to_date   date,
    recruit_to_time   time,
    -- 활동 기간
    period_from_date  date,
    period_from_time  time,
    period_to_date    date,
    period_to_time    time,
    -- 장소. place_short는 목록 행에 쓰는 짧은 꼴("서울 관악구", "온라인")이고 좌표는 지도에 쓴다.
    -- 지오코딩이 붙기 전에는(뒤 이슈) 관리자가 짧은 꼴과 좌표를 넣는다
    place_name        varchar(100),
    place_address     varchar(200),
    place_short       varchar(30),
    place_lat         double precision,
    place_lng         double precision,
    apply_url         varchar(500),                      -- 신청 링크
    official_url      varchar(500),                      -- 공식 안내
    eligibility       varchar(100)[]           not null, -- 자격 카드의 줄들(보이는 순서)
    fee               varchar(50),                       -- 참여비("무료", "30만 원")
    benefits          varchar(30)[]            not null, -- 혜택 낱말들(보이는 순서)
    created_at        timestamp with time zone not null,
    updated_at        timestamp with time zone not null,
    constraint activities_pkey primary key (id),
    constraint activities_program_id_fkey foreign key (program_id) references programs (id),
    -- 시각은 날짜가 있을 때만 있다
    constraint activities_time_check check (
        (recruit_from_time is null or recruit_from_date is not null)
            and (recruit_to_time is null or recruit_to_date is not null)
            and (period_from_time is null or period_from_date is not null)
            and (period_to_time is null or period_to_date is not null)),
    constraint activities_range_check check (recruit_to_date >= recruit_from_date and period_to_date >= period_from_date),
    -- 좌표는 둘 다 있거나 둘 다 없다
    constraint activities_place_check check (
        num_nonnulls(place_lat, place_lng) in (0, 2)
            and place_lat between -90 and 90 and place_lng between -180 and 180)
);
-- 한 프로그램 안에서 같은 이름은 하나만 둔다(대소문자만 다른 이름도 같은 이름). 프로그램별 활동 목록과
-- 프로그램을 지울 때 외래 키가 찾는 열(program_id)의 색인도 겸한다. 정렬은 programs처럼 "C"
create unique index activities_program_name_key on activities (program_id, (lower(name)) collate "C");

-- 활동의 일정(시안 ③·④의 일정 카드): 선발 과정(SELECTION)과 활동 일정(ACTIVITY).
-- id는 활동을 고쳐도 그대로다: 뒤 이슈의 내 활동 단계 기록·시간표·구분 덮어쓰기가 이 행을 가리킨다.
-- 그래서 고치기는 지우고 다시 넣지 않고 본문의 id로 그 행을 고친다. position은 보낸 순서(0부터).
-- 날짜가 정해지지 않은 일정은 날짜 대신 글자(date_label, "12월 중")를 둔다
create table activity_schedules
(
    id          uuid         not null,
    activity_id uuid         not null,
    position    integer      not null,
    phase       varchar(20)  not null,
    title       varchar(100) not null,
    from_date   date,
    from_time   time,
    to_date     date,
    to_time     time,
    date_label  varchar(30),
    constraint activity_schedules_pkey primary key (id),
    constraint activity_schedules_activity_id_fkey foreign key (activity_id) references activities (id) on delete cascade,
    constraint activity_schedules_phase_check check (phase in ('SELECTION', 'ACTIVITY')),
    -- 날짜와 글자 날짜 가운데 하나만 있다. 끝은 시작이 있을 때만, 시각은 날짜가 있을 때만 있다.
    -- 끝이 있으면 시작과 끝의 시각은 둘 다 있거나 둘 다 없다(하루 종일이거나 시각이 있는 일정)
    constraint activity_schedules_date_check check (
        num_nonnulls(from_date, date_label) = 1
            and (to_date is null or from_date is not null)
            and (from_time is null or from_date is not null)
            and (to_time is null or to_date is not null)
            and (to_date is null or (from_time is null) = (to_time is null))
            and to_date >= from_date)
);
create index activity_schedules_activity_id_idx on activity_schedules (activity_id, position);

-- 선발 단계의 상태 선택지(시안 ㉖): 종류(PASSED·FAILED·OTHER)와 관리자가 정하는 표시 이름("통과", "예비 합격").
-- id는 활동을 고쳐도 그대로다(뒤 이슈의 내 활동 단계 기록이 가리킨다). 한 단계에 PASSED·FAILED는 하나씩까지인데
-- 이 규칙은 도메인(Schedule)이 본다: 행을 그대로 두고 종류를 맞바꾸는 고치기가 유일 색인에 걸리지 않게 색인은 두지 않는다
create table activity_schedule_status_options
(
    id          uuid        not null,
    schedule_id uuid        not null,
    position    integer     not null,
    kind        varchar(20) not null,
    label       varchar(20) not null,
    constraint activity_schedule_status_options_pkey primary key (id),
    constraint activity_schedule_status_options_schedule_id_fkey foreign key (schedule_id)
        references activity_schedules (id) on delete cascade,
    constraint activity_schedule_status_options_kind_check check (kind in ('PASSED', 'FAILED', 'OTHER'))
);
create index activity_schedule_status_options_schedule_id_idx on activity_schedule_status_options (schedule_id, position);
