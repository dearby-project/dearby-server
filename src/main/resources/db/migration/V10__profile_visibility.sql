-- 공개용 프로필(2026-11-09 사용자 결정, fixabley/dearby-server#33). 항목·규칙은 docs/api/profile.md "공개용 프로필"
-- 교환 전 프로필(GET /v1/profiles/{handle}, 비로그인 포함)에 보일 항목을 사용자가 항목마다 켜고 끈다. 핸들·이름은 늘 보인다.
-- 켜고 끄는 항목: 직업(job_public), 소개(bio_public), 소셜 링크 각각과 링크 각각(is_public). 새로 넣은 항목은 비공개로 시작한다.
-- 지금 있는 행도 모두 비공개로 둔다. 그래서 지금까지 교환 전 프로필에 보이던 직업·소개도 켜기 전까지는 보이지 않는다.
-- 새 서버를 운영으로 돌린 날(2026-11-09)에 만든 마이그레이션이라 옮길 행이 거의 없다고 봤다. 배포 전에 운영 DB에서 직업·소개가 있는 프로필 수를 확인한다
alter table profiles
    add column job_public boolean not null default false,
    add column bio_public boolean not null default false;

alter table profile_social_links
    add column is_public boolean not null default false;

alter table profile_links
    add column is_public boolean not null default false;
