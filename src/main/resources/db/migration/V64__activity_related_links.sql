-- 관련 활동(docs/api/activity.md "관련 활동", 계약 02 "관련 활동"): 활동마다 하나, 다른 활동(회차) 하나나 시리즈(프로그램) 하나를 가리킨다.
-- 활동 본문(PUT /v1/activities/{id})과 따로 둔다: 그 칸을 모르는 관리 화면의 고치기가 지우지 않게.
-- 고른 활동 · 가리킨 활동 · 시리즈를 지우면 연결도 함께 지워진다(가리킨 쪽이 지워지면 연결만 끊긴다).
-- eligibility는 신청 자격. 지금은 NONE(제한 없음)만 받는다(참가 중 · 수료자는 호스트 계약 뒤). 뒤에 늘릴 값은 check에 미리 둔다
create table activity_related_links
(
    activity_id        uuid        not null,
    target_activity_id uuid,
    target_program_id  uuid,
    eligibility        varchar(30) not null,
    created_by         uuid,
    created_at         timestamptz not null,
    constraint activity_related_links_pkey primary key (activity_id),
    constraint activity_related_links_activity_id_fkey foreign key (activity_id) references activities (id) on delete cascade,
    constraint activity_related_links_target_activity_id_fkey foreign key (target_activity_id) references activities (id) on delete cascade,
    constraint activity_related_links_target_program_id_fkey foreign key (target_program_id) references programs (id) on delete cascade,
    constraint activity_related_links_created_by_fkey foreign key (created_by) references users (id) on delete set null,
    constraint activity_related_links_target_check check ((target_activity_id is null) <> (target_program_id is null)),
    constraint activity_related_links_not_self_check check (target_activity_id is null or target_activity_id <> activity_id),
    constraint activity_related_links_eligibility_check
        check (eligibility in ('NONE', 'PARTICIPATING', 'COMPLETED', 'PARTICIPATING_OR_COMPLETED'))
);
create index activity_related_links_target_activity_id_idx on activity_related_links (target_activity_id);
create index activity_related_links_target_program_id_idx on activity_related_links (target_program_id);
