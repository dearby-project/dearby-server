-- 사용자 리소스 soft delete와 복구할 수 있는 탈퇴(2026-11-09 사용자 결정, fixabley/dearby-server#22). 규칙은 docs/api/auth.md "탈퇴와 복구"
-- 탈퇴하면 30일 동안 복구할 수 있다. 그 뒤 내용(프로필·프로젝트, 연결의 이메일·이름·사진)을 파기하고 최소 정보(계정 id, 연결된 로그인 식별자,
-- 핸들)는 탈퇴한 날부터 2년 둔다. 계정은 두고 하나만 지운 것(프로젝트, 연결 해제)은 30일 뒤 파기한다. 신고 기록은 만든 날부터 2년이다.
-- 정리는 하루 한 번 작업(RetentionScheduler)이 한다.
-- 탈퇴는 users.deleted_at만 찍는다: 프로필·프로젝트·기기 토큰은 그대로 두고 조회가 탈퇴한 주인의 것을 뺀다. 그래서 복구는 이 칸을 비우면 끝난다.
-- 탈퇴한 계정의 역할(DELETED)은 저장하지 않고 이 칸으로 정한다(User.grantedRoles)
alter table users
    add column deleted_at timestamp with time zone;

-- 연결된 로그인: 해제하거나 탈퇴 30일 뒤 떼어 내면 deleted_at을 찍고 로그인에 쓰지 않는다. 같은 소셜 계정으로 새로 가입·연결할 수 있게
-- 유일 키 (provider, subject)·(user_id, provider)는 지우지 않은 행에만 둔다(부분 유일 인덱스. 저장소가 이름으로 충돌을 가리므로 전의 이름을 잇는다).
-- 그러면 (provider, subject)로는 행 하나를 가리킬 수 없어 대리 키 id를 둔다. id는 도메인 id가 아니라 apple_tokens가 가리키는 저장용 키라 DB가 만든다
alter table apple_tokens
    drop constraint apple_tokens_provider_subject_fkey;
alter table user_identities
    drop constraint user_identities_pkey,
    drop constraint user_identities_user_id_provider_key,
    add column id         uuid not null default gen_random_uuid() primary key,
    add column deleted_at timestamp with time zone;
create unique index user_identities_provider_subject_key on user_identities (provider, subject) where deleted_at is null;
create unique index user_identities_user_id_provider_key on user_identities (user_id, provider) where deleted_at is null;

-- 애플 토큰은 연결 행(id)을 가리킨다. 연결이 살아 있는 상태를 벗어나면(해제·탈퇴·떼어 냄) 폐기를 시도하고 행을 지운다(AppleLoginProvider.revoke).
-- 연결 행을 실제로 지우면(2년 뒤) 함께 지워진다
alter table apple_tokens
    add column identity_id uuid references user_identities (id) on delete cascade;
update apple_tokens t
set identity_id = i.id
from user_identities i
where i.provider = t.provider
  and i.subject = t.subject;
alter table apple_tokens
    drop constraint apple_tokens_pkey,
    drop column provider,
    drop column subject,
    alter column identity_id set not null,
    add primary key (identity_id);

-- 프로필: 탈퇴 30일 뒤 내용을 파기한 시각. 행은 2년 동안 핸들을 쥐어 다른 사람이 쓰지 못하게 한다(옛 핸들 기록 대신, #17).
-- 파기하면 이름·직업·소개를 비우고 공개 여부를 끄며 딸린 소셜 링크·링크·연락처 행을 지운다
alter table profiles
    add column deleted_at timestamp with time zone,
    alter column name drop not null,
    add constraint profiles_content_check check (
        deleted_at is null and name is not null
            or deleted_at is not null and name is null and job is null and bio is null and not job_public and not bio_public
        );

-- 프로젝트: 지운 시각. 지운 프로젝트는 보이지 않고 30일 뒤 행을 지운다. 탈퇴한 계정의 프로젝트는 탈퇴 30일 뒤 지운다
alter table projects
    add column deleted_at timestamp with time zone;
