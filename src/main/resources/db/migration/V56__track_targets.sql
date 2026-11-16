-- 구분 모델 보완(docs/api/activity.md "구분의 방식" · "짝지은 일정" · "건너뛰는 일정", dearby-contracts product/02-states-policies.md
-- "구분과 트랙" · "트랙마다 다른 선발 과정"). 칸 하나와 표 둘을 더하기만 한다. 기존 행은 뜻이 그대로다.

-- 참가자의 항목을 정하는 방식: PICK(골라 담기: 참가자는 어느 항목에도 속하지 않고 시간표에서 골라 담는다) · APPLY(지원할 때 고름) ·
-- ASSIGN(호스트가 배정). 지금까지의 구분은 모두 지원자가 고르는 것이었으므로 기존 행은 APPLY다
alter table activity_track_groups
    add column mode varchar(20) not null default 'APPLY',
    add constraint activity_track_groups_mode_check check (mode in ('PICK', 'APPLY', 'ASSIGN'));

-- 짝지은 일정: 항목 일정(activity_schedules.track_id가 있는 행)이 그 항목 말고도 함께 골라야 하는 다른 묶음의 항목
-- ("서울 캠퍼스 · AI 과정"의 면접이면 서울 항목의 일정에 AI 항목이 여기 붙는다). 행이 없으면 지금까지처럼 그 항목 하나의 일정이다.
-- 항목을 지우면 그 짝이 떨어져 일정은 남은 항목들의 것이 된다
create table activity_schedule_also_tracks
(
    schedule_id uuid not null,
    track_id    uuid not null,
    constraint activity_schedule_also_tracks_pkey primary key (schedule_id, track_id),
    constraint activity_schedule_also_tracks_schedule_id_fkey foreign key (schedule_id) references activity_schedules (id) on delete cascade,
    constraint activity_schedule_also_tracks_track_id_fkey foreign key (track_id) references activity_tracks (id) on delete cascade
);
create index activity_schedule_also_tracks_track_id_idx on activity_schedule_also_tracks (track_id);

-- 건너뛰는 일정: 그 항목을 고르면 없어지는 기본 일정(트랙별로 단계 건너뛰기)
create table activity_track_skips
(
    track_id    uuid not null,
    schedule_id uuid not null,
    constraint activity_track_skips_pkey primary key (track_id, schedule_id),
    constraint activity_track_skips_track_id_fkey foreign key (track_id) references activity_tracks (id) on delete cascade,
    constraint activity_track_skips_schedule_id_fkey foreign key (schedule_id) references activity_schedules (id) on delete cascade
);
create index activity_track_skips_schedule_id_idx on activity_track_skips (schedule_id);
