-- 2026-11-09 사용자 결정: "사칭 핸들은 어쩔 수 없어. 단 신고할 수 있게 하자." 신고는 user·profile과 따로 둔 도메인이다
-- (report가 user·profile을 한 방향으로 참조하고 user·profile은 report를 모른다). 항목·규칙은 docs/api/report.md.
-- 같은 날 사용자 결정: 신고 주소는 /v1/reports/{도메인}으로 통일한다. 무엇을 신고하는지(report_domain)와 그 대상의 id(target_id)를 두고,
-- target_id는 여러 도메인의 행을 가리키므로 외래 키를 두지 않는다. 대상이 지워지거나 바뀌어도 알아보게 신고 시점의 표시 이름(프로필은 핸들)을 남긴다.
-- 1단계(fixabley/dearby-server#19): 도메인은 프로필(PROFILE) 하나. 로그인한 사용자의 신고, 관리자의 목록과 처리 표시(처리함·기각).
-- 프로필 숨기기·핸들 회수 같은 조치와 알림은 다음 단계다.
-- 보관(2026-11-09 사용자 결정, #22): 신고 기록은 만든 날부터 2년 둔다(지우는 작업은 #22에서 만든다). 신고한 사람이나 대상이 탈퇴해도 행은 남는다.
-- 신고한 사람·처리한 관리자의 사용자 행이 실제로 지워지면 그 id만 비운다(on delete set null)
create table reports
(
    id                  uuid primary key,
    report_domain       varchar(20)              not null check (report_domain in ('PROFILE')),
    target_id           uuid                     not null, -- 신고한 도메인 행의 id(프로필은 사용자 id). 외래 키 없음
    target_display_name varchar(100)             not null, -- 신고 시점에 사람이 알아보는 이름(프로필은 그때의 지금 핸들)
    reporter_id         uuid references users (id) on delete set null,
    reason              varchar(20)              not null check (reason in ('IMPERSONATION', 'SPAM', 'INAPPROPRIATE', 'OTHER')),
    detail              varchar(500),                      -- 앞뒤 공백을 지우고 비면 null
    status              varchar(20)              not null check (status in ('PENDING', 'RESOLVED', 'DISMISSED')),
    created_at          timestamp with time zone not null,
    reviewer_id         uuid references users (id) on delete set null,
    reviewed_at         timestamp with time zone,
    check ((status = 'PENDING') = (reviewed_at is null))
);

-- 같은 사람이 같은 대상을 처리 전에 다시 신고하지 못하게 한다. 동시에 보내도 하나만 남고(저장소가 409로 바꾼다) 처리한 뒤에는 다시 신고할 수 있다.
-- 신고한 사람의 행이 지워져 reporter_id가 null인 행끼리는 겹쳐도 된다(null은 서로 다른 값으로 본다)
create unique index reports_pending_key on reports (reporter_id, report_domain, target_id) where status = 'PENDING';

-- 사용자 행을 지울 때 외래 키 동작(set null)이 찾는 열. 처리한 관리자(reviewer_id)는 몇 명뿐이라 두지 않는다
create index reports_reporter_id_idx on reports (reporter_id);
