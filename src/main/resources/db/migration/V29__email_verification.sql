-- 이메일 인증(fixabley/dearby-server#163). 규칙은 docs/api/email-verification.md
-- 더하기만 한다: 옛 서버(V28까지의 코드)도 이 스키마에서 그대로 돈다.

-- 연락처의 인증 여부. 이메일만 인증할 수 있고 기존 행은 모두 인증 안 됨이다.
-- 기본값이 있어 옛 서버가 연락처를 지우고 다시 넣어도 넣을 수 있다(그때 인증됨은 풀린다)
alter table profile_contacts
    add column is_verified boolean not null default false,
    add constraint profile_contacts_verified_check check (type = 'EMAIL' or not is_verified);

-- 인증 요청 하나: 받는 주소, 코드·링크 토큰의 해시(서버 비밀로 HMAC, 원문은 두지 않는다), 틀린 횟수, 만료·사용·무효 시각.
-- email_key는 받는 주소마다의 횟수를 셀 때만 쓰는 값이다: 소문자로 바꾸고 + 뒤를 떼며 Gmail은 점을 뺀다(같은 메일함의 변형으로 제한을 피하지 못하게).
-- 사용자마다 살아 있는 요청은 하나다(새로 요청하면 이전 요청에 invalidated_at을 찍는다). 횟수 제한은 이 표의 created_at으로 센다.
-- 만든 지 하루가 지나면 하루 한 번 작업이 지운다(탈퇴 여부와 관계없다). 계정 행이 지워지면 함께 지워진다
create table email_verifications
(
    id              uuid primary key,
    user_id         uuid         not null references users (id) on delete cascade,
    email           varchar(254) not null,
    email_key       varchar(254) not null,
    code_hash       varchar(64)  not null,
    token_hash      varchar(64)  not null unique,
    failed_attempts int          not null default 0,
    created_at      timestamptz  not null,
    expires_at      timestamptz  not null,
    used_at         timestamptz,
    invalidated_at  timestamptz,
    check (used_at is null or invalidated_at is null)
);

create index email_verifications_user_created_idx on email_verifications (user_id, created_at);
create index email_verifications_email_key_created_idx on email_verifications (email_key, created_at);
create index email_verifications_created_idx on email_verifications (created_at);
