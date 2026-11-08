-- 2026-11-09 사용자 결정: 프로젝트는 user·profile과 별개 도메인이다. 주인 사용자(users)만 참조하고 profile과는 서로 참조하지 않는다.
-- 1단계(fixabley/dearby-server#10): 이름·작업 기간·관련 앱(링크로만)·GitHub 저장소(사용자가 고른 역할)·순서.
-- 관련 앱의 콘솔 확인(App Store Connect·Play Console), 아이콘 복사 저장, 저장소 확인(GitHub 연결)은 2단계다.
-- 사용자를 지우면 프로젝트가, 프로젝트를 지우면 딸린 관련 앱·저장소가 함께 지워진다(on delete cascade).
-- 고치기는 통째 저장이라 관련 앱·저장소는 지우고 다시 넣는다. 그래서 따로 id 없이 프로젝트 안 순서(position)가 키다

-- 연·월은 그달 1일의 date로 둔다(정렬·비교가 되고 끝이 없으면 진행 중)
create table projects
(
    id          uuid primary key,
    user_id     uuid                     not null references users (id) on delete cascade,
    name        varchar(100)             not null,
    period_from date                     not null check (extract(day from period_from) = 1),
    period_to   date check (extract(day from period_to) = 1),
    position    integer                  not null, -- 내 프로젝트 목록 순서(작을수록 앞). 만들면 맨 뒤
    created_at  timestamp with time zone not null,
    updated_at  timestamp with time zone not null,
    check (period_to >= period_from)
);
create index projects_user_id_position_idx on projects (user_id, position);

-- 관련 앱(1단계는 링크로만 넣는다). 링크 종류는 주소의 호스트로 정하고 플랫폼은 종류에서 정한다.
-- 플랫폼을 따로 두는 것은 2단계 콘솔로 불러온 앱(링크 종류가 없을 수 있다)도 같은 칸을 쓰게 하려는 것이다.
--   APP_STORE: 공개 조회(iTunes lookup)로 이름·아이콘 주소(원격)·개발자를 채우고, 조회되면 출시(released true)
--   GOOGLE_PLAY·WEB: 사용자가 넣은 이름만 둔다(released null: 알 수 없음)
-- 링크로 넣은 앱은 모두 직접 입력(app_source LINK)이다. 2단계에서 콘솔로 불러온 앱의 값을 더한다
create table project_related_apps
(
    project_id    uuid          not null references projects (id) on delete cascade,
    position      integer       not null,
    app_link_type varchar(20)   not null check (app_link_type in ('APP_STORE', 'GOOGLE_PLAY', 'WEB')),
    app_platform  varchar(20)   not null check (app_platform in ('IOS', 'ANDROID', 'WEB')),
    url           varchar(1000) not null, -- 저장할 모양으로 바꾼 주소(App Store는 앱 번호, Google Play는 패키지 이름만 남긴다)
    name          varchar(200)  not null,
    icon_url      varchar(1000),
    developer     varchar(200),
    released      boolean,
    app_source    varchar(20)   not null check (app_source in ('LINK')),
    primary key (project_id, position)
);

-- GitHub 저장소: 소유자/저장소와 사용자가 고른 내 역할
create table project_github_repositories
(
    project_id      uuid         not null references projects (id) on delete cascade,
    position        integer      not null,
    full_name       varchar(140) not null, -- 소유자(39자까지)/저장소(100자까지)
    repository_role varchar(20)  not null check (repository_role in ('OWNER', 'CONTRIBUTOR')),
    primary key (project_id, position)
);
