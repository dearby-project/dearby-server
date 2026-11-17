-- 활동의 소개 글(docs/api/activity.md "소개", dearby-contracts product/01-domain.md "활동 공통"의 description, 2026-11-17).
-- 빈 값을 받는 새 칸 둘만 더한다. 기존 행은 null(소개 없음)이다. 이전 서버는 이 칸을 모르고 고치기(PUT)에서도 건드리지 않는다
alter table activities
    add column description            varchar(2000),
    add column description_source_url varchar(500);
