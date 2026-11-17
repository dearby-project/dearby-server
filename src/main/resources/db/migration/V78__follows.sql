-- 조직 · 시리즈 팔로우(docs/api/follow.md, dearby-contracts product/02-states-policies.md "팔로우", 2026-11-17).
-- 새 표 셋만 더한다. 기존 표와 알림 종류는 바꾸지 않는다(새 모집 알림은 처음부터 있던 NEW_RECRUITMENT를 쓴다).

-- 조직 팔로우: 회원과 조직마다 한 행. 조직을 지우면(합치기 포함) 함께 지워지고, 계정 행을 지우면(탈퇴 2년 뒤) 함께 지워진다.
-- 탈퇴한 계정의 행은 그 전에도 탈퇴 30일 뒤 파기 작업이 지운다
create table organization_follows
(
    user_id         uuid                     not null,
    organization_id uuid                     not null,
    created_at      timestamp with time zone not null,
    constraint organization_follows_pkey primary key (user_id, organization_id),
    constraint organization_follows_user_id_fkey foreign key (user_id) references users (id) on delete cascade,
    constraint organization_follows_organization_id_fkey foreign key (organization_id)
        references organizations (id) on delete cascade
);
-- 팔로워 수, 새 모집 알림의 받는 사람
create index organization_follows_organization_id_idx on organization_follows (organization_id);

-- 시리즈(프로그램) 팔로우: 회원과 프로그램마다 한 행. 프로그램을 지우면 함께 지워진다
create table program_follows
(
    user_id    uuid                     not null,
    program_id uuid                     not null,
    created_at timestamp with time zone not null,
    constraint program_follows_pkey primary key (user_id, program_id),
    constraint program_follows_user_id_fkey foreign key (user_id) references users (id) on delete cascade,
    constraint program_follows_program_id_fkey foreign key (program_id) references programs (id) on delete cascade
);
create index program_follows_program_id_idx on program_follows (program_id);

-- 팔로워에게 새 모집 알림을 보낸 활동: 활동마다 한 번이다. 행을 먼저 넣은 쪽만 보낸다(서버가 여럿이거나 두 번 돌아도 한 번).
-- 모집 기간을 바꿔 다시 열려도 다시 보내지 않는다. 활동을 지우면 함께 지워진다
create table follow_recruitment_notices
(
    activity_id uuid                     not null,
    notified_at timestamp with time zone not null,
    constraint follow_recruitment_notices_pkey primary key (activity_id),
    constraint follow_recruitment_notices_activity_id_fkey foreign key (activity_id)
        references activities (id) on delete cascade
);
