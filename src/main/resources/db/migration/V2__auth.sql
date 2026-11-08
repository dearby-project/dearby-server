-- 2026-11-08 사용자 결정: 로그인은 디스코드·구글·애플 세 가지만 쓴다(패스키 없음). 프로필·핸들은 다음 단계에서 붙인다.
-- 어느 제공자든 처음 로그인하면 사용자를 만든다. 이메일로 계정을 합치지 않는다: 다른 제공자는 다른 계정이고, 로그인한 사용자가 연결할 때만 한 계정이 된다.
-- 사용자에게 딸린 행(역할·외부 로그인 연결·refresh token·애플 토큰)은 users를 참조하고(on delete cascade) 계정을 지우면 함께 지워진다.
-- users·user_roles·user_identities는 user가, refresh_tokens·apple_tokens·sign_in_states는 auth가 쓴다

create table users
(
    id         uuid primary key,
    created_at timestamp with time zone not null
);

create table user_roles
(
    user_id uuid        not null references users (id) on delete cascade,
    role    varchar(20) not null check (role in ('ADMIN', 'USER')),
    primary key (user_id, role)
);

-- 외부 로그인 계정과 사용자의 연결. 외부 계정(provider, subject)은 한 사용자에게만, 한 사용자에게는 제공자마다 하나만 연결된다
create table user_identities
(
    provider     varchar(20)              not null check (provider in ('APPLE', 'GOOGLE', 'DISCORD')),
    subject      varchar(255)             not null, -- 제공자의 계정 id: 애플·구글·디스코드 모두 ID 토큰의 sub(디스코드는 사용자 id)
    user_id      uuid                     not null references users (id) on delete cascade,
    email        varchar(320),                      -- 구글·디스코드는 인증된 이메일만. 애플은 가린 이메일(privaterelay)일 수 있다
    display_name varchar(200),                      -- 애플: 첫 인가 때만 오는 이름, 구글: name, 디스코드: global_name 또는 username
    avatar_url   varchar(500),                      -- 구글 picture, 디스코드 아바타 주소. 애플은 없다
    created_at   timestamp with time zone not null,
    primary key (provider, subject),
    unique (user_id, provider)
);

-- 토큰 원문은 저장하지 않고 SHA-256(hex)만 저장한다. 쓴 토큰은 revoked_at을 채운다(회전)
create table refresh_tokens
(
    token_hash varchar(64) primary key,
    user_id    uuid                     not null references users (id) on delete cascade,
    expires_at timestamp with time zone not null,
    created_at timestamp with time zone not null,
    revoked_at timestamp with time zone
);
create index refresh_tokens_user_id_idx on refresh_tokens (user_id);

-- 애플 토큰(auth 소유): 연결 해제·계정 삭제 때 폐기할 애플 refresh token과 그 토큰을 받은 앱(번들 ID 또는 Services ID).
-- 로그인·연결 뒤 저장하거나 바꾼다(upsert). 기존 서비스처럼 평문으로 둔다(쓰려면 이 서버의 .p8 키로 서명한 client secret이 함께 있어야 한다).
-- provider는 user_identities를 참조하려고 둔 고정값이다. 애플 외부 계정 연결이 지워지면(연결 해제·계정 삭제) 함께 지워진다
create table apple_tokens
(
    provider      varchar(20)              not null default 'APPLE' check (provider = 'APPLE'),
    subject       varchar(255)             not null,
    client_id     varchar(255)             not null,
    refresh_token varchar(1000)            not null,
    updated_at    timestamp with time zone not null,
    primary key (provider, subject),
    foreign key (provider, subject) references user_identities (provider, subject) on delete cascade
);

-- 외부 로그인 중간 상태(애플·구글). 한 번만 꺼낼 수 있고(조건부 delete) 만료된 행은 다음 발급 때 지운다
--   NONCE: 서버가 발급한 nonce. 애플 웹 방식이면 앱이 보낸 verifier 해시도 함께 둔다
--   CALLBACK: 애플 웹 방식 콜백에서 확인한 애플 계정. 앱이 verifier로 바꿔 간다
-- 디스코드는 PKCE를 클라이언트가 들고 있어 서버 상태가 없다
create table sign_in_states
(
    id            uuid primary key,
    provider      varchar(20)              not null check (provider in ('APPLE', 'GOOGLE')),
    step          varchar(20)              not null check (step in ('NONCE', 'CALLBACK')),
    nonce         varchar(100),
    verifier_hash varchar(100),
    subject       varchar(255),
    email         varchar(320),
    display_name  varchar(200),
    client_id     varchar(255),
    refresh_token varchar(1000),
    expires_at    timestamp with time zone not null
);
create index sign_in_states_expires_at_idx on sign_in_states (expires_at);
