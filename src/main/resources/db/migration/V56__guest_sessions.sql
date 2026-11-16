-- 게스트(가입하지 않은 사람)도 웹에서 명함을 받는다(docs/api/card-exchange.md "게스트", 2026-11-16 사용자 결정,
-- dearby-contracts product/02-states-policies.md "QR 교환"). 더하기만 한다: 새 표 둘, 기존 표 둘에 칸 하나씩.
-- 기존 행은 바꾸지 않는다. card_grants.receiver_id의 not null만 푼다(게스트가 받은 기록은 받은 사람이 없다).

-- 게스트 세션: 로그인하지 않은 사람이 일회용 코드를 쓰면 생긴다. 세션 값(무작위 256비트)은 만든 응답에 한 번만 나가고 여기에는
-- SHA-256 해시(hex 64자)만 둔다. 이름 · 연락처 · IP 같은 개인정보는 두지 않는다.
-- expires_at: 명함을 받을 때마다 그때부터 30일로 늘린다. 지나면 못 쓰고 하루 한 번 작업이 받은 기록과 함께 지운다.
-- 가입한 계정으로 옮기면(이관) 행을 지운다
create table guest_sessions
(
    id         uuid                     not null,
    token_hash varchar(64)              not null,
    created_at timestamp with time zone not null,
    expires_at timestamp with time zone not null,
    constraint guest_sessions_pkey primary key (id),
    constraint guest_sessions_token_hash_key unique (token_hash)
);
-- 하루 한 번 파기(지난 세션)
create index guest_sessions_expires_at_idx on guest_sessions (expires_at);

-- 이관 코드: 게스트가 "앱에서 이어받기"를 누르면 받는 한 번만 쓰는 코드(앱 링크 https://<웹>/claim#<코드>에 넣는다. 세션 값을 주소에
-- 넣지 않으려는 것이다). 교환 코드와 같은 방식: 코드 값은 두지 않고 해시만, used_at · revoked_at이 비었고 expires_at이 지나지 않은
-- 것만 쓸 수 있고, 쓰기는 조건을 붙인 update 하나다. 세션이 지워지면 함께 지워진다
create table guest_claim_codes
(
    id               uuid                     not null,
    code_hash        varchar(64)              not null,
    guest_session_id uuid                     not null,
    created_at       timestamp with time zone not null,
    expires_at       timestamp with time zone not null,
    used_at          timestamp with time zone,
    revoked_at       timestamp with time zone,
    constraint guest_claim_codes_pkey primary key (id),
    constraint guest_claim_codes_code_hash_key unique (code_hash),
    constraint guest_claim_codes_guest_session_id_fkey foreign key (guest_session_id) references guest_sessions (id) on delete cascade
);
create index guest_claim_codes_guest_session_id_idx on guest_claim_codes (guest_session_id);
-- 하루 한 번 파기(지난 코드)
create index guest_claim_codes_expires_at_idx on guest_claim_codes (expires_at);

-- 건넨 기록의 받은 쪽은 회원(receiver_id)이거나 게스트 세션(guest_session_id)이다. 둘 가운데 하나만 있다.
-- 같은 표에 두는 까닭: 건넨 사람 쪽의 일(건넨 명함 목록, 바꾸기, 거두기, 명함을 지울 때 옮기기 · 거두기, 먼저 골라 둘 명함)이
-- 받은 쪽이 누구든 똑같이 된다. 한 게스트 세션에게도 명함 하나만 건넨 상태다(giver, guest_session 유일).
-- 이관은 이 행의 guest_session_id를 비우고 receiver_id를 채운다(id가 그대로라 건넨 사람이 쥔 id가 살아 있다).
-- 세션이 지워지면(30일) 그 세션이 받은 기록도 함께 지워진다
alter table card_grants
    alter column receiver_id drop not null,
    add column guest_session_id uuid,
    add constraint card_grants_guest_session_id_fkey foreign key (guest_session_id) references guest_sessions (id) on delete cascade,
    add constraint card_grants_receiver_check check ((receiver_id is null) <> (guest_session_id is null)),
    add constraint card_grants_giver_guest_session_key unique (giver_id, guest_session_id);
create index card_grants_guest_session_id_idx on card_grants (guest_session_id);

-- 코드를 쓴 쪽이 게스트면 used_by(회원) 대신 여기 남긴다(만든 사람의 코드 상태에 "가입하지 않은 사람이 받았다"로 나간다).
-- 세션이 지워지면 비워진다. 이관하면 used_by로 옮긴다
alter table card_exchange_codes
    add column used_by_guest uuid,
    add constraint card_exchange_codes_used_by_guest_fkey foreign key (used_by_guest) references guest_sessions (id) on delete set null;
create index card_exchange_codes_used_by_guest_idx on card_exchange_codes (used_by_guest);
