-- 권한 모델(fixabley/dearby-server#136, docs/api/role.md): 역할(이름 + 권한 묶음)과 역할 부여(사용자 × 역할 × 범위).
-- 새 테이블 둘만 더하고 기존 테이블과 행은 바꾸지 않는다. 권한 목록은 서버가 정한 고정 목록이다(Permission).
-- 판정은 서버의 한 함수(AuthorityService)가 하고, 목록 조회용 SQL 판정(JooqAuthorityRepository)은 같은 규칙을 한 벌 더 둔 것이다.
-- 제약 이름은 직접 적는다(저장소가 이름으로 가린다)

-- 역할: 조직 · 프로그램 · 활동 가운데 한 곳에 정의하고 아래로 계승된다(조회로 계승, 복사하지 않는다).
-- 개설자 역할은 시스템 역할 한 줄이다(founder = true, 범위 없음, 권한은 늘 전체 목록이라 permissions는 빈 배열).
-- 범위 행을 지우면 거기 정의한 역할도 지워진다. 부여된 사람이 있는 역할 지우기는 서비스가 409(ROLE_IN_USE)로 막는다
create table roles
(
    id              uuid                     not null,
    organization_id uuid,
    program_id      uuid,
    activity_id     uuid,
    name            varchar(30)              not null,
    founder         boolean                  not null,
    -- 권한 키 목록(program.edit 등). 늘릴 때는 아래 check도 함께 바꾼다(programs_kind_check와 같다)
    permissions     varchar(40)[]            not null,
    created_at      timestamp with time zone not null,
    updated_at      timestamp with time zone not null,
    constraint roles_pkey primary key (id),
    constraint roles_organization_id_fkey foreign key (organization_id) references organizations (id) on delete cascade,
    constraint roles_program_id_fkey foreign key (program_id) references programs (id) on delete cascade,
    constraint roles_activity_id_fkey foreign key (activity_id) references activities (id) on delete cascade,
    -- 개설자는 범위가 없고 그 밖의 역할은 범위 하나에 정의한다
    constraint roles_scope_check check (num_nonnulls(organization_id, program_id, activity_id) = case when founder then 0 else 1 end),
    constraint roles_permissions_check check (permissions <@ array [
        'organization.edit', 'program.create', 'program.edit', 'activity.create', 'activity.edit',
        'participant.view', 'participant.decide', 'role.manage', 'role.assign',
        'notice.write', 'assignment.manage', 'submission.evaluate', 'activitySpace.manage'
        ]::varchar(40)[])
);
create index roles_organization_id_idx on roles (organization_id);
create index roles_program_id_idx on roles (program_id);
create index roles_activity_id_idx on roles (activity_id);
-- 개설자 역할은 하나뿐이다
create unique index roles_founder_key on roles (founder) where founder;

insert into roles (id, organization_id, program_id, activity_id, name, founder, permissions, created_at, updated_at)
values ('00000000-0000-0000-0000-00000000f0de', null, null, null, '개설자', true, '{}', now(), now());

-- 역할 부여: 그 사용자는 이 범위와 그 아래에서 역할의 권한을 갖는다(허용만, 여러 역할은 합집합).
-- 역할은 부여 범위나 그 위쪽 범위에 정의된 것이어야 한다(서비스가 본다). 계정 행이나 범위 행을 지우면 함께 지워진다
create table role_assignments
(
    id              uuid                     not null,
    user_id         uuid                     not null,
    role_id         uuid                     not null,
    organization_id uuid,
    program_id      uuid,
    activity_id     uuid,
    created_at      timestamp with time zone not null,
    constraint role_assignments_pkey primary key (id),
    constraint role_assignments_user_id_fkey foreign key (user_id) references users (id) on delete cascade,
    -- 관리자가 활동을 다른 프로그램으로 옮기면 옛 위쪽 역할의 부여가 남을 수 있어, 옛 프로그램을 지울 때 막히지 않게 함께 지운다
    constraint role_assignments_role_id_fkey foreign key (role_id) references roles (id) on delete cascade,
    constraint role_assignments_organization_id_fkey
        foreign key (organization_id) references organizations (id) on delete cascade,
    constraint role_assignments_program_id_fkey foreign key (program_id) references programs (id) on delete cascade,
    constraint role_assignments_activity_id_fkey foreign key (activity_id) references activities (id) on delete cascade,
    constraint role_assignments_scope_check check (num_nonnulls(organization_id, program_id, activity_id) = 1)
);
-- 같은 사람에게 같은 범위의 같은 역할은 하나만
create unique index role_assignments_key
    on role_assignments (user_id, role_id, organization_id, program_id, activity_id) nulls not distinct;
create index role_assignments_role_id_idx on role_assignments (role_id);
create index role_assignments_organization_id_idx on role_assignments (organization_id);
create index role_assignments_program_id_idx on role_assignments (program_id);
create index role_assignments_activity_id_idx on role_assignments (activity_id);
