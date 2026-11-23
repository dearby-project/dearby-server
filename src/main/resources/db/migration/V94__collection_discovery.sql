-- 수집 대상 찾기(docs/api/collection.md "수집 대상 찾기", dearby-contracts product/02-states-policies.md
-- "자동 수집" › "수집 대상 찾기(2026-11-24)"). 조직마다 한 번 "조직 이름 + 키워드"로 웹을 검색해 그 조직이 여는 시리즈의 후보를 찾는다.
-- 표 넷을 더하기만 한다(이미 있는 표 · 행은 건드리지 않는다). 찾기 설정 한 행을 넣는다

-- 1. 찾기 설정(한 행). keywords는 운영자가 어드민에서 고친다
create table collection_discovery_settings
(
    id         smallint    not null primary key default 1 check (id = 1),
    keywords   text[]      not null check (cardinality(keywords) between 1 and 20),
    updated_by uuid        references users (id) on delete set null,
    updated_at timestamptz not null
);

insert into collection_discovery_settings (id, keywords, updated_at)
values (1, array ['대회', '공모전', '동아리', '컨퍼런스', '해커톤', '부트캠프', '교육 과정', '세미나', '밋업'], now());

-- 2. 찾기 실행(조직 하나를 한 번 찾은 기록). stats는 배치가 올린 그대로(차례 · 비용 · 검색 수 · 받은 페이지 · 도구 호출)
create table collection_discovery_runs
(
    id              uuid        not null primary key,
    organization_id uuid        not null references organizations (id) on delete cascade,
    trigger         text        not null check (trigger in ('AUTO', 'MANUAL')),
    status          text        not null check (status in ('RUNNING', 'SUCCEEDED', 'FAILED')),
    keywords        text[]      not null,
    candidate_count integer     not null default 0, -- 새 후보
    linked_count    integer     not null default 0, -- 이미 있는 시리즈에 이음
    known_count     integer     not null default 0, -- 이미 올라온 후보(확인 대기 · 만듦 · 버림)와 같음
    rejected_count  integer     not null default 0, -- 서버가 거절한 제출
    model           text,
    stats           jsonb,
    error           text,
    requested_by    uuid        references users (id) on delete set null,
    started_at      timestamptz not null,
    finished_at     timestamptz
);

create index collection_discovery_runs_org_idx on collection_discovery_runs (organization_id, started_at desc);

-- 3. 조직마다의 찾기 상태. 행이 없으면 "아직 안 찾음"이다.
--    QUEUED: 운영자가 찾기를 요청함, RUNNING: 찾는 중, FOUND: 후보(또는 이미 있는 시리즈)가 있음, NONE: 찾아 봤지만 없음, FAILED: 실패(없음이 아님, 다시 시도)
--    excluded: 수집 대상에서 제외(NONE이 되면 켜지고 운영자가 풀 수 있다). failure_count는 이어서 실패한 수(성공하면 0)
create table collection_org_discoveries
(
    organization_id uuid        not null primary key references organizations (id) on delete cascade,
    status          text        not null check (status in ('QUEUED', 'RUNNING', 'FOUND', 'NONE', 'FAILED')),
    excluded        boolean     not null default false,
    requested_at    timestamptz,
    requested_by    uuid        references users (id) on delete set null,
    failure_count   integer     not null default 0,
    last_run_id     uuid        references collection_discovery_runs (id) on delete set null,
    searched_at     timestamptz,
    updated_at      timestamptz not null
);

create index collection_org_discoveries_status_idx on collection_org_discoveries (status, updated_at);

-- 4. 수집 대상 후보(시리즈 후보). name_key는 이름을 정리한 열쇠(공백 · 기호 · 대소문자 · "제n회"/"n기" 같은 꼬리 무시), website_key는 공식 사이트 열쇠(호스트 + 경로).
--    PENDING: 운영자 확인 대기, APPROVED: 시리즈로 만듦(program_id), DISMISSED: 버림(다시 올라오지 않음), LINKED: 이미 있는 시리즈에 이음(program_id)
--    evidence는 [{url, quote, verified}]. 같은 조직에서 이름 열쇠는 하나(LINKED 제외), LINKED는 시리즈마다 하나
create table collection_candidates
(
    id                uuid         not null primary key,
    organization_id   uuid         not null references organizations (id) on delete cascade,
    run_id            uuid         references collection_discovery_runs (id) on delete set null,
    last_run_id       uuid         references collection_discovery_runs (id) on delete set null,
    status            text         not null check (status in ('PENDING', 'APPROVED', 'DISMISSED', 'LINKED')),
    name              varchar(100) not null,
    name_key          text         not null,
    kind              text         not null check (kind in ('BOOTCAMP', 'CLUB', 'CONTEST', 'HACKATHON', 'STUDY', 'OTHER',
                                                             'CONFERENCE', 'MEETUP', 'LECTURE', 'WORKSHOP')),
    website_url       varchar(500) not null,
    website_key       text         not null,
    description       varchar(200),
    recurring         boolean,
    evidence          jsonb        not null,
    evidence_verified boolean      not null,
    program_id        uuid         references programs (id) on delete set null,
    seen_count        integer      not null default 1,
    created_at        timestamptz  not null,
    last_seen_at      timestamptz  not null,
    decided_at        timestamptz,
    decided_by        uuid         references users (id) on delete set null
);

create unique index collection_candidates_name_key on collection_candidates (organization_id, name_key) where status <> 'LINKED';
create unique index collection_candidates_linked_key on collection_candidates (organization_id, program_id) where status = 'LINKED';
create index collection_candidates_status_idx on collection_candidates (status, created_at desc);
