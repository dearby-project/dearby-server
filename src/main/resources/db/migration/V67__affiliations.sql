-- 소속 인증과 활동 등록, 동아리 등록 요청(docs/api/affiliation.md, 계약 02 "조직"의 "소속" · "활동 등록" · "동아리").

-- 기관 이메일로 인증한 소속: 회원과 최하위 조직마다 하나. 1년마다 다시 인증한다(expires_at이 지나면 소속이 아니다).
-- 주소는 두지 않고 도메인만 둔다. 계정 · 조직을 지우면 함께 지워진다
create table organization_affiliations
(
    id              uuid         not null,
    user_id         uuid         not null,
    organization_id uuid         not null,
    email_domain    varchar(253) not null,
    verified_at     timestamptz  not null,
    expires_at      timestamptz  not null,
    created_at      timestamptz  not null,
    constraint organization_affiliations_pkey primary key (id),
    constraint organization_affiliations_user_organization_key unique (user_id, organization_id),
    constraint organization_affiliations_user_id_fkey foreign key (user_id) references users (id) on delete cascade,
    constraint organization_affiliations_organization_id_fkey foreign key (organization_id) references organizations (id) on delete cascade
);
create index organization_affiliations_organization_id_idx on organization_affiliations (organization_id);

-- 사용자가 연 프로그램을 소속된 조직에 등록("소속 회원이 연 활동"). 프로그램마다 하나. 조직을 지우면 등록만 지워진다
create table program_registrations
(
    program_id      uuid        not null,
    organization_id uuid        not null,
    registered_by   uuid,
    registered_at   timestamptz not null,
    constraint program_registrations_pkey primary key (program_id),
    constraint program_registrations_program_id_fkey foreign key (program_id) references programs (id) on delete cascade,
    constraint program_registrations_organization_id_fkey foreign key (organization_id) references organizations (id) on delete cascade,
    constraint program_registrations_registered_by_fkey foreign key (registered_by) references users (id) on delete set null
);
create index program_registrations_organization_id_idx on program_registrations (organization_id);

-- 동아리 등록 요청: 회원이 요청하고 운영자가 확인해 동아리(kind CLUB) 조직을 만든다
create table club_requests
(
    id                     uuid          not null,
    user_id                uuid          not null,
    name                   varchar(100)  not null,
    description            varchar(1000),
    official_url           varchar(500)  not null,
    parent_organization_id uuid,
    status                 varchar(20)   not null,
    organization_id        uuid,
    reason                 varchar(500),
    decided_by             uuid,
    decided_at             timestamptz,
    created_at             timestamptz   not null,
    constraint club_requests_pkey primary key (id),
    constraint club_requests_user_id_fkey foreign key (user_id) references users (id) on delete cascade,
    constraint club_requests_parent_organization_id_fkey foreign key (parent_organization_id) references organizations (id) on delete set null,
    constraint club_requests_organization_id_fkey foreign key (organization_id) references organizations (id) on delete set null,
    constraint club_requests_decided_by_fkey foreign key (decided_by) references users (id) on delete set null,
    constraint club_requests_status_check check (status in ('PENDING', 'APPROVED', 'REJECTED'))
);
create index club_requests_user_id_idx on club_requests (user_id);
create index club_requests_status_idx on club_requests (status, created_at);
