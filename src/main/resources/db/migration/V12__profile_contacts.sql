-- 프로필 연락처(2026-11-09 사용자 결정, fixabley/dearby-server#49). 항목·규칙은 docs/api/profile.md "연락처"
-- #32에서 연락처를 명함에만 두기로 했던 것을 바꿔 프로필이 가진다. 보이는 범위는 항목마다의 공개 여부(#33과 같은 규칙, 새 항목은 비공개)와
-- 앞으로의 명함(#48)이 정한다.
-- 종류마다 하나라 넷까지다. 이메일·전화·Instagram(사용자 이름)은 사용자가 넣고 value에 둔다. 종류마다의 형식은 서버(ContactType)가 본다.
-- value 길이는 가장 긴 이메일 주소(254자, RFC 5321)에 맞췄다.
-- 디스코드는 입력받지 않고 연결한 디스코드 계정의 사용자 이름(user_identities.username, V11)을 읽어 보여 준다. 그래서 이 행에는 공개 여부만 두고
-- value는 비운다. external_id는 그 공개 여부를 정할 때의 디스코드 사용자 id다: 연결을 끊고 다른 계정을 연결하면 id가 달라 비공개로 돌아간다.
-- user_identities를 참조하지 않는다: 연결 해제가 프로필 행을 건드리지 않게 하려는 것이다(identity는 로그인·연결 흐름만 바꾼다)
create table profile_contacts
(
    user_id     uuid        not null references profiles (user_id) on delete cascade,
    type        varchar(20) not null check (type in ('EMAIL', 'PHONE', 'INSTAGRAM', 'DISCORD')),
    value       varchar(254),
    external_id varchar(255),
    is_public   boolean     not null,
    primary key (user_id, type),
    check ((type = 'DISCORD') = (value is null)),
    check ((type = 'DISCORD') = (external_id is not null))
);
