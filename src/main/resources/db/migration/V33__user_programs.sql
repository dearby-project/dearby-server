-- 사용자가 여는 프로그램(fixabley/dearby-server#117 1단계, 2026-11-11 사용자 결정 1안, docs/api/program.md "여는 쪽(host)").
-- programs에 칸을 더하고 organization_id의 not null만 푼다(기존 행의 값은 바꾸지 않는다: 지금까지의 프로그램은 모두 조직이 연다).
-- 번호는 V32(활동 참여 방식, 같은 이슈의 다른 PR) 다음이다. 병합 순서가 바뀌면 다시 매긴다. 제약 이름은 직접 적는다
alter table programs
    alter column organization_id drop not null,
    -- 연 사람(사용자가 연 프로그램). 조직이 여는 프로그램은 null. 계정 행을 지우면(탈퇴 2년 뒤) 비운다: 그 프로그램은 공개 조회에서 빠진다
    add column opened_by       uuid,
    -- 공개 범위: PUBLIC은 발견(목록)에 나오고, LINK_ONLY는 링크(id)로만 열린다. 기존 행은 지금처럼 PUBLIC
    add column visibility      varchar(20) not null default 'PUBLIC',
    -- 운영자가 숨긴 시각(신고 · 어드민). 숨기면 공개 조회 어디에도 나오지 않는다
    add column hidden_at       timestamp with time zone,
    -- 소개 세 칸(둘째 시안 L②-d): 이런 분께 추천해요 · 미리 알면 좋아요 · 얻어 가는 것. 글 줄 목록이고 비우면 빈 배열
    add column recommended_for varchar(100)[] not null default '{}',
    add column good_to_know    varchar(100)[] not null default '{}',
    add column takeaways       varchar(100)[] not null default '{}',
    add constraint programs_opened_by_fkey foreign key (opened_by) references users (id) on delete set null,
    add constraint programs_host_check check (organization_id is null or opened_by is null),
    add constraint programs_visibility_check check (visibility in ('PUBLIC', 'LINK_ONLY'));
-- 사용자가 연 프로그램의 이름은 연 사람마다 하나(조직 프로그램의 programs_organization_name_key와 같은 규칙)
create unique index programs_opener_name_key on programs (opened_by, (lower(name) collate "C"))
    where organization_id is null;
