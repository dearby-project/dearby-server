-- 로고 자동 받기(fixabley/dearby-server#176, docs/api/organization.md "로고 자동 받기"): 홈페이지에서 받은 정사각 아이콘과 가로 로고.
-- 운영자가 올린 로고(logo_url)와 칸을 나눈다. PUT이 전체 바꾸기라 받은 logoUrl을 그대로 돌려보내면 자동 로고가 운영자 로고로 굳기 때문이다.
-- auto_logo_blocked는 지우기 요청을 받아 운영자가 막은 것이고, 받기 작업은 그 조직을 건너뛴다. 더하기만 한다
alter table organizations
    add column auto_icon_url              varchar(500),
    add column auto_icon_source_url       varchar(2000),
    add column auto_wide_logo_url         varchar(500),
    add column auto_wide_logo_source_url  varchar(2000),
    add column auto_logo_fetched_at       timestamp with time zone,
    add column auto_logo_blocked          boolean not null default false,
    add constraint organizations_auto_icon_url_check check (auto_icon_url ~ '^https://\S+$'),
    add constraint organizations_auto_wide_logo_url_check check (auto_wide_logo_url ~ '^https://\S+$'),
    add constraint organizations_auto_logo_blocked_check check (
        not auto_logo_blocked or num_nonnulls(auto_icon_url, auto_wide_logo_url) = 0);

-- 조직마다 받기 기록 한 행. 다시 돌리면 이 행이 있는 조직은 건너뛴다(아무것도 못 찾은 조직도 같은 사이트를 다시 긁지 않게).
-- 모양(icon · wide)마다 받은 이미지의 내용 해시(SHA-256)와 저장 키를 둔다. 같은 해시가 여러 조직에서 나오면 그 조직을 알아보게 하지
-- 못하므로 로고로 쓰지 않는다(outcome SHARED). 해시는 지우지 않는다: 나중에 같은 이미지가 또 나오면 바로 거르는 근거다
create table organization_logo_fetches
(
    organization_id   uuid                     not null,
    attempted_at      timestamp with time zone not null,
    outcome           varchar(20)              not null,
    icon_hash         varchar(64),
    icon_key          varchar(300),
    icon_source_url   varchar(2000),
    icon_method       varchar(20),
    wide_hash         varchar(64),
    wide_key          varchar(300),
    wide_source_url   varchar(2000),
    wide_method       varchar(20),
    constraint organization_logo_fetches_pkey primary key (organization_id),
    constraint organization_logo_fetches_organization_id_fkey
        foreign key (organization_id) references organizations (id) on delete cascade,
    constraint organization_logo_fetches_outcome_check check (outcome in (
        'FOUND', 'NOT_UPLOADED', 'NONE', 'ROBOTS', 'MOVED', 'ERROR', 'SHARED'))
);
create index organization_logo_fetches_icon_hash_idx on organization_logo_fetches (icon_hash);
create index organization_logo_fetches_wide_hash_idx on organization_logo_fetches (wide_hash);
