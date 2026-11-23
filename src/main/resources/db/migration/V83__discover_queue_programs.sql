-- 맞춤 대기열을 시리즈 단위로(docs/api/recommendation.md "오늘 묶음과 이어 보기", dearby-contracts product/02-states-policies.md
-- "맞춤 대기열의 추천" › "카드 하나는 시리즈 하나입니다", 2026-11-23). 카드 하나가 시리즈(프로그램) 하나라 저장한 묶음의 항목도 시리즈다.
-- 대표 활동(모집 중 → 모집 예정 → 가장 최근 기수)은 읽을 때마다 지금 후보에서 다시 고르므로 activity_id는 고른 때의 대표를 남겨 두기만 한다.

-- 1. 저장한 묶음은 활동 단위라 시리즈로 옮길 수 없다(같은 시리즈의 여러 기수가 따로 들어 있다). 지운다: 다음에 부를 때 오늘 묶음을 새로 고른다
delete from discover_queue_items;

-- 2. 항목의 시리즈. 프로그램을 지우면 함께 지워진다
alter table discover_queue_items
    add column program_id uuid not null references programs (id) on delete cascade;

create index discover_queue_items_program_id_idx on discover_queue_items (program_id);

-- 3. 고른 때의 대표 활동은 기록으로만 둔다. 그 활동을 지워도 항목(시리즈)은 남는다
alter table discover_queue_items
    alter column activity_id drop not null,
    drop constraint discover_queue_items_activity_id_fkey,
    add constraint discover_queue_items_activity_id_fkey
        foreign key (activity_id) references activities (id) on delete set null;
