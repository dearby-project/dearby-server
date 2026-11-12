-- 직급 분류(fixabley/dearby-server#225, docs/api/rank-category.md). 2026-11-12 사용자 결정: 직위는 조직이 아니고 직무와 나란한 직급 분류에 둔다.
-- 직무 분류(job_categories, V28 · 별칭 V33)와 같은 모양이다: 계층 나무 하나, 이름은 언어마다 {"ko", "en"}(한국어 필수, 영어 선택),
-- 검색용 별칭, 형제 사이의 순서. 운영자가 API로 관리하고 아직 아무 표도 이 표를 가리키지 않는다(프로필 연결은 후속).
-- 글의 길이 · 형식(30자까지, 한 줄, NFC)은 서버가 본다. 아래 분류가 있는 분류는 지울 수 없다(parent_id 외래 키, 기본 no action).
-- 처음 값은 넣지 않는다(직위 목록이 정해지면 후속 마이그레이션). 제약 이름은 직접 적는다(저장소가 이름으로 가린다)
create table rank_categories
(
    id         uuid                     not null,
    parent_id  uuid,
    name       jsonb                    not null,
    position   integer                  not null,
    aliases    text[]                   not null default '{}',
    created_at timestamp with time zone not null,
    constraint rank_categories_pkey primary key (id),
    constraint rank_categories_parent_id_fkey foreign key (parent_id) references rank_categories (id),
    constraint rank_categories_parent_id_check check (parent_id <> id),
    constraint rank_categories_position_check check (position >= 0),
    constraint rank_categories_name_check check (jsonb_typeof(name) = 'object' and jsonb_typeof(name -> 'ko') = 'string')
);
-- 같은 부모 아래(맨 위 단계끼리 포함) 같은 한국어 이름은 하나만(대소문자 무시). 부모를 지울 때 외래 키가 찾는 열의 색인도 겸한다
create unique index rank_categories_parent_name_key
    on rank_categories (parent_id, (lower(name ->> 'ko')) collate "C") nulls not distinct;
