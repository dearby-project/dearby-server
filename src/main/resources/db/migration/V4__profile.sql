-- 2026-11-09 사용자 결정: 프로필은 user와 따로 둔 도메인이다(profile이 user를 참조하고 user는 profile을 모른다).
-- 처음에는 프로필이 없고 사용자가 핸들과 이름을 넣어 직접 만든다(가입할 때 만들지 않고 핸들도 자동으로 정하지 않는다).
-- 프로필에 딸린 행(소셜 링크·옛 핸들)은 profiles를, profiles는 users를 참조한다(on delete cascade). 계정을 지우면 함께 지워진다.
-- 세 테이블 모두 profile이 쓴다. 항목·규칙은 docs/api/profile.md

-- 핸들은 소문자로 바꿔 저장하므로 unique가 대소문자를 가리지 않는 중복 금지가 된다. 형식·예약어는 서버(HandleRules)가 확인한다.
-- 길이는 서버 규칙과 같다(글자 수): 이름 30, 직업 40, 소개 150, 소개 링크 500
create table profiles
(
    user_id    uuid primary key references users (id) on delete cascade,
    handle     varchar(20)              not null unique,
    name       varchar(30)              not null,
    job        varchar(40),
    bio        varchar(150),
    bio_link   varchar(500),
    created_at timestamp with time zone not null,
    updated_at timestamp with time zone not null
);

-- 소셜 링크: 종류마다 하나. 종류는 메인 시안(㉗-j3)의 GitHub·인스타그램이고 늘릴 때는 이 check와 SocialLinkType을 함께 바꾼다
create table profile_social_links
(
    user_id uuid         not null references profiles (user_id) on delete cascade,
    type    varchar(20)  not null check (type in ('GITHUB', 'INSTAGRAM')),
    url     varchar(500) not null,
    primary key (user_id, type)
);

-- 바꾸기 전 핸들. 놓은 지 30일 동안은 그 핸들로 찾으면 주인의 지금 프로필을 주고(옛 주소가 새 프로필로 이어진다) 다른 사람은 쓰지 못한다.
-- 30일이 지난 행은 무시하고, 같은 핸들을 다시 놓으면 덮어쓴다. 주인이 30일 안에 그 핸들을 되찾으면 지운다
create table handle_history
(
    handle      varchar(20) primary key,
    user_id     uuid                     not null references profiles (user_id) on delete cascade,
    released_at timestamp with time zone not null
);
create index handle_history_user_id_idx on handle_history (user_id);
