-- 명함 건네기 보완(docs/api/card-exchange.md, 2026-11-16 사용자 결정 둘). V52의 두 표에 칸을 하나씩 더하고 알림 종류를 하나 더한다.
-- V52와 함께 처음 배포되므로 두 표는 비어 있다. 알림 기록(notifications)의 행은 바꾸지 않는다

-- 1. 다시 교환해도 처음 만난 곳을 남긴다: met_at · met_activity_id(받은 사람의 기록)는 처음 건넬 때 정해지고 뒤의 교환이 덮지 않는다.
-- 그래서 "마지막으로 건넨 때"를 따로 둔다: given_at은 교환할 때마다 바뀌고 건넨 명함 목록의 순서와 먼저 골라 둘 명함(그 활동에서
-- 마지막으로 건넨 명함)을 찾는 데 쓴다. 이미 있는 행(없지만)은 만난 시각으로 채운다
alter table card_grants
    add column given_at timestamp with time zone;
update card_grants
set given_at = met_at;
alter table card_grants
    alter column given_at set not null;
-- 먼저 골라 둘 명함(건넨 사람의 가장 최근 기록)과 건넨 명함 목록
create index card_grants_giver_id_given_at_idx on card_grants (giver_id, given_at desc);

-- 2. 코드를 만든 사람이 누가 찍었는지 본다(코드 상태 보기의 redeemedBy): 쓴 사람. 만든 사람에게만 나간다.
-- 쓴 사람의 프로필 행이 지워지면 비워진다(코드는 하루 뒤 지워진다)
alter table card_exchange_codes
    add column used_by uuid,
    add constraint card_exchange_codes_used_by_fkey foreign key (used_by) references profiles (user_id) on delete set null;
create index card_exchange_codes_used_by_idx on card_exchange_codes (used_by);

-- 알림 종류 CARD_EXCHANGED(내 QR을 찍어 교환이 이뤄짐, docs/api/notification.md "종류")를 더한다. V47의 check는 이름 없이 만들어
-- PostgreSQL 기본 이름(notifications_type_check)이다. 같은 이름으로 다시 만든다. 기존 값은 그대로라 기존 행은 모두 통과한다
alter table notifications
    drop constraint notifications_type_check,
    add constraint notifications_type_check check (type in (
        'STAGE_QUESTION', 'NEW_RECRUITMENT', 'RECRUITMENT_DEADLINE', 'EVENT_REMINDER', 'CARD_EXCHANGE_REQUEST',
        'REVIEW_REQUEST', 'NOTICE', 'ASSIGNMENT_EVALUATED', 'MIN_HEADCOUNT', 'OCCURRENCE_CANCELLED',
        'OCCURRENCE_SKIPPED', 'TIMETABLE_MORNING', 'ACTIVITY_SPACE_APPROVAL', 'CARD_EXCHANGED'
        ));
