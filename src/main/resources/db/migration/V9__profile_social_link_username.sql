-- 소셜 링크 개편(2026-11-09 사용자 결정, fixabley/dearby-server#20). 항목·규칙은 docs/api/profile.md "소셜 링크"
-- 주소 대신 그 서비스의 사용자 이름을 저장하고 주소(도메인)는 클라이언트가 붙인다(예: linkedin.com/in/{사용자 이름}).
-- 종류: GitHub는 GitHub 연결(OAuth)로만 넣고 GitHub 사용자 id(external_id)를 함께 둔다. LinkedIn·Behance·Pinterest는 사용자 이름을 입력받는다.
-- Notion은 사용자 이름 대신 페이지 주소(url)를 받고 서버는 형식만 본다("노션은 링크 추가하면 링크 검증만 하자").
-- 인스타그램은 프로필에서 빼고 명함 연락처로 옮긴다(#32).
-- 지금 있는 행은 새 모양으로 옮길 수 없어 표를 다시 만든다: GITHUB 행은 사용자가 입력한 주소라 연결로 확인한 계정이 아니고, INSTAGRAM은 종류에서 빠진다.
-- 새 서버를 운영으로 돌린 날(2026-11-09)에 만든 마이그레이션이다. 배포 전에 운영 DB의 profile_social_links 행 수를 확인한다(지워지는 행)
drop table profile_social_links;

-- username 길이는 사용자 이름을 받는 서비스 가운데 가장 긴 LinkedIn(100자)에, url은 링크(profile_links)와 같은 500자에 맞췄다.
-- 서비스마다의 형식은 서버(SocialLinkType)가 확인한다. Notion 행에만 url이 있고 username이 없다.
-- external_id는 연결 종류의 그 서비스 계정 id다(GitHub 사용자 id, 숫자지만 문자열로 둔다). 입력 종류는 비워 둔다
create table profile_social_links
(
    user_id     uuid        not null references profiles (user_id) on delete cascade,
    type        varchar(20) not null check (type in ('GITHUB', 'LINKEDIN', 'BEHANCE', 'PINTEREST', 'NOTION')),
    username    varchar(100),
    url         varchar(500),
    external_id varchar(100),
    primary key (user_id, type),
    check ((type = 'NOTION') = (url is not null)),
    check ((type = 'NOTION') = (username is null)),
    check ((type = 'GITHUB') = (external_id is not null))
);
