-- 접속 링크 "모두에게 공개"(dearby-contracts product/02-states-policies.md "장소와 온라인", docs/api/activity.md "접속 링크 공개").
-- 끄면(기본) 일정 · 회차 · 시간표 항목의 접속 링크는 확정된 참가자(대상 트랙에 드는)와 고칠 수 있는 사람에게만 실린다.
-- 바깥에서 지원받는 활동(EXTERNAL: 수집한 활동 · 옛 Dearby에서 가져온 활동)은 원문에 공개된 링크만 적고 이 서버가 참가 확정을 모르므로
-- 지금처럼 모두에게 보이게 켜 둔다. 호스트가 끌 수 있다. 이전 서버는 이 칸을 모르고 쓰지 않는다(기본값으로 들어간다)
alter table activities
    add column online_links_public boolean not null default false;

update activities
set online_links_public = true
where join_mode = 'EXTERNAL';
