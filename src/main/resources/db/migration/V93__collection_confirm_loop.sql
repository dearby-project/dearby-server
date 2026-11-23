-- 확인하며 되풀이하기 · 힌트(docs/api/collection.md "확인하며 되풀이하기", dearby-contracts product/02-states-policies.md
-- "자동 수집" › "확인하며 되풀이하기(2026-11-24)" · "힌트(2026-11-24)").
-- 표 둘을 더하고, 색인 하나와 검사 하나를 넓힌다(좁히지 않으므로 이미 있는 행은 모두 그대로 맞는다)

-- 1. 운영자가 누른 수집(MANUAL, "다시 수집" = "지금 수집하기")은 하루 한 번에 걸리지 않는다. 정기 수집(SCHEDULE)만 하루 한 번이다.
--    색인을 정기 수집으로 좁히는 것이라 이미 있는 행은 새 색인에도 겹치지 않는다
drop index collection_runs_once_a_day;
create unique index collection_runs_once_a_day
    on collection_runs (program_id, run_date)
    where status <> 'FAILED' and trigger = 'SCHEDULE';

-- 2. 지침 판의 출처에 LEARNED(방법 알아내기가 만들어 바로 적용한 시리즈 지침)를 더한다. 이미 있는 값(SEED · OPERATOR · OPTIMIZER)은 그대로 맞는다
alter table collection_instructions drop constraint collection_instructions_source_check;
alter table collection_instructions
    add constraint collection_instructions_source_check
        check (source in ('SEED', 'OPERATOR', 'OPTIMIZER', 'LEARNED'));

-- 3. 방법 알아내기: 운영자가 결과에 정답을 남기면(또는 힌트를 적으면) 배치가 가져가 그 실행에서 받은 페이지를 다시 받고,
--    Claude가 정답이 어디에 어떻게 적혀 있었는지 추론해 "이 시리즈에서 이 칸을 찾는 방법"을 쓴다. 찾으면 시리즈 지침의 새 판(LEARNED)으로 바로 적용한다.
--    페이지 글은 저장하지 않는다(주소만 실행 stats에 있다). results는 칸마다의 결과 [{field, found, method, quote, pageUrl, whyWrong, reason}]
create table collection_learnings
(
    id                  uuid        not null primary key,
    program_id          uuid        not null references programs (id) on delete cascade,
    item_id             uuid        not null references collection_items (id) on delete cascade,
    run_id              uuid        references collection_runs (id) on delete set null,
    trigger             text        not null check (trigger in ('LABEL', 'HINT')),
    status              text        not null check (status in ('REQUESTED', 'RUNNING', 'APPLIED', 'NOT_FOUND', 'FAILED')),
    fields              text[]      not null,
    results             jsonb,
    base_instruction_id uuid        references collection_instructions (id) on delete set null,
    instruction_id      uuid        references collection_instructions (id) on delete set null,
    model               text,
    stats               jsonb,
    error               text,
    requested_by        uuid        references users (id) on delete set null,
    requested_at        timestamptz not null,
    started_at          timestamptz,
    finished_at         timestamptz
);

create index collection_learnings_program_idx on collection_learnings (program_id, requested_at desc);
create index collection_learnings_open_idx on collection_learnings (requested_at) where status in ('REQUESTED', 'RUNNING');

-- 4. 운영자 힌트(시리즈 · 칸마다 하나). body가 null이면 힌트가 없다(지웠거나 안내만 건너뜀).
--    counted_from: 틀린 횟수를 이 시각 뒤의 정답 라벨부터 센다(힌트를 적거나 고칠 때 바꾼다, null이면 처음부터).
--    dismissed_at: 운영자가 "힌트가 필요한 칸" 안내를 건너뛴 시각(이 뒤에 또 틀리면 다시 안내한다)
create table collection_hints
(
    program_id   uuid        not null references programs (id) on delete cascade,
    field        text        not null check (field in ('name', 'recruitment', 'period', 'place', 'applyUrl', 'officialUrl',
                                                       'description', 'eligibility', 'preferredEligibility', 'fee',
                                                       'benefits', 'schedules')),
    body         text check (body is null or length(body) between 1 and 500),
    counted_from timestamptz,
    dismissed_at timestamptz,
    updated_by   uuid        references users (id) on delete set null,
    updated_at   timestamptz not null,
    primary key (program_id, field)
);
