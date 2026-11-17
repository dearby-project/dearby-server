-- 찜과 관심 있어요를 하나로(2026-11-17 사용자 결정, dearby-contracts DECISIONS.md · 02 "팔로우", docs/api/participation.md "찜").
-- 찜의 진실의 원천은 참가 기록의 담은 방식 BOOKMARKED(activity_participations.save_type)다. 맞춤 대기열의 "관심 있어요"(recommendation_signals의
-- LIKE)를 찜으로 옮기고 LIKE를 더는 저장하지 않는다. 찜한 때는 그 행의 updated_at이다(docs/api/participation.md "찜").
-- 활동마다 기록이 하나라 중복이 생기지 않는다:
--   담지 않음 + LIKE → 찜(처음 담은 때 · 찜한 때 = LIKE를 남긴 때)
--   캘린더에만 + LIKE → 찜(고른 구분은 그대로, 찜한 때 = 둘 가운데 늦은 때)
--   찜 + LIKE → 찜 그대로(찜한 때 = 둘 가운데 늦은 때)
--   지원함 + LIKE → 지원함 그대로(신청이 관심보다 강한 기록이다. LIKE는 버린다)

-- 담지 않은 활동의 LIKE: 찜 기록을 새로 넣는다
insert into activity_participations (user_id, activity_id, save_type, created_at, updated_at)
select s.user_id, s.activity_id, 'BOOKMARKED', s.created_at, s.created_at
from recommendation_signals s
where s.kind = 'LIKE'
on conflict (user_id, activity_id) do nothing;

-- 이미 기록이 있는 활동의 LIKE: 캘린더에만은 찜으로 올리고, 찜은 찜한 때를 늦은 쪽으로
update activity_participations p
set save_type  = 'BOOKMARKED',
    updated_at = greatest(p.updated_at, s.created_at)
from recommendation_signals s
where s.kind = 'LIKE'
  and s.user_id = p.user_id
  and s.activity_id = p.activity_id
  and p.save_type in ('CALENDAR_ONLY', 'BOOKMARKED');

delete
from recommendation_signals
where kind = 'LIKE';

alter table recommendation_signals
    drop constraint recommendation_signals_kind_check,
    add constraint recommendation_signals_kind_check check (kind in ('DISMISS', 'LESS_FIELD', 'HIDE_PROGRAM', 'INELIGIBLE',
                                                                     'COMPLETE', 'SKIP_EARLY', 'OPEN_DETAIL', 'REMOVE'));

-- 찜한 활동 목록(찜한 때의 최근 순)을 읽는 색인
create index activity_participations_bookmarked_idx on activity_participations (user_id, updated_at)
    where save_type = 'BOOKMARKED';
