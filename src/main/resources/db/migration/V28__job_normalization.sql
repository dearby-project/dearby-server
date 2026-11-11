-- 직업 정규화(fixabley/dearby-server#139, docs/api/job-category.md · profile.md · organization.md).
--
-- !! 운영 데이터를 지우는 변경 !!
-- 2026-11-11 사용자 결정: 프로필의 자유 글 직업(profiles.job)을 모두 지운다(null). 직업 공개 여부(job_public)도 함께 끈다
-- (공개 여부는 이제 지금 상태 · 현직업 · 희망 직무 가운데 하나라도 있어야 켤 수 있고, 지운 뒤에는 셋 다 비어 있다).
-- 되돌리기는 배포 전 자동 DB 백업(scripts/deploy-prod.sh)으로만 할 수 있다. 칸 job은 남겨 두고 서버는 더 쓰지 않는다
-- (응답의 job은 늘 null, 요청의 job은 무시). 칸을 지우는 것은 웹 · 앱이 새 칸으로 옮긴 뒤 따로 한다.
--
-- 나머지는 새 표와 칸을 더한다. 기존 조직은 모두 확인된 조직이 된다. 제약 이름은 직접 적는다(저장소가 이름으로 가린다)

-- 직무 분류: 계층 나무 하나(조직의 상위 · 하위와 같은 모양). parent_id가 null이면 맨 위 단계(직군), 그 아래가 직무이고 더 깊은 단계도
-- 둘 수 있다(깊이는 막지 않고 순환은 서버가 막는다). 운영자가 관리한다. position은 형제 사이의 보일 순서(같으면 이름 순).
-- 아래 분류가 있는 분류는 지울 수 없다(parent_id 외래 키, 기본 no action)
create table job_categories
(
    id         uuid                             not null,
    parent_id  uuid,
    name       varchar(30) collate "ko-KR-x-icu" not null,
    position   integer                          not null,
    created_at timestamp with time zone         not null,
    constraint job_categories_pkey primary key (id),
    constraint job_categories_parent_id_fkey foreign key (parent_id) references job_categories (id),
    constraint job_categories_parent_id_check check (parent_id <> id),
    constraint job_categories_position_check check (position >= 0)
);
-- 같은 부모 아래(맨 위 단계끼리 포함) 같은 이름은 하나만(대소문자 무시). 정렬은 태그처럼 "C". 부모를 지울 때 외래 키가 찾는 열의 색인도 겸한다
create unique index job_categories_parent_name_key
    on job_categories (parent_id, (lower(name)) collate "C") nulls not distinct;

-- 초안 목록(#139 본문)을 두 단계로 넣는다. 이름 · 순서는 운영자가 API로 고친다
insert into job_categories (id, parent_id, name, position, created_at)
values (gen_random_uuid(), null, '개발', 0, now()),
       (gen_random_uuid(), null, '데이터 · AI', 1, now()),
       (gen_random_uuid(), null, '기획 · PM', 2, now()),
       (gen_random_uuid(), null, '디자인', 3, now()),
       (gen_random_uuid(), null, '마케팅 · 비즈니스', 4, now());

insert into job_categories (id, parent_id, name, position, created_at)
select gen_random_uuid(), g.id, j.name, j.position, now()
from (values ('개발', '프론트엔드', 0),
             ('개발', '백엔드', 1),
             ('개발', '풀스택', 2),
             ('개발', 'iOS', 3),
             ('개발', 'Android', 4),
             ('개발', '크로스플랫폼 앱', 5),
             ('개발', '게임', 6),
             ('개발', '임베디드 · 하드웨어', 7),
             ('개발', 'DevOps · 인프라', 8),
             ('개발', '보안', 9),
             ('개발', 'QA', 10),
             ('데이터 · AI', '데이터 분석', 0),
             ('데이터 · AI', '데이터 엔지니어', 1),
             ('데이터 · AI', '데이터 사이언티스트', 2),
             ('데이터 · AI', 'ML 엔지니어', 3),
             ('데이터 · AI', 'AI 리서처', 4),
             ('기획 · PM', 'PM', 0),
             ('기획 · PM', 'PO', 1),
             ('기획 · PM', '서비스 기획', 2),
             ('기획 · PM', '사업 기획', 3),
             ('디자인', '프로덕트 디자인', 0),
             ('디자인', 'UX 리서치', 1),
             ('디자인', '그래픽 · 브랜드', 2),
             ('디자인', '모션', 3),
             ('마케팅 · 비즈니스', '그로스 마케팅', 0),
             ('마케팅 · 비즈니스', '콘텐츠 마케팅', 1),
             ('마케팅 · 비즈니스', '영업 · 사업 개발', 2)) as j(group_name, name, position)
         join job_categories g on g.parent_id is null and g.name = j.group_name;

-- 조직의 확인 여부와 만든 사람. 지금 있는 조직(운영자가 만든 것)은 확인됨이다. 사용자가 현직업을 고르며 이름으로 더한 조직은
-- 미확인으로 시작하고 공개 조회에 나오지 않는다(docs/api/organization.md "미확인 조직"). 만든 사람은 탈퇴 30일 뒤 파기 작업이 비운다
-- (계정 행이 지워질 때도 on delete set null)
alter table organizations
    add column verified   boolean not null default true,
    add column created_by uuid,
    add constraint organizations_created_by_fkey foreign key (created_by) references users (id) on delete set null;
-- 기본값 true는 남긴다: 이 마이그레이션 뒤 옛 서버로 되돌려도 운영자의 조직 만들기(verified를 모르는 insert)가 확인된 조직으로 된다.
-- 지금 서버는 verified를 늘 적어 넣는다(사용자가 더하는 조직은 false)
-- 사용자가 같은 이름(대소문자 · 앞뒤 공백 무시)을 다시 넣으면 그 미확인 조직을 다시 쓴다. 확인된 조직끼리는 이름이 같아도 된다
create unique index organizations_unverified_name_key on organizations ((lower(name)) collate "C") where not verified;

-- 조직별 직업: 조직 × 직무 분류(어느 깊이든 하나)의 짝. 미리 채우지 않고 사용자가 현직업으로 고를 때 없으면 생긴다.
-- 학생처럼 직무가 없는 소속은 job_category_id가 null. 고른 사람이 없는 짝은 조직 · 분류를 지울 때 함께 지워지고(cascade),
-- 고른 사람이 있으면 profile_current_jobs 외래 키가 지우기를 막는다
create table organization_jobs
(
    id              uuid not null,
    organization_id uuid not null,
    job_category_id uuid,
    constraint organization_jobs_pkey primary key (id),
    constraint organization_jobs_organization_id_fkey foreign key (organization_id)
        references organizations (id) on delete cascade,
    constraint organization_jobs_job_category_id_fkey foreign key (job_category_id)
        references job_categories (id) on delete cascade,
    constraint organization_jobs_organization_job_key unique nulls not distinct (organization_id, job_category_id)
);
create index organization_jobs_job_category_id_idx on organization_jobs (job_category_id);

-- 현직업: 사용자가 고른 조직별 직업. position은 고른 순서(0부터). 고칠 때 지우고 다시 넣는다
create table profile_current_jobs
(
    user_id             uuid    not null,
    position            integer not null,
    organization_job_id uuid    not null,
    constraint profile_current_jobs_pkey primary key (user_id, position),
    constraint profile_current_jobs_user_id_fkey foreign key (user_id) references profiles (user_id) on delete cascade,
    constraint profile_current_jobs_organization_job_id_fkey foreign key (organization_job_id)
        references organization_jobs (id),
    constraint profile_current_jobs_user_organization_job_key unique (user_id, organization_job_id)
);
create index profile_current_jobs_organization_job_id_idx on profile_current_jobs (organization_job_id);

-- 희망 직무: 직무 분류(어느 깊이든) 하나씩. position은 고른 순서(0부터). 조상과 자손을 함께 고르면 서버가 자손만 남긴다.
-- 고른 분류는 지울 수 없다(외래 키, 기본 no action)
create table profile_desired_jobs
(
    user_id         uuid    not null,
    position        integer not null,
    job_category_id uuid    not null,
    constraint profile_desired_jobs_pkey primary key (user_id, position),
    constraint profile_desired_jobs_user_id_fkey foreign key (user_id) references profiles (user_id) on delete cascade,
    constraint profile_desired_jobs_job_category_id_fkey foreign key (job_category_id) references job_categories (id),
    constraint profile_desired_jobs_user_job_category_key unique (user_id, job_category_id)
);
create index profile_desired_jobs_job_category_id_idx on profile_desired_jobs (job_category_id);

-- 지금 상태: 재직 · 학생 · 무직 · 프리랜서(비워 둘 수 있다). 늘릴 때는 EmploymentStatus와 함께 바꾼다
alter table profiles
    add column employment_status varchar(20),
    add constraint profiles_employment_status_check
        check (employment_status in ('EMPLOYED', 'STUDENT', 'UNEMPLOYED', 'FREELANCE')),
    -- 내용을 파기한 프로필(V14 profiles_content_check)은 지금 상태도 비어 있다
    add constraint profiles_destroyed_employment_status_check check (deleted_at is null or employment_status is null);

-- 운영 데이터 삭제(위 머리 주석): 자유 글 직업을 비우고 직업 공개 여부를 끈다
update profiles
set job        = null,
    job_public = false
where job is not null
   or job_public;
