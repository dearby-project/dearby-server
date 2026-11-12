-- 일정의 장소 · 온라인 링크와 반복 · 건너뛸 날(fixabley/dearby-server#118, docs/api/activity.md "일정" · "반복").
-- 장소는 활동의 장소(activities.place_*)와 같은 칸, online_url은 활동 링크와 같은 https 주소다.
-- 칸마다 RFC 5545 RRULE의 한 부분에 옮겨진다: repeat_frequency FREQ, repeat_interval INTERVAL, repeat_weekdays BYDAY(요일),
-- repeat_month_day BYMONTHDAY, repeat_nth · repeat_nth_weekday BYDAY(서수, 마지막 주는 -1), repeat_month BYMONTH,
-- repeat_until UNTIL(날짜), repeat_count COUNT. skip_dates는 EXDATE의 날짜 부분이다(하루 전체를 쉰다).
-- 문자열로 두지 않은 것은 UNTIL · EXDATE의 값 종류가 시작의 시각 유무에 매여서다(피드가 시작에 맞춰 만든다).
-- 반복은 날짜가 정해진 활동 일정에만 있다. 칸 사이의 나머지 규칙(빈도별로 둘 수 있는 칸, 시작 날짜가 첫 회차)은 도메인(Repeat)이 본다.
-- 기존 행은 반복이 없는 일정으로 남는다
alter table activity_schedules
    add column place_name         varchar(100),
    add column place_address      varchar(200),
    add column place_short        varchar(30),
    add column place_lat          double precision,
    add column place_lng          double precision,
    add column online_url         varchar(500),
    add column repeat_frequency   varchar(10),
    add column repeat_interval    integer,
    add column repeat_weekdays    varchar(10)[] not null default '{}',
    add column repeat_month_day   integer,
    add column repeat_nth         integer,
    add column repeat_nth_weekday varchar(10),
    add column repeat_month       integer,
    add column repeat_until       date,
    add column repeat_count       integer,
    add column skip_dates         date[]        not null default '{}',
    add constraint activity_schedules_place_check check (
        num_nonnulls(place_lat, place_lng) in (0, 2)
            and place_lat between -90 and 90 and place_lng between -180 and 180),
    add constraint activity_schedules_repeat_check check (
        repeat_frequency in ('DAILY', 'WEEKLY', 'MONTHLY', 'YEARLY')
            and from_date is not null
            and phase = 'ACTIVITY'
            and repeat_interval is not null
            and num_nonnulls(repeat_until, repeat_count) <= 1
            or repeat_frequency is null
            and num_nonnulls(repeat_interval, repeat_month_day, repeat_nth, repeat_nth_weekday, repeat_month,
                             repeat_until, repeat_count) = 0
            and cardinality(repeat_weekdays) = 0
            and cardinality(skip_dates) = 0);
