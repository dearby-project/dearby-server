-- 휴대폰 인증(fixabley/dearby-server#164). 규칙은 docs/api/phone-verification.md
-- check를 넓히고 표를 더한다. 옛 서버(V29까지의 코드)는 인증된 전화 행을 읽으면 500이므로, 되돌릴 때는 먼저
-- update profile_contacts set is_verified = false where type = 'PHONE'; 을 돌린다(docs/api/phone-verification.md "저장").

-- 연락처의 인증 여부를 전화도 가질 수 있다. 기존 전화 행은 모두 인증 안 됨이다
alter table profile_contacts
    drop constraint profile_contacts_verified_check,
    add constraint profile_contacts_verified_check check (type in ('EMAIL', 'PHONE') or not is_verified);

-- 휴대폰 인증 한 번: 쓴 Firebase ID 토큰의 해시(SHA-256, 토큰 원문과 번호는 두지 않는다)와 시각.
-- 같은 토큰을 두 번 쓰지 못하게 하고(token_hash unique) 사용자마다 하루 횟수를 created_at으로 센다.
-- 만든 지 하루가 지나면 하루 한 번 작업이 지운다(토큰 수명 1시간보다 길다. 탈퇴 여부와 관계없다). 계정 행이 지워지면 함께 지워진다
create table phone_verifications
(
    id         uuid primary key,
    user_id    uuid        not null references users (id) on delete cascade,
    token_hash varchar(64) not null unique,
    created_at timestamptz not null
);

create index phone_verifications_user_created_idx on phone_verifications (user_id, created_at);
create index phone_verifications_created_idx on phone_verifications (created_at);
