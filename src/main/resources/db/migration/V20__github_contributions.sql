-- GitHub 저장소의 내 기여 수(fixabley/dearby-server#84, docs/api/project.md "기여 수").
-- 서버가 GitHub에서 받아 돌려준, 그 사용자가 연결한 GitHub 계정의 커밋 수·이슈 수·PR 수를 확인 기록과 같은 방식으로 남긴다:
-- (사용자, 출처 GITHUB_CONTRIBUTION, 소문자로 바꾼 소유자/저장소의 해시, 센 시각 = verified_at)에 숫자 셋.
-- 저장소 목록의 기록(GITHUB)과 출처를 나눈다: 목록에 없던 공개 저장소도 셀 수 있고, 다시 받은 목록이 센 숫자를 지우지 않는다.
-- 두 기록이 함께 프로젝트를 저장할 때 저장소의 역할과 verified를 정한다(docs/api/project.md "저장소의 역할").
-- 숫자를 얻지 못한 칸은 null이다. 다른 출처의 행은 셋 다 null이다. owned에는 그 저장소의 소유 계정이 연결한 GitHub 계정이었는지를 둔다. 7일 뒤 지우는 것도 확인 기록과 같다
alter table verified_items
    add column commit_count       integer,
    add column issue_count        integer,
    add column pull_request_count integer;

alter table verified_items
    drop constraint verified_items_verified_source_check;
alter table verified_items
    add constraint verified_items_verified_source_check
        check (verified_source in ('PLAY_CONSOLE', 'APP_STORE_CONNECT', 'GITHUB', 'GITHUB_CONTRIBUTION'));

-- 프로젝트에 저장한 저장소의 기여 수와 센 시각. 프로젝트를 저장할 때 위 기록에서 옮긴다(클라이언트가 보낸 숫자는 받지 않는다).
-- 이전에 저장한 저장소와 세지 않은 저장소는 모두 null이다
alter table project_github_repositories
    add column commit_count       integer,
    add column issue_count        integer,
    add column pull_request_count integer,
    add column counted_at         timestamp with time zone;

-- 저장소의 역할은 사용자가 고르지 않고 서버가 정한다(2026-11-10 결정). 정하지 못한 저장소는 역할이 없다(null).
-- 이전에 사용자가 고른 역할로 저장한 행은 그대로 둔다
alter table project_github_repositories
    alter column repository_role drop not null;

-- verified의 뜻이 "서버가 받은 목록에 있었다"(V19)에서 "서버가 역할을 확인했다"로 바뀌었다.
-- 옛 뜻으로 붙은 true가 새 뜻으로 읽히지 않게 이미 저장된 행의 verified를 모두 내린다(역할 값은 그대로 둔다).
-- 다시 세고 프로젝트를 저장하면 새 규칙으로 붙는다
update project_github_repositories
set verified = false
where verified;
