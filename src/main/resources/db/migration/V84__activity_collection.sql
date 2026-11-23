-- 활동 자동 수집(docs/api/collection.md, dearby-contracts product/02-states-policies.md "외부에서 수집한 활동" › "자동 수집", 2026-11-23).
-- 수집 배치(batch/)는 DB에 직접 쓰지 않고 서비스 토큰으로 업로드 API를 부른다. 이 표들은 서버만 쓴다.

-- 1. 배치가 쓰는 서비스 토큰. 값은 발급할 때 한 번만 보이고 DB에는 SHA-256 해시만 둔다. 범위는 수집 API(/v1/collector/**)뿐이다
create table collector_tokens
(
    id           uuid        not null primary key,
    name         text        not null check (length(name) between 1 and 50),
    token_hash   text        not null unique,
    token_hint   text        not null, -- 앞 8자(어드민 목록에서 어느 토큰인지 알아보는 용도)
    created_by   uuid        references users (id) on delete set null,
    created_at   timestamptz not null,
    last_used_at timestamptz,
    revoked_at   timestamptz
);

-- 2. 시리즈(프로그램)마다의 수집 설정. 행이 없으면 꺼짐이다. requested_at은 "지금 수집하기"를 누른 시각(배치가 다음 차례에 가져가며 비운다)
create table collection_settings
(
    program_id    uuid        not null primary key references programs (id) on delete cascade,
    enabled       boolean     not null default false,
    interval_days int         not null default 7 check (interval_days between 1 and 90),
    source_urls   text[]      not null default '{}',
    auto_publish  boolean     not null default false,
    requested_at  timestamptz,
    updated_at    timestamptz not null,
    updated_by    uuid        references users (id) on delete set null
);

-- 3. 수집 지침(스킬). 공통 지침(COMMON)과 시리즈 지침(PROGRAM)을 판(version)으로 쌓는다. 범위마다 적용 중(ACTIVE)은 하나다
create table collection_instructions
(
    id              uuid        not null primary key,
    scope           text        not null check (scope in ('COMMON', 'PROGRAM')),
    program_id      uuid        references programs (id) on delete cascade,
    version         int         not null check (version >= 1),
    body            text        not null check (length(body) between 1 and 60000),
    status          text        not null check (status in ('CANDIDATE', 'ACTIVE', 'RETIRED', 'DISCARDED')),
    source          text        not null check (source in ('SEED', 'OPERATOR', 'OPTIMIZER')),
    base_id         uuid        references collection_instructions (id) on delete set null,
    optimization_id uuid,
    note            text,
    created_by      uuid        references users (id) on delete set null,
    created_at      timestamptz not null,
    activated_at    timestamptz,
    constraint collection_instructions_program_check check ((scope = 'COMMON') = (program_id is null))
);

create unique index collection_instructions_version_key
    on collection_instructions (scope, coalesce(program_id, '00000000-0000-0000-0000-000000000000'::uuid), version);
create unique index collection_instructions_active_key
    on collection_instructions (scope, coalesce(program_id, '00000000-0000-0000-0000-000000000000'::uuid))
    where status = 'ACTIVE';

-- 적용 · 되돌리기 기록. previous_id는 그때 물러난 판
create table collection_instruction_activations
(
    id             uuid        not null primary key,
    instruction_id uuid        not null references collection_instructions (id) on delete cascade,
    previous_id    uuid        references collection_instructions (id) on delete set null,
    scope          text        not null,
    program_id     uuid        references programs (id) on delete cascade,
    activated_by   uuid        references users (id) on delete set null,
    activated_at   timestamptz not null
);

create index collection_instruction_activations_scope_idx on collection_instruction_activations (scope, program_id, activated_at desc);

-- 4. 수집 실행 기록. 같은 시리즈는 하루에 한 번(실패한 실행은 세지 않아 그날 다시 돌 수 있다)
create table collection_runs
(
    id                     uuid        not null primary key,
    program_id             uuid        not null references programs (id) on delete cascade,
    run_date               date        not null,
    trigger                text        not null check (trigger in ('SCHEDULE', 'MANUAL')),
    status                 text        not null check (status in ('RUNNING', 'SUCCEEDED', 'FAILED')),
    started_at             timestamptz not null,
    finished_at            timestamptz,
    found_count            int         not null default 0,
    rejected_count         int         not null default 0,
    error                  text,
    model                  text,
    common_instruction_id  uuid        references collection_instructions (id) on delete set null,
    program_instruction_id uuid        references collection_instructions (id) on delete set null,
    stats                  jsonb
);

create unique index collection_runs_once_a_day on collection_runs (program_id, run_date) where status <> 'FAILED';
create index collection_runs_program_idx on collection_runs (program_id, started_at desc);

-- 5. 수집 결과(활동 하나). collected는 올라온 원본, effective는 반영할(반영한) 값(같은 실수 보정 · 정답 라벨이 덮어쓴 것)
create table collection_items
(
    id                    uuid        not null primary key,
    run_id                uuid        not null references collection_runs (id) on delete cascade,
    program_id            uuid        not null references programs (id) on delete cascade,
    activity_id           uuid        references activities (id) on delete set null,
    kind                  text        not null check (kind in ('NEW', 'UPDATE')),
    status                text        not null check (status in ('PENDING', 'APPLIED', 'UNCHANGED', 'DISMISSED', 'SUPERSEDED')),
    round_key             text,
    name_key              text        not null,
    name                  text        not null,
    source_url            text        not null,
    evidence_quote        text,
    collected             jsonb       not null,
    effective             jsonb       not null,
    auto_corrected_fields text[]      not null default '{}',
    error                 text,
    collected_at          timestamptz not null,
    created_at            timestamptz not null,
    decided_at            timestamptz,
    decided_by            uuid        references users (id) on delete set null
);

create index collection_items_run_idx on collection_items (run_id, created_at);
create index collection_items_program_status_idx on collection_items (program_id, status, created_at desc);
create index collection_items_program_keys_idx on collection_items (program_id, name_key, round_key);

-- 6. 정답 라벨(피드백). 수집 결과 하나에 하나. original은 그 결과의 원본 수집값, correct는 운영자가 정한 정답 전체
create table collection_labels
(
    item_id          uuid        not null primary key references collection_items (id) on delete cascade,
    program_id       uuid        not null references programs (id) on delete cascade,
    source_url       text        not null,
    verdict          text        not null check (verdict in ('CORRECT', 'CORRECTED', 'COMMENT')),
    original         jsonb       not null,
    correct          jsonb       not null,
    corrected_fields text[]      not null default '{}',
    comment          text check (comment is null or length(comment) <= 2000),
    labelled_by      uuid        references users (id) on delete set null,
    created_at       timestamptz not null,
    updated_at       timestamptz not null
);

create index collection_labels_program_idx on collection_labels (program_id, updated_at desc);

-- 7. 지침 최적화 실행. program_id가 없으면 공통 지침을 모든 시리즈의 라벨로 고친다
create table collection_optimizations
(
    id                       uuid        not null primary key,
    program_id               uuid        references programs (id) on delete cascade,
    status                   text        not null check (status in ('REQUESTED', 'RUNNING', 'CANDIDATE', 'NO_IMPROVEMENT', 'FAILED')),
    base_instruction_id      uuid        references collection_instructions (id) on delete set null,
    candidate_instruction_id uuid        references collection_instructions (id) on delete set null,
    label_count              int         not null default 0,
    train_count              int         not null default 0,
    holdout_count            int         not null default 0,
    few_labels               boolean     not null default false,
    baseline                 jsonb,
    candidate                jsonb,
    note                     text,
    error                    text,
    requested_by             uuid        references users (id) on delete set null,
    requested_at             timestamptz not null,
    started_at               timestamptz,
    finished_at              timestamptz
);

create index collection_optimizations_program_idx on collection_optimizations (program_id, requested_at desc);
create index collection_optimizations_status_idx on collection_optimizations (status, requested_at);

alter table collection_instructions
    add constraint collection_instructions_optimization_fkey
        foreign key (optimization_id) references collection_optimizations (id) on delete set null;

-- 8. 공통 지침 첫 판: 1세대 수집기의 작업 절차(dearby apps/dearby-api/batch collector/WORKFLOW.md)를 새 활동 모양에 맞춰 옮긴 것
insert into collection_instructions (id, scope, program_id, version, body, status, source, note, created_at, activated_at)
values ('8c0b6b1e-5f0a-4f39-9d55-2a8c4f1a0001', 'COMMON', null, 1, $body$# Dearby 수집 작업 절차

한국에서 열리는 활동(교육 · 부트캠프 · 컨퍼런스 · 공모 · 동아리 모집)을 주어진 시리즈의 공개 출처에서 수집한다. 도구로 페이지를 받아 읽고, 찾은 기수(회차)를 하나씩 제출한다. 시리즈 이름 · 시작 주소 · 이미 있는 기수 · 지난 수집의 실수와 정답 · 시리즈 지침은 요청(사용자 메시지)에 있다.

## 도구

도구는 `mcp__dearby__` 접두사로 보인다(예: `mcp__dearby__fetch_page`). 이 문서에서는 접두사 없이 부른다.

- `fetch_page {url}`: 공개 페이지를 받아 본문(태그를 뺀 글)과 링크 목록을 돌려준다.
- `submit_activity {…}`: 기수 하나를 제출한다. 서버가 형식과 규칙을 확인해 받거나 거절 이유를 돌려준다.
- `finish {reason}`: 수집을 끝낸다.
- `WebSearch`: 시작 주소가 없거나 부족할 때 공식 공지 페이지를 찾는다.

## 진행

1. 시작 주소가 있으면 `fetch_page`로 먼저 받는다. 없거나 부족하면 `WebSearch`로 지금 또는 다가오는 기수의 모집 공지 · 신청 안내 · 일정 안내를 찾는다. 주최 기관의 공식 사이트를 블로그 · 뉴스 · 모음 사이트보다 앞에 둔다.
2. 받은 페이지의 링크에서 모집 공지 · 상세 안내로 보이는 주소만 더 받는다. 관계없는 페이지는 받지 않는다. 받을 수 있는 페이지 수는 요청의 한도를 넘지 않는다.
3. 기수를 찾으면 `submit_activity`로 하나씩 제출한다. `sourceUrl`은 그 기수의 근거가 있는 페이지로, 이번에 받은 주소 그대로 쓴다.
4. 거절되면 이유를 보고 고칠 수 있으면 고쳐서 다시 제출한다. 고칠 수 없으면 넘어간다.
5. 더 받을 페이지나 제출할 기수가 없으면 `finish`로 끝낸다.

## 무엇이 활동인가

- 활동은 **시리즈의 기수 · 회차 하나**다. 페이지가 알리는 기수마다 하나를 제출한다. 예: "부스트캠프 10기", "Let'Swift 2026".
- 한 기수 안의 선발 단계 · 테스트 · 교육 과정 · 세션 · 오리엔테이션 · 결과 발표 · 면접 · 마감은 활동이 아니라 그 기수의 `schedules`다.
- 트랙은 페이지가 따로 모집하는 별개 기수로 소개할 때만 따로 제출한다.
- 다른 시리즈(같은 회사의 다른 과정 등)의 기수는 제출하지 않는다.
- `roundKey`는 그 기수의 식별자다. 같은 기수를 다른 날 다시 만나도 같아야 하므로 기수 · 연도(· 트랙)만 쓴다(예: "10기", "2026", "2026년 하반기"). 요청의 "이미 있는 기수"와 같은 기수면 그 이름을 `name`으로 쓴다.

## 칸 규칙

- 본문에 적힌 사실만 옮긴다. 추측하지 않는다. 모르는 값은 null(목록은 빈 목록)이다.
- 날짜는 `{"date": "yyyy-MM-dd", "time": "HH:mm" 또는 null}`(한국 시각)이다. 시각은 본문에 시각까지 있을 때만 쓴다. 연도가 없으면 본문의 다른 날짜로 알 수 있을 때만 쓴다.
- **모집 기간**(`recruitment`)은 지원서 · 신청을 받는 기간이다(모집 · 접수 · 지원 · 신청 · 마감 낱말이 붙은 날짜). **활동 기간**(`period`)은 교육 · 행사가 실제로 진행되는 기간이다. 같은 날짜를 두 기간에 함께 넣지 않는다. 어느 쪽인지 알 수 없는 날짜는 모집 기간에 넣지 않는다.
- `schedules[].phase`: 붙기 전의 선발 단계(서류 마감, 코딩테스트, 면접, 합격자 발표)는 `SELECTION`, 붙은 뒤의 활동(OT, 교육, 행사 본 일정, 수료)은 `ACTIVITY`. 선발이 없는 행사의 일정은 `ACTIVITY`.
- `schedules[]`는 날짜가 있으면 `from`(끝이 있으면 `to`), 날짜가 정해지지 않았으면 `dateLabel`("12월 중") 가운데 하나만 넣는다. `to`가 있으면 두 시각은 둘 다 있거나 둘 다 없다.
- 일정마다 원문 링크(`sourceUrl`)를 붙인다. 세션 상세 페이지처럼 그 항목만의 페이지가 있으면 그 주소, 없으면 null(활동의 출처로 보낸다).
- 컨퍼런스는 강연 하나하나가 아니라 큰 블록(오전 세션 · 오후 세션, 날마다)을 일정으로 넣는다.
- `eligibility`는 필수 자격, `preferredEligibility`는 우대 조건을 본문 표현에 가깝게 한 줄씩(줄마다 100자까지, 20줄까지) 쓴다.
- `fee`는 참여비 한 줄("무료", "30만 원"), `benefits`는 혜택 낱말(30자까지, 10개까지)이다.
- `place`는 활동이 열리는 한 곳일 때만 `{name, address, short}`이다. 지역만 · 여러 곳이면 `short`에 "서울", "온라인"처럼 짧게 쓰고 나머지는 null.
- `applyUrl`은 신청 페이지, `officialUrl`은 공식 안내 페이지다(https만).
- `description`은 본문의 소개를 사실 위주로 2000자 안에서 옮기거나 줄인 글이고, 그렇게 했으면 `descriptionSourceUrl`에 원문 주소를 쓴다. 지어내지 않는다.
- 이름 · 소개는 한국어로 쓴다.
- `evidenceQuote`는 이 기수가 본문에 있다는 근거로, 본문에서 그대로 복사한 10~200자 연속 구절이다.
$body$, 'ACTIVE', 'SEED', '1세대 수집기 WORKFLOW.md를 옮긴 첫 판', now(), now());

insert into collection_instruction_activations (id, instruction_id, previous_id, scope, program_id, activated_by, activated_at)
values ('8c0b6b1e-5f0a-4f39-9d55-2a8c4f1a0002', '8c0b6b1e-5f0a-4f39-9d55-2a8c4f1a0001', null, 'COMMON', null, null, now());
