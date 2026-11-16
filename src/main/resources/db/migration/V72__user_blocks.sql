-- 회원 차단(dearby-contracts 02 "QR 교환"의 "차단한 상대와는 교환되지 않습니다", "참가자 목록에서 공유"의 "신고 · 차단한 상대에게는
-- 내 카드가 보이지 않습니다", "활동 안에서 팀 꾸리기"의 "차단한 상대에게서는 초대와 요청을 받지 않고", docs/api/block.md).
-- 새 표만 더한다(이전 서버는 이 표를 모른다). 계정 행이 지워지면 함께 지워진다
create table user_blocks
(
    blocker_id uuid                     not null references users (id) on delete cascade,
    blocked_id uuid                     not null references users (id) on delete cascade,
    created_at timestamp with time zone not null,
    primary key (blocker_id, blocked_id),
    check (blocker_id <> blocked_id)
);

-- 나를 차단한 사람을 찾는 쪽(상대 → 나)
create index user_blocks_blocked_id_idx on user_blocks (blocked_id);
