-- 명함 건네기(docs/api/card-exchange.md, dearby-contracts product/05-profile.md "명함 건네기" · product/02-states-policies.md "QR 교환").
-- 2026-11-16 사용자 결정: QR에는 일회용 코드를 넣고(로그인의 인가 코드와 같은 방식) 찍으면 두 사람의 명함이 서로 건네진다.
-- 새 표 둘만 더한다. 기존 행은 바꾸지 않는다. 두 표는 card가 쓴다.
-- 탈퇴한 계정의 프로필 행은 핸들을 쥔 채 2년 남으므로 건넨 기록은 탈퇴 30일 뒤 서버의 파기 작업이 따로 지운다(준 것 · 받은 것 모두)

-- QR 교환의 일회용 코드. 코드 값은 두지 않고 SHA-256 해시(hex 64자)만 둔다. 만든 사람 · 건넬 명함 · 띄운 활동이 여기 묶여 있어
-- 찍은 쪽이 바꿀 수 없다. 쓸 수 있는 코드는 used_at · revoked_at이 비었고 expires_at(만든 지 60초)이 지나지 않은 것이고,
-- 새 코드를 만들거나 QR 화면을 닫으면 그 사람의 안 쓴 코드에 revoked_at을 찍는다. 쓰기는 used_at이 빈 행만 고치는 update 하나라
-- 동시에 찍어도 하나만 된다. 누가 썼는지는 두지 않는다(건넨 기록에 남는다). 지난 행은 하루 한 번 작업이 지운다.
-- 명함 · 활동을 지우면 그 코드도 함께 지워진다(on delete cascade): 60초짜리라 지켜 둘 까닭이 없다
create table card_exchange_codes
(
    id          uuid                     not null,
    code_hash   varchar(64)              not null,
    user_id     uuid                     not null,
    card_id     uuid                     not null,
    activity_id uuid,
    created_at  timestamp with time zone not null,
    expires_at  timestamp with time zone not null,
    used_at     timestamp with time zone,
    revoked_at  timestamp with time zone,
    constraint card_exchange_codes_pkey primary key (id),
    constraint card_exchange_codes_code_hash_key unique (code_hash),
    constraint card_exchange_codes_user_id_fkey foreign key (user_id) references profiles (user_id) on delete cascade,
    constraint card_exchange_codes_card_id_fkey foreign key (card_id) references profile_cards (id) on delete cascade,
    constraint card_exchange_codes_activity_id_fkey foreign key (activity_id) references activities (id) on delete cascade
);
-- 그 사람의 가장 최근 코드(상태 보기)와 안 쓴 코드 끄기
create index card_exchange_codes_user_id_created_at_idx on card_exchange_codes (user_id, created_at desc);
create index card_exchange_codes_card_id_idx on card_exchange_codes (card_id);
create index card_exchange_codes_activity_id_idx on card_exchange_codes (activity_id);
-- 하루 한 번 파기(만료된 코드)
create index card_exchange_codes_expires_at_idx on card_exchange_codes (expires_at);

-- 건넨 기록: 건넨 사람(giver)이 받은 사람(receiver)에게 어느 명함을 건넸는지. 한 사람에게는 하나뿐이라(giver, receiver)가 유일하고
-- 다시 건네면 이 행을 고친다. 받은 사람의 연락처함 한 줄이기도 하다: id는 받은 사람에게도 나가는 값이라 명함 id와 따로 둔다
-- (받은 사람은 명함 id를 보지 못한다).
--   card_id: 건넨 명함. null이면 거둔 것이다(행은 남아 받은 사람의 만난 곳 · 메모가 남는다). 명함 행이 지워지면 null이 된다
--     (on delete set null: 서버는 건넨 기록이 있는 명함을 지울 때 옮기거나 거두게 하고, 이 규칙은 그 뒤의 안전망이다)
--   source: 건넨 길. 지금은 QR뿐이고 참가자 목록 공유(PARTICIPANT_LIST)는 다음 단계다. 늘릴 때는 check와 GrantSource를 함께 바꾼다
--   activity_id: 건넬 때 QR을 띄운 활동(없으면 null). 건넨 사람의 "마지막에 고른 명함"을 활동마다 찾는 데 쓴다
--   met_activity_id · memo: 받은 사람의 기록이다. met_activity_id는 건넬 때 activity_id와 같게 시작하고 받은 사람이 고칠 수 있다.
--     건넨 사람에게는 나가지 않는다
--   met_at: 건넨(교환한) 시각
-- 활동을 지우면 두 활동 칸은 비워진다(on delete set null): 건넨 기록이 활동 지우기를 막지 않는다
create table card_grants
(
    id              uuid                     not null,
    giver_id        uuid                     not null,
    receiver_id     uuid                     not null,
    card_id         uuid,
    source          varchar(20)              not null,
    activity_id     uuid,
    met_activity_id uuid,
    met_at          timestamp with time zone not null,
    memo            varchar(300),
    created_at      timestamp with time zone not null,
    updated_at      timestamp with time zone not null,
    constraint card_grants_pkey primary key (id),
    constraint card_grants_giver_receiver_key unique (giver_id, receiver_id),
    constraint card_grants_giver_id_fkey foreign key (giver_id) references profiles (user_id) on delete cascade,
    constraint card_grants_receiver_id_fkey foreign key (receiver_id) references profiles (user_id) on delete cascade,
    constraint card_grants_card_id_fkey foreign key (card_id) references profile_cards (id) on delete set null,
    constraint card_grants_activity_id_fkey foreign key (activity_id) references activities (id) on delete set null,
    constraint card_grants_met_activity_id_fkey foreign key (met_activity_id) references activities (id) on delete set null,
    constraint card_grants_source_check check (source in ('QR', 'PARTICIPANT_LIST')),
    constraint card_grants_not_self_check check (giver_id <> receiver_id)
);
-- 받은 명함 목록(최근에 만난 순)
create index card_grants_receiver_id_met_at_idx on card_grants (receiver_id, met_at desc);
-- 그 명함을 건넨 기록(명함 지우기, 옮기기 · 거두기)
create index card_grants_card_id_idx on card_grants (card_id);
create index card_grants_activity_id_idx on card_grants (activity_id);
create index card_grants_met_activity_id_idx on card_grants (met_activity_id);
