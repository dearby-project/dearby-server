-- 모집 마감 임박 · 시작 하루 전 알림(docs/api/notification.md "모집 마감 · 시작 알림"). 보낸 알림의 기록만 둔다(한 번만 보내기).
-- key는 그 알림이 가리키는 시각(마감 · 시작을 바꾸면 새 시각으로 다시 보낸다). 계정이나 활동을 지우면 함께 지워진다
create table activity_reminders
(
    user_id     uuid        not null,
    activity_id uuid        not null,
    kind        varchar(30) not null,
    key         varchar(20) not null,
    sent_at     timestamptz not null,
    constraint activity_reminders_pkey primary key (user_id, activity_id, kind, key),
    constraint activity_reminders_user_id_fkey foreign key (user_id) references users (id) on delete cascade,
    constraint activity_reminders_activity_id_fkey foreign key (activity_id) references activities (id) on delete cascade,
    constraint activity_reminders_kind_check check (kind in ('RECRUITMENT_DEADLINE', 'EVENT_REMINDER'))
);
create index activity_reminders_activity_id_idx on activity_reminders (activity_id);
