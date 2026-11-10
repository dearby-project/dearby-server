-- 불러온 항목의 확인 기록(fixabley/dearby-server#82, docs/api/project.md "확인 기록").
-- 서버가 바깥에서 목록을 받아 돌려줄 때(Play Console·App Store Connect의 내 앱, GitHub 저장소 목록·가져오기) 돌려준 항목마다
-- (사용자, 출처, 항목 키, 확인 시각)을 남긴다. 프로젝트를 저장할 때 이 기록과 맞는 항목에만 확인 값을 붙인다(클라이언트가 보낸 값은 믿지 않는다).
-- 증명하는 것은 "그 시점에 그 계정·키로 그 항목에 접근할 수 있었다"까지다. 유효 기간은 두지 않는다.
--   PLAY_CONSOLE: 패키지 이름. APP_STORE_CONNECT: 앱 번호. GITHUB: 소문자로 바꾼 소유자/저장소(GitHub 이름은 대소문자를 가리지 않는다)
-- owned는 GitHub 목록의 owned(저장소 소유자가 연결한 계정인지)이고 앱은 null이다. 같은 항목을 다시 받으면 owned와 시각을 새로 한다.
-- 사용자를 지우면 함께 지워지고(on delete cascade), 탈퇴한 계정의 기록은 탈퇴 30일 뒤 하루 한 번 작업이 지운다
create table verified_items
(
    user_id         uuid                     not null,
    verified_source varchar(20)              not null,
    item_key        varchar(200)             not null,
    owned           boolean,
    verified_at     timestamp with time zone not null,
    constraint verified_items_pkey primary key (user_id, verified_source, item_key),
    constraint verified_items_user_id_fkey foreign key (user_id)
        references users (id) on delete cascade,
    constraint verified_items_verified_source_check
        check (verified_source in ('PLAY_CONSOLE', 'APP_STORE_CONNECT', 'GITHUB'))
);

-- 관련 앱을 넣은 방법에 콘솔로 불러온 앱의 값을 더한다(V5의 이름 없는 check는 PostgreSQL 기본 이름이다)
alter table project_related_apps
    drop constraint project_related_apps_app_source_check;
alter table project_related_apps
    add constraint project_related_apps_app_source_check
        check (app_source in ('LINK', 'PLAY_CONSOLE', 'APP_STORE_CONNECT'));

-- GitHub 저장소 목록에서 확인한 저장소인지. 이전에 저장한 저장소는 확인하지 않은 것이다
alter table project_github_repositories
    add column verified boolean not null default false;
