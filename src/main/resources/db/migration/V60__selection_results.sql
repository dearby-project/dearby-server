-- 선발 결과 발표(docs/api/participation.md "선발 결과 발표", dearby-contracts product/02-states-policies.md "결과를 알리는 방식" · "선발 단계").
-- 새 표 둘만 더한다. 기존 표와 행은 바꾸지 않는다.

-- 결과를 알리는 방식: 행이 없는 활동은 바로 알림(IMMEDIATE, 지금까지의 승인 · 거절과 같다)
create table activity_selection_settings
(
    activity_id   uuid        not null,
    result_notice varchar(20) not null,
    constraint activity_selection_settings_pkey primary key (activity_id),
    constraint activity_selection_settings_activity_id_fkey foreign key (activity_id) references activities (id) on delete cascade,
    constraint activity_selection_settings_result_notice_check check (result_notice in ('IMMEDIATE', 'BATCH'))
);

-- 신청마다 단계 하나에 호스트가 정한 결과. stage_key는 선발 단계(activity_selection_stages)의 id이고, 단계를 적지 않은 활동은 활동 id다
-- (단계가 하나). announced_at이 null이면 발표 전의 표시다. 참가 기록을 지우면(취소, 탈퇴 파기) 함께 지워진다
create table activity_stage_results
(
    user_id      uuid        not null,
    activity_id  uuid        not null,
    stage_key    uuid        not null,
    outcome      varchar(10) not null,
    marked_by    uuid,
    marked_at    timestamptz not null,
    announced_at timestamptz,
    constraint activity_stage_results_pkey primary key (user_id, activity_id, stage_key),
    constraint activity_stage_results_participation_fkey foreign key (user_id, activity_id)
        references activity_participations (user_id, activity_id) on delete cascade,
    constraint activity_stage_results_marked_by_fkey foreign key (marked_by) references users (id) on delete set null,
    constraint activity_stage_results_outcome_check check (outcome in ('PASSED', 'FAILED'))
);
create index activity_stage_results_activity_id_idx on activity_stage_results (activity_id, stage_key);

-- 알림 종류: 선발 결과(SELECTION_RESULT)
alter table notifications
    drop constraint notifications_type_check,
    add constraint notifications_type_check check (type in (
        'STAGE_QUESTION', 'NEW_RECRUITMENT', 'RECRUITMENT_DEADLINE', 'EVENT_REMINDER', 'CARD_EXCHANGE_REQUEST',
        'REVIEW_REQUEST', 'NOTICE', 'ASSIGNMENT_EVALUATED', 'MIN_HEADCOUNT', 'OCCURRENCE_CANCELLED',
        'OCCURRENCE_SKIPPED', 'TIMETABLE_MORNING', 'ACTIVITY_SPACE_APPROVAL', 'CARD_EXCHANGED', 'RECRUITMENT_OPENED',
        'SELECTION_RESULT'
        ));
