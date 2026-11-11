-- 이메일·휴대폰 인증(fixabley/dearby-server#163·#164). 규칙은 docs/api/email-verification.md·phone-verification.md.
-- 처음 쓴 V29(구글 SMTP 이메일 인증)·V30(휴대폰 인증)은 운영에 나가지 않아 Firebase로 바꾸며 이 파일 하나로 합쳐 다시 썼다(2026-11-11).
-- 더하기만 한다: 옛 서버(V28까지의 코드)는 is_verified를 읽지 않고 기본값이 있어 이 스키마에서 그대로 돈다(그때 고친 연락처는 인증 안 됨이 된다).

-- 연락처의 인증 여부. 이메일·전화만 인증할 수 있고 기존 행은 모두 인증 안 됨이다
alter table profile_contacts
    add column is_verified boolean not null default false,
    add constraint profile_contacts_verified_check check (type in ('EMAIL', 'PHONE') or not is_verified);

-- 인증 한 번: 무엇을 인증했는지(type)와 쓴 Firebase ID 토큰의 해시(SHA-256, 토큰 원문과 주소·번호는 두지 않는다), 시각.
-- 같은 토큰을 두 번 쓰지 못하게 하고(token_hash unique, 종류와 관계없이) 사용자·종류마다 하루 횟수를 created_at으로 센다.
-- 만든 지 하루가 지나면 하루 한 번 작업이 지운다(토큰 수명 1시간보다 길다. 탈퇴 여부와 관계없다). 계정 행이 지워지면 함께 지워진다
create table contact_verifications
(
    id         uuid primary key,
    user_id    uuid        not null references users (id) on delete cascade,
    type       varchar(20) not null check (type in ('EMAIL', 'PHONE')),
    token_hash varchar(64) not null unique,
    created_at timestamptz not null
);

create index contact_verifications_user_type_created_idx on contact_verifications (user_id, type, created_at);
create index contact_verifications_created_idx on contact_verifications (created_at);
