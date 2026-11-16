-- 일정그룹과 선발 단계, 구분의 방식(docs/api/activity.md "일정그룹" · "선발 단계" · "구분의 방식", dearby-contracts
-- product/02-states-policies.md "트랙마다 다른 선발 과정" · "구분과 트랙"). 일정 N:1 일정그룹 N:M 항목(트랙)이다.
-- 지금까지의 기본 일정(activity_id) · 항목 일정(track_id) · 대신하는 일정(replaces_schedule_id)을 일정그룹으로 옮기고 세 칸을 지운다.
-- 되돌릴 수 없는 변경이다(배포 스크립트가 배포 전에 운영 DB를 백업한다).

-- 참가자의 항목을 정하는 방식: PICK(골라 담기: 참가자는 어느 항목에도 속하지 않고 시간표에서 골라 담는다) · APPLY(지원할 때 고름) ·
-- ASSIGN(호스트가 배정). 지금까지의 구분은 모두 지원자가 고르는 것이었으므로 기존 행은 APPLY다
alter table activity_track_groups
    add column mode varchar(20) not null default 'APPLY',
    add constraint activity_track_groups_mode_check check (mode in ('PICK', 'APPLY', 'ASSIGN'));

-- 선발 단계: 활동에 한 번 적는 공통 과정의 순서와 이름("서류 → 코딩테스트 → 면접"). 행이 없는 활동은 지금까지처럼 선발 일정의 순서와
-- 통과 선택지로 단계를 묶는다
create table activity_selection_stages
(
    id          uuid        not null,
    activity_id uuid        not null,
    position    integer     not null,
    name        varchar(30) not null,
    constraint activity_selection_stages_pkey primary key (id),
    constraint activity_selection_stages_activity_id_fkey foreign key (activity_id) references activities (id) on delete cascade
);
create index activity_selection_stages_activity_id_idx on activity_selection_stages (activity_id, position);

-- 일정그룹: 일정의 묶음. 붙인 항목(activity_schedule_group_tracks)이 없는 그룹이 기본 일정이다. 순서(position)가 합친 일정의 순서다
create table activity_schedule_groups
(
    id          uuid    not null,
    activity_id uuid    not null,
    position    integer not null,
    constraint activity_schedule_groups_pkey primary key (id),
    constraint activity_schedule_groups_activity_id_fkey foreign key (activity_id) references activities (id) on delete cascade
);
create index activity_schedule_groups_activity_id_idx on activity_schedule_groups (activity_id, position);

-- 그룹에 붙인 항목. 서로 다른 구분의 항목은 "그리고", 같은 구분의 항목은 "또는"으로 읽는다(TrackTarget)
create table activity_schedule_group_tracks
(
    group_id uuid not null,
    track_id uuid not null,
    constraint activity_schedule_group_tracks_pkey primary key (group_id, track_id),
    constraint activity_schedule_group_tracks_group_id_fkey foreign key (group_id) references activity_schedule_groups (id) on delete cascade,
    constraint activity_schedule_group_tracks_track_id_fkey foreign key (track_id) references activity_tracks (id) on delete cascade
);
create index activity_schedule_group_tracks_track_id_idx on activity_schedule_group_tracks (track_id);

alter table activity_schedules
    add column group_id   uuid,
    add column stage_id   uuid,
    add column stage_role varchar(20);

-- 옮기기. 일정마다 들어갈 그룹(key)과 합친 순서에서의 자리(ord)를 정한다. 화면에 보이던 순서가 그대로 남게 기본 일정을 순서대로 보며
--   · 대신하는 일정이 없는 기본 일정은 이어진 것끼리 항목 없는 그룹 하나(base:n)에 넣고,
--   · 항목이 대신하던 기본 일정은 "그 구분에서 대신하지 않는 나머지 항목"을 붙인 그룹(rest:일정)으로 옮기고,
--   · 그 자리에 대신하던 항목 일정을 그 항목 하나를 붙인 그룹(rep:일정:항목)으로 잇고,
--   · 더하는 항목 일정은 맨 뒤에 그 항목 하나를 붙인 그룹(add:항목)으로 둔다.
-- 대신하는 일정이 하나도 없는 활동은 기본 그룹 하나와 항목마다의 그룹이 된다
create temporary table schedule_moves on commit drop as
with base as (
    select s.id, s.activity_id, s.position,
           exists(select 1 from activity_schedules r where r.replaces_schedule_id = s.id) as replaced
    from activity_schedules s
    where s.activity_id is not null
),
track_schedules as (
    select s.id, g.activity_id, s.position, s.track_id, s.replaces_schedule_id,
           g.position as group_position, t.position as track_position
    from activity_schedules s
             join activity_tracks t on t.id = s.track_id
             join activity_track_groups g on g.id = t.group_id
)
select b.id, b.activity_id,
       case
           when b.replaced then 'rest:' || b.id
           else 'base:' || (select count(*) from base x
                            where x.activity_id = b.activity_id and x.replaced and x.position < b.position)
           end                                   as key,
       array [0, b.position, 0, 0, 0, 0]         as ord,
       null::uuid                                as track_id,
       case when b.replaced then b.id end        as rest_of
from base b
union all
select s.id, s.activity_id,
       'rep:' || s.replaces_schedule_id || ':' || s.track_id,
       array [0, b.position, 1, s.group_position, s.track_position, s.position],
       s.track_id, null
from track_schedules s
         join base b on b.id = s.replaces_schedule_id
union all
select s.id, s.activity_id,
       'add:' || s.track_id,
       array [1, s.group_position, s.track_position, s.position, 0, 0],
       s.track_id, null
from track_schedules s
where s.replaces_schedule_id is null;

create temporary table group_moves on commit drop as
select gen_random_uuid()                                                       as id,
       activity_id, key,
       (row_number() over (partition by activity_id order by min(ord)) - 1)::int as position,
       (array_agg(track_id) filter (where track_id is not null))[1]            as track_id,
       (array_agg(rest_of) filter (where rest_of is not null))[1]              as rest_of
from schedule_moves
group by activity_id, key;

insert into activity_schedule_groups (id, activity_id, position)
select id, activity_id, position
from group_moves;

-- 항목 하나를 붙인 그룹(대신하던 일정, 더하는 일정)
insert into activity_schedule_group_tracks (group_id, track_id)
select id, track_id
from group_moves
where track_id is not null;

-- 대신당하던 기본 일정의 그룹: 그 일정을 대신하는 항목이 있는 구분마다, 그 구분에서 대신하지 않는 나머지 항목.
-- 한 구분의 모든 항목이 대신하던 기본 일정은 붙일 나머지가 없어 그 구분에서는 모두에게 남는다(그 구분을 고르지 않은 사람만 보던 일정이다)
insert into activity_schedule_group_tracks (group_id, track_id)
select gm.id, t.id
from group_moves gm
         join activity_tracks t on t.group_id in (select rt.group_id
                                                  from activity_schedules r
                                                           join activity_tracks rt on rt.id = r.track_id
                                                  where r.replaces_schedule_id = gm.rest_of)
where gm.rest_of is not null
  and not exists(select 1 from activity_schedules r where r.replaces_schedule_id = gm.rest_of and r.track_id = t.id);

update activity_schedules s
set group_id = m.group_id,
    position = m.position
from (select sm.id,
             gm.id                                                                         as group_id,
             (row_number() over (partition by sm.activity_id, sm.key order by sm.ord) - 1)::int as position
      from schedule_moves sm
               join group_moves gm on gm.activity_id = sm.activity_id and gm.key = sm.key) m
where s.id = m.id;

drop index activity_schedules_activity_id_idx;
drop index activity_schedules_track_id_idx;
drop index activity_schedules_replaces_schedule_id_idx;
alter table activity_schedules
    drop constraint activity_schedules_owner_check,
    drop constraint activity_schedules_replaces_schedule_id_fkey,
    drop constraint activity_schedules_track_id_fkey,
    drop constraint activity_schedules_activity_id_fkey,
    drop column activity_id,
    drop column track_id,
    drop column replaces_schedule_id,
    alter column group_id set not null,
    add constraint activity_schedules_group_id_fkey foreign key (group_id) references activity_schedule_groups (id) on delete cascade,
    -- 활동을 지울 때 단계와 일정이 서로 다른 연쇄 삭제로 지워지므로 커밋 때 검사한다(V25의 replaces_schedule_id와 같은 까닭)
    add constraint activity_schedules_stage_id_fkey foreign key (stage_id) references activity_selection_stages (id)
        deferrable initially deferred,
    -- 단계를 가리키는 것은 선발 일정뿐이고 단계와 역할(진행 STEP · 발표 ANNOUNCEMENT)은 함께 있다
    add constraint activity_schedules_stage_check check (
        (stage_id is null) = (stage_role is null)
            and (stage_id is null or phase = 'SELECTION')
            and (stage_role is null or stage_role in ('STEP', 'ANNOUNCEMENT')));
create index activity_schedules_group_id_idx on activity_schedules (group_id, position);
create index activity_schedules_stage_id_idx on activity_schedules (stage_id);
