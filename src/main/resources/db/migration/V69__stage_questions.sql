-- 선발 결과 묻기 알림(STAGE_QUESTION, docs/api/notification.md "선발 결과 묻기", #112). 보낸 묻기의 기록만 둔다(한 번만 보내기).
-- round 1은 발표 시각이 지났을 때, 2는 그 하루 뒤 아직 결과를 남기지 않았을 때 한 번 더(그 뒤로는 묻지 않는다).
-- 계정이나 일정을 지우면 함께 지워진다
create table stage_questions
(
    user_id     uuid        not null,
    schedule_id uuid        not null,
    round       smallint    not null,
    sent_at     timestamptz not null,
    constraint stage_questions_pkey primary key (user_id, schedule_id, round),
    constraint stage_questions_user_id_fkey foreign key (user_id) references users (id) on delete cascade,
    constraint stage_questions_schedule_id_fkey foreign key (schedule_id) references activity_schedules (id) on delete cascade,
    constraint stage_questions_round_check check (round in (1, 2))
);
create index stage_questions_schedule_id_idx on stage_questions (schedule_id);
