-- 참가 기록(fixabley/dearby-server#104, docs/api/participation.md): 사용자와 활동의 관계 하나. 담은 방식(지원함·찜·캘린더에만),
-- 고른 구분 항목, 선발 단계마다 사용자가 스스로 남긴 결과. 새 테이블 셋만 더하고 기존 테이블과 행은 바꾸지 않는다.
-- 화면 상태(선발 중·대기 중·참여 중·끝남), 참가자인지, 끝난 활동은 저장하지 않는다(기록과 날짜, 지금 시각으로 정한다).
-- 참여 확정은 사용자가 남긴 단계 결과에서 나오는 것이고 주최 측 확인이 아니다.
-- 제약 이름은 직접 적는다(저장소가 이름으로 가린다)

-- 참가 기록: 사용자와 활동마다 하나. save_type은 하나만이다(지원함 APPLIED, 찜 BOOKMARKED, 캘린더에만 CALENDAR_ONLY).
-- 계정 행을 지우면(탈퇴 2년 뒤) 함께 지워지고, 탈퇴 30일 뒤에는 하루 한 번 작업이 지운다(docs/api/auth.md "보관과 파기").
-- 참가 기록이 있는 활동은 지울 수 없다(activity_id 외래 키, 기본 no action): 참여 이력이 조용히 사라지지 않게 한다
create table activity_participations
(
    user_id     uuid                     not null,
    activity_id uuid                     not null,
    save_type   varchar(20)              not null,
    created_at  timestamp with time zone not null, -- 처음 담은 시각
    updated_at  timestamp with time zone not null,
    constraint activity_participations_pkey primary key (user_id, activity_id),
    constraint activity_participations_user_id_fkey foreign key (user_id) references users (id) on delete cascade,
    constraint activity_participations_activity_id_fkey foreign key (activity_id) references activities (id),
    constraint activity_participations_save_type_check check (save_type in ('APPLIED', 'BOOKMARKED', 'CALENDAR_ONLY'))
);
-- 활동을 지울 때 외래 키가 참가 기록을 찾는 열
create index activity_participations_activity_id_idx on activity_participations (activity_id);

-- 고른 구분 항목(trackIds): 묶음마다 하나까지이고 그 활동의 항목이어야 한다(서비스가 활동 행을 잠그고 본다).
-- 참가 기록을 지우면 함께 지워지고, 관리자가 항목을 지우면 그 선택만 지워진다(그 묶음은 고르지 않은 것이 된다)
create table activity_participation_tracks
(
    user_id     uuid not null,
    activity_id uuid not null,
    track_id    uuid not null,
    constraint activity_participation_tracks_pkey primary key (user_id, track_id),
    constraint activity_participation_tracks_participation_fkey foreign key (user_id, activity_id)
        references activity_participations (user_id, activity_id) on delete cascade,
    constraint activity_participation_tracks_track_id_fkey foreign key (track_id)
        references activity_tracks (id) on delete cascade
);
create index activity_participation_tracks_participation_idx on activity_participation_tracks (user_id, activity_id);
-- 항목을 지울 때 외래 키가 찾는 열
create index activity_participation_tracks_track_id_idx on activity_participation_tracks (track_id);

-- 단계 기록: 선발 단계(일정)마다 사용자가 스스로 남긴 결과(그 일정의 상태 선택지 하나). 주최 측 확인이 아니다. 기록이 없으면 대기다.
-- 일정은 기본 일정과 항목 일정이 같은 표라 외래 키 하나로 가리킨다. 지금 고른 구분의 해석 결과에 없는 일정의 기록도 지우지 않고 둔다
-- (조회가 뺀다). 참가 기록을 지우면 함께 지워진다.
-- 고른 사람이 있는 일정·선택지는 지울 수 없다(2026-11-11 사용자 결정): 두 외래 키는 기본(no action)이라 일정·선택지 행을 지우는
-- 문장이 끝날 때 막힌다. 일정을 지우면 V23의 외래 키가 그 선택지를 함께 지우려 하므로 어느 쪽이든 같은 문장에서 걸린다.
-- 활동 고치기는 서비스가 먼저 보고 409(SCHEDULE_IN_USE·STATUS_OPTION_IN_USE)로 막고 이 외래 키는 마지막 방어다.
-- 선택지의 종류를 바꾸는 것도 서비스가 막는다(행은 그대로라 외래 키로는 못 막는다). 활동 지우기는 참가 기록의 외래 키가 먼저 막는다
create table activity_participation_stage_records
(
    user_id          uuid                     not null,
    activity_id      uuid                     not null,
    schedule_id      uuid                     not null,
    status_option_id uuid                     not null,
    recorded_at      timestamp with time zone not null,
    constraint activity_participation_stage_records_pkey primary key (user_id, schedule_id),
    constraint activity_participation_stage_records_participation_fkey foreign key (user_id, activity_id)
        references activity_participations (user_id, activity_id) on delete cascade,
    constraint activity_participation_stage_records_schedule_id_fkey foreign key (schedule_id)
        references activity_schedules (id),
    constraint activity_participation_stage_records_status_option_id_fkey foreign key (status_option_id)
        references activity_schedule_status_options (id)
);
create index activity_participation_stage_records_participation_idx
    on activity_participation_stage_records (user_id, activity_id);
-- 일정·선택지를 지울 때 외래 키가 찾는 열
create index activity_participation_stage_records_schedule_id_idx on activity_participation_stage_records (schedule_id);
create index activity_participation_stage_records_status_option_id_idx
    on activity_participation_stage_records (status_option_id);
