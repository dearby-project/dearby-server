-- 직급 분류 보강과 프로필 연결(fixabley/dearby-server#227, docs/api/rank-category.md · docs/api/profile.md "직업").
-- 2026-11-12 사용자 결정(담당 제안 승인): "제안 좋아 그렇게 해줘. 영어도 있으면 넣어줘".
--  1. 정부기관 갈래와 그 아래 직급(V41)의 영어 이름. 정부 부처 · 기관 영문 누리집에서 확인한 표기만 넣고, 기관마다 다르면 가장 널리 쓰는
--     일반형을 고른다. 근거가 약한 7개(수석, 실장, 본부장, 단장, 감찰관보, 관장, 원장)는 넣지 않는다(영어 없음). 표와 근거 주소는 #227의 PR 본문.
--  2. 회사 갈래와 한국 기업의 일반 직급(서열 순), 연구직 · 수평 직급 선임 · 책임.
--  3. 현직업 행에 고른 직급(어느 깊이든 하나, 비울 수 있음). V41 주석의 "아직 아무 표도 이 표를 가리키지 않는다"는 이 마이그레이션부터 아니다.
-- 노드는 V33처럼 부모 아래 한국어 이름(대소문자 무시)으로 찾는다. 운영자가 API로 고쳤을 수 있어서다. 다시 돌려도 결과가 같다.

-- 1. 영어 이름: 영어가 아직 없는 노드만 채운다(저장소는 영어 없음을 키 없음으로 쓴다). 운영자가 먼저 넣은 영어는 덮지 않는다.
-- extra는 기관마다 다른 공식 표기로, 같은 때에 검색용 별칭 끝에 더한다(이미 있는 별칭은 대소문자 무시로 건너뛴다)
update rank_categories c
set name    = c.name || jsonb_build_object('en', v.en),
    aliases = c.aliases || array(select a
                                 from unnest(v.extra) a
                                 where lower(a) <> all (select lower(x) from unnest(c.aliases) x))
from (values ('정부기관', 'Government', '{}'::text[])) as v(ko, en, extra)
where c.parent_id is null
  and lower(c.name ->> 'ko') = lower(v.ko)
  and not (c.name ? 'en');

update rank_categories c
set name    = c.name || jsonb_build_object('en', v.en),
    aliases = c.aliases || array(select a
                                 from unnest(v.extra) a
                                 where lower(a) <> all (select lower(x) from unnest(c.aliases) x))
from (values ('비서관', 'Secretary', '{}'::text[]),
             ('차장', 'Vice Commissioner', '{Vice Administrator}'),
             ('정책보좌관', 'Policy Advisor', '{}'),
             ('차관', 'Vice Minister', '{}'),
             ('부시장', 'Vice Mayor', '{}'),
             ('부교육감', 'Vice Superintendent', '{Deputy Superintendent}'),
             ('장관', 'Minister', '{}'),
             ('위원장', 'Chairperson', '{Chairman}'),
             ('청장', 'Commissioner', '{Administrator}'),
             ('상임위원', 'Standing Commissioner', '{}'),
             ('교육감', 'Superintendent', '{Superintendent of Education}'),
             ('부지사', 'Vice Governor', '{}'),
             ('보좌관', 'Advisor', '{}'),
             ('특별보좌관', 'Special Advisor', '{}'),
             ('수석비서관', 'Senior Secretary', '{}'),
             ('시장', 'Mayor', '{}'),
             ('도지사', 'Governor', '{}'),
             ('부위원장', 'Vice Chairperson', '{Vice Chairman}'),
             ('처장', 'Minister', '{}'),
             ('차관보', 'Deputy Minister', '{}'),
             ('사무차장', 'Deputy Secretary General', '{}'),
             ('대사', 'Ambassador', '{}'),
             ('비서실장', 'Chief of Staff', '{}'),
             ('사무처장', 'Secretary General', '{}'),
             ('감사위원', 'Commissioner', '{}'),
             ('검찰총장', 'Prosecutor General', '{}'),
             ('사무총장', 'Secretary General', '{}'),
             ('차장검사', 'Deputy Chief Prosecutor', '{}')) as v(ko, en, extra)
         join rank_categories g on g.parent_id is null and lower(g.name ->> 'ko') = '정부기관'
where c.parent_id = g.id
  and lower(c.name ->> 'ko') = lower(v.ko)
  and not (c.name ? 'en');

-- 2. 회사 갈래: 맨 위 단계에 같은 이름이 없을 때만 넣는다. 정부기관(position 0) 다음이다
insert into rank_categories (id, parent_id, name, position, aliases, created_at)
select gen_random_uuid(), null, jsonb_build_object('ko', '회사', 'en', 'Company'), 1, '{}', now()
where not exists (select 1 from rank_categories where parent_id is null and lower(name ->> 'ko') = '회사');

-- 회사 직급: 회사 갈래 아래 같은 한국어 이름이 없을 때만 넣는다(운영자가 먼저 넣은 노드는 그대로 둔다).
-- 0부터 14는 서열 순(낮은 것부터)이다. 대표이사는 사장 · 부회장 · 회장이 함께 맡는 자리라 엄밀한 서열은 아니지만 흔히 사장 위에 둔다.
-- 15 선임 · 16 책임은 대리 · 과장, 차장 · 부장을 합친 수평 직급이고(LG전자 2017 등) 연구직의 선임연구원 · 책임연구원을 별칭으로 둔다.
-- 일반 직급 표에 섞지 않고 끝에 둔다. 영어는 통용 표기이고 선임 · 책임은 통용 영어가 없어 넣지 않는다
insert into rank_categories (id, parent_id, name, position, aliases, created_at)
select gen_random_uuid(),
       g.id,
       case when r.en is null then jsonb_build_object('ko', r.ko) else jsonb_build_object('ko', r.ko, 'en', r.en) end,
       r.position,
       r.aliases,
       now()
from (values ('인턴', 'Intern', 0, '{인턴사원}'::text[]),
             ('사원', 'Staff', 1, '{직원,신입사원,평사원}'),
             ('주임', 'Senior Staff', 2, '{}'),
             ('대리', 'Assistant Manager', 3, '{}'),
             ('과장', 'Manager', 4, '{}'),
             ('차장', 'Deputy General Manager', 5, '{}'),
             ('부장', 'General Manager', 6, '{}'),
             ('이사', 'Director', 7, '{}'),
             ('상무', 'Vice President', 8, '{상무이사}'),
             ('전무', 'Senior Vice President', 9, '{전무이사}'),
             ('부사장', 'Executive Vice President', 10, '{}'),
             ('사장', 'President', 11, '{}'),
             ('대표이사', 'Chief Executive Officer', 12, '{대표,CEO}'),
             ('부회장', 'Vice Chairman', 13, '{}'),
             ('회장', 'Chairman', 14, '{}'),
             ('선임', null, 15, '{선임연구원}'),
             ('책임', null, 16, '{책임연구원}')) as r(ko, en, position, aliases)
         join rank_categories g on g.parent_id is null and lower(g.name ->> 'ko') = '회사'
where not exists (select 1
                  from rank_categories c
                  where c.parent_id = g.id
                    and lower(c.name ->> 'ko') = lower(r.ko));

-- 3. 현직업의 직급: 고른 직급 분류(없으면 null). 고른 사람이 있는 직급은 지울 수 없다(기본 no action, 저장소가 409 RANK_CATEGORY_IN_USE로
-- 바꾼다). 직무처럼 조직별 직업(organization_jobs, 조직 × 직무 짝)에 두지 않고 사람의 현직업 행에 둔다: 같은 조직 · 직무에서도 사람마다
-- 직급이 다르다. 직급 지우기가 외래 키를 찾는 색인을 함께 둔다. 옛 서버로 되돌리면 현직업을 고칠 때 직급이 지워질 뿐 깨지지 않는다
alter table profile_current_jobs
    add column rank_category_id uuid,
    add constraint profile_current_jobs_rank_category_id_fkey foreign key (rank_category_id) references rank_categories (id);
create index profile_current_jobs_rank_category_id_idx on profile_current_jobs (rank_category_id);
