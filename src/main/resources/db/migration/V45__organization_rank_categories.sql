-- 조직에서 쓸 직급(fixabley/dearby-server#231, docs/api/rank-category.md "조직에서 쓸 직급").
-- 2026-11-12 사용자 결정: "기업 · 학교 · 대학교에 직위를 할당해서 하위 조직들은 모두 참조 가능하게", 방식은 "종류에 붙이기".
-- 기업 · 학교 같은 묶음을 조직으로 만들지 않고 직급 묶음(맨 위 갈래)을 조직 종류의 기본값으로 잇는다. 특정 조직에 직급을 붙이면
-- 그 아래 조직 모두가 쓴다(자기 또는 가장 가까운 상위에 붙은 것, 없으면 종류 기본값). 둘 다 조직과 직급을 잇는 모듈(organizationrank)만 쓴다.
-- 번호가 V45인 까닭: Flyway 버전 44는 Kotlin 마이그레이션 OrganizationRegionFill(#228)이 쓴다(V43 주석).
-- 더하기만 한다(옛 서버는 두 표를 모른다). 제약 이름은 직접 적는다: 직급 저장소가 두 표의 직급 외래 키 이름으로 지우기를 409로 가린다

-- 종류 기본값: 종류마다 직급 노드 하나. 대학교 갈래(HIGHER_EDUCATION)는 학교 가운데 schoolCategory가 대학교 갈래인 것(단과대학 · 대학원 · 학과 포함),
-- SCHOOL은 그 밖의 학교다. 다섯 행뿐이라 직급 외래 키의 색인을 두지 않는다
create table rank_category_defaults
(
    kind             text not null,
    rank_category_id uuid not null,
    constraint rank_category_defaults_pkey primary key (kind),
    constraint rank_category_defaults_kind_check check (kind in ('GOVERNMENT', 'COMPANY', 'HIGHER_EDUCATION', 'SCHOOL', 'CLUB')),
    constraint rank_category_defaults_rank_category_id_fkey foreign key (rank_category_id) references rank_categories (id)
);

-- 조직에 붙인 직급: 조직마다 직급 노드 하나. 조직을 지우거나 합치면 함께 지워진다(조직 저장소는 이 표를 모른다).
-- 붙은 직급은 지울 수 없다(기본 no action). 직급 지우기가 외래 키를 찾는 색인을 함께 둔다
create table organization_rank_categories
(
    organization_id  uuid not null,
    rank_category_id uuid not null,
    constraint organization_rank_categories_pkey primary key (organization_id),
    constraint organization_rank_categories_organization_id_fkey foreign key (organization_id) references organizations (id) on delete cascade,
    constraint organization_rank_categories_rank_category_id_fkey foreign key (rank_category_id) references rank_categories (id)
);
create index organization_rank_categories_rank_category_id_idx on organization_rank_categories (rank_category_id);

-- 처음 값 1. 맨 위 갈래 대학교 · 학교 · 동아리(정부기관 0 · 회사 1 다음). 맨 위 단계에 같은 한국어 이름이 있으면 그것을 쓴다
insert into rank_categories (id, parent_id, name, position, aliases, created_at)
select gen_random_uuid(), null, jsonb_build_object('ko', g.ko, 'en', g.en), g.position, '{}', now()
from (values ('대학교', 'University', 2),
             ('학교', 'School', 3),
             ('동아리', 'Club', 4)) as g(ko, en, position)
where not exists (select 1 from rank_categories c where c.parent_id is null and lower(c.name ->> 'ko') = lower(g.ko));

-- 처음 값 2. 갈래마다 일반 직급, 서열 순(낮은 것부터). 이용자 대부분이 학생 · 사회 초년생이라 학교 · 대학교에 학생 신분을 맨 앞에 둔다.
-- 갈래 아래 같은 한국어 이름이 있으면 넣지 않는다(운영자가 먼저 넣은 노드는 그대로). 영어는 법령 공식 영문 번역(고등교육법 · 초중등교육법 ·
-- 교육공무원법, 한국법제연구원)과 대학 영문 누리집에서 확인한 표기만 넣고 없으면 넣지 않는다. 다른 공식 · 통용 표기는 별칭 끝에 둔다.
-- 30자를 넘는 표기(석박사통합과정 Integrated Master's and Ph.D. Student, 전문상담교사 Professional Counseling Teacher)는 쓰지 못해
-- 석박사통합과정은 영어 없음, 전문상담교사는 같은 법의 다른 표기 Specialized Counselor다. 표와 근거 주소는 PR 본문
insert into rank_categories (id, parent_id, name, position, aliases, created_at)
select gen_random_uuid(),
       g.id,
       jsonb_strip_nulls(jsonb_build_object('ko', r.ko, 'en', r.en)),
       r.position,
       r.aliases,
       now()
from (values ('대학교', '학부생', 'Undergraduate Student', 0, '{대학생}'::text[]),
             ('대학교', '석사과정', 'Master''s Student', 1, '{석사과정생,대학원생}'),
             ('대학교', '박사과정', 'Ph.D. Student', 2, '{박사과정생,Doctoral Student}'),
             ('대학교', '석박사통합과정', null, 3, '{통합과정}'),
             ('대학교', '학부연구생', 'Undergraduate Researcher', 4, '{}'),
             ('대학교', '박사후연구원', 'Postdoctoral Researcher', 5, '{포닥,포스닥}'),
             ('대학교', '연구원', 'Researcher', 6, '{}'),
             ('대학교', '조교', 'Teaching Assistant', 7, '{}'),
             -- 법령은 Instructor, 대학 누리집은 Lecturer가 더 많아 Lecturer를 이름으로
             ('대학교', '강사', 'Lecturer', 8, '{시간강사,Instructor}'),
             ('대학교', '연구교수', 'Research Professor', 9, '{}'),
             ('대학교', '겸임교수', 'Adjunct Professor', 10, '{}'),
             ('대학교', '초빙교수', 'Visiting Professor', 11, '{Invited Professor}'),
             ('대학교', '조교수', 'Assistant Professor', 12, '{}'),
             ('대학교', '부교수', 'Associate Professor', 13, '{}'),
             ('대학교', '교수', 'Professor', 14, '{정교수}'),
             ('대학교', '학과장', 'Department Chair', 15, '{학부장,Department Head}'),
             ('대학교', '학장', 'Dean', 16, '{}'),
             ('대학교', '대학원장', 'Dean of the Graduate School', 17, '{}'),
             ('대학교', '부총장', 'Vice President', 18, '{Executive Vice President}'),
             ('대학교', '총장', 'President', 19, '{}'),
             ('대학교', '직원', 'Staff', 20, '{교직원}'),
             ('학교', '학생', 'Student', 0, '{초등학생,중학생,고등학생}'),
             ('학교', '교사', 'Teacher', 1, '{교원}'),
             ('학교', '기간제교사', 'Short-term Teacher', 2, '{Fixed-term Teacher}'),
             ('학교', '보건교사', 'Health Teacher', 3, '{}'),
             ('학교', '사서교사', 'Librarian Teacher', 4, '{}'),
             ('학교', '영양교사', 'Nutrition Teacher', 5, '{}'),
             ('학교', '전문상담교사', 'Specialized Counselor', 6, '{상담교사}'),
             -- 법령 영문 표기다. 영국 영어의 head teacher는 교장이라 헷갈릴 수 있다
             ('학교', '수석교사', 'Head Teacher', 7, '{}'),
             ('학교', '교감', 'Assistant Principal', 8, '{Vice Principal}'),
             ('학교', '교장', 'Principal', 9, '{}'),
             ('학교', '행정실장', null, 10, '{}'),
             ('학교', '직원', 'Staff', 11, '{교직원}'),
             -- 동아리는 공식 기준이 없어 학생 단체의 통용 직함(President · Vice President · Member)만 넣는다
             ('동아리', '회원', 'Member', 0, '{부원,동아리원,멤버}'),
             ('동아리', '운영진', null, 1, '{임원,집행부}'),
             ('동아리', '팀장', null, 2, '{파트장}'),
             ('동아리', '총무', null, 3, '{}'),
             ('동아리', '부회장', 'Vice President', 4, '{}'),
             ('동아리', '회장', 'President', 5, '{대표}')) as r(branch, ko, en, position, aliases)
         join rank_categories g on g.parent_id is null and lower(g.name ->> 'ko') = lower(r.branch)
where not exists (select 1
                  from rank_categories c
                  where c.parent_id = g.id
                    and lower(c.name ->> 'ko') = lower(r.ko));

-- 처음 값 3. 다섯 갈래를 종류 기본값으로 잇는다(맨 위 단계의 한국어 이름으로 찾는다). 운영자가 갈래 이름을 바꿨으면 그 종류는 비워 둔다
insert into rank_category_defaults (kind, rank_category_id)
select d.kind, c.id
from (values ('GOVERNMENT', '정부기관'),
             ('COMPANY', '회사'),
             ('HIGHER_EDUCATION', '대학교'),
             ('SCHOOL', '학교'),
             ('CLUB', '동아리')) as d(kind, ko)
         join rank_categories c on c.parent_id is null and lower(c.name ->> 'ko') = lower(d.ko)
on conflict (kind) do nothing;
