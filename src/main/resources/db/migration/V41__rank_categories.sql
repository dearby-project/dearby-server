-- 직급 분류(fixabley/dearby-server#225, docs/api/rank-category.md). 2026-11-12 사용자 결정: 직위는 조직이 아니고 직무와 나란한 직급 분류에 둔다.
-- 직무 분류(job_categories, V28 · 별칭 V33)와 같은 모양이다: 계층 나무 하나, 이름은 언어마다 {"ko", "en"}(한국어 필수, 영어 선택),
-- 검색용 별칭, 형제 사이의 순서. 운영자가 API로 관리하고 아직 아무 표도 이 표를 가리키지 않는다(프로필 연결은 후속).
-- 글의 길이 · 형식(30자까지, 한 줄, NFC)은 서버가 본다. 아래 분류가 있는 분류는 지울 수 없다(parent_id 외래 키, 기본 no action).
-- 처음 값은 맨 아래에 넣는다. 제약 이름은 직접 적는다(저장소가 이름으로 가린다)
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

-- 처음 값: 맨 위 갈래 "정부기관"과 그 아래 직급 35개(#225). #216이 정부기관 가져오기에서 뺀 직위 행의 이름을 일반 이름으로 묶은
-- 후보 목록(직위 이름 37개, 행 수와 예시 기관)에서 가져왔다. 순서는 행 수가 많은 순, 같으면 이름 순이다. 특보는 특별보좌관의 줄임말이고
-- 지사는 도지사와 같은 자리라 그 별칭으로 넣고 행 수를 합쳤다. 영어 이름은 후보 목록에 없어 넣지 않는다(운영자가 API로 더한다)
insert into rank_categories (id, parent_id, name, position, aliases, created_at)
values (gen_random_uuid(), null, jsonb_build_object('ko', '정부기관'), 0, '{}', now());

insert into rank_categories (id, parent_id, name, position, aliases, created_at)
select gen_random_uuid(), g.id, jsonb_build_object('ko', r.ko), r.position, r.aliases::text[], now()
from (values
             ('비서관', 0, '{}'),
             ('차장', 1, '{}'),
             ('정책보좌관', 2, '{}'),
             ('차관', 3, '{}'),
             ('부시장', 4, '{}'),
             ('부교육감', 5, '{}'),
             ('장관', 6, '{}'),
             ('위원장', 7, '{}'),
             ('청장', 8, '{}'),
             ('상임위원', 9, '{}'),
             ('교육감', 10, '{}'),
             ('부지사', 11, '{}'),
             ('보좌관', 12, '{}'),
             ('특별보좌관', 13, '{특보}'),
             ('수석', 14, '{}'),
             ('수석비서관', 15, '{}'),
             ('시장', 16, '{}'),
             ('도지사', 17, '{지사}'),
             ('부위원장', 18, '{}'),
             ('처장', 19, '{}'),
             ('실장', 20, '{}'),
             ('차관보', 21, '{}'),
             ('사무차장', 22, '{}'),
             ('대사', 23, '{}'),
             ('본부장', 24, '{}'),
             ('단장', 25, '{}'),
             ('비서실장', 26, '{}'),
             ('사무처장', 27, '{}'),
             ('감사위원', 28, '{}'),
             ('감찰관보', 29, '{}'),
             ('검찰총장', 30, '{}'),
             ('관장', 31, '{}'),
             ('사무총장', 32, '{}'),
             ('원장', 33, '{}'),
             ('차장검사', 34, '{}')) as r(ko, position, aliases)
         join rank_categories g on g.parent_id is null and g.name ->> 'ko' = '정부기관';
