-- 지원팀 문의(fixabley/dearby-server#70, docs/api/inquiry.md). 2026-11-10 사용자 결정: 비로그인도 보낼 수 있고,
-- 답은 운영자가 이메일로 직접 한다. 서버는 저장·관리자 목록·처리 표시만 한다. 신고(V6)와 같은 꼴의 따로 둔 도메인이다.
-- 보낸 사람(sender_id)은 로그인한 요청일 때만 있고, 보낸 사람·처리한 관리자의 사용자 행이 지워지면 그 id만 비운다.
-- 보관 기간은 아직 정하지 않았다(지우는 작업 없음). 제약 이름은 직접 적는다(저장소가 이름으로 가린다)
create table inquiries
(
    id          uuid                     not null,
    sender_id   uuid,                              -- 로그인한 요청이면 그 사용자. 비로그인이면 null
    email       varchar(254)             not null, -- 답장 받을 이메일. 앞뒤 공백을 지운 값
    content     varchar(2000)            not null, -- 문의 내용. 앞뒤 공백을 지운 값
    status      varchar(20)              not null,
    created_at  timestamp with time zone not null,
    reviewer_id uuid,
    reviewed_at timestamp with time zone,
    constraint inquiries_pkey primary key (id),
    constraint inquiries_sender_id_fkey foreign key (sender_id)
        references users (id) on delete set null,
    constraint inquiries_reviewer_id_fkey foreign key (reviewer_id)
        references users (id) on delete set null,
    constraint inquiries_status_check check (status in ('PENDING', 'RESOLVED', 'DISMISSED')),
    constraint inquiries_review_check check ((status = 'PENDING') = (reviewed_at is null))
);

-- 최신순 목록과 횟수 제한(최근 한 시간에 받은 문의 세기)이 함께 쓴다
create index inquiries_created_at_idx on inquiries (created_at desc, id desc);

-- 사용자 행을 지울 때 외래 키 동작(set null)이 찾는 열. 처리한 관리자(reviewer_id)는 몇 명뿐이라 두지 않는다
create index inquiries_sender_id_idx on inquiries (sender_id);
