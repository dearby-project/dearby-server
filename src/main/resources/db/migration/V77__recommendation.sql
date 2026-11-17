-- 맞춤 대기열의 반응 신호와 오늘 고른 묶음(dearby-contracts 02 "맞춤 대기열의 추천", 2026-11-17 사용자 결정, docs/api/recommendation.md "저장").
-- 새 표만 더한다(이전 서버는 이 표를 모른다). (회원, 활동, 종류)마다 한 행이고 같은 신호가 다시 오면 시각만 새로 한다.
-- REMOVE는 회원이 보내지 않고 서버가 남긴다(내 활동에서 지움). LESS_FIELD는 덜 볼 분야(태그)를 함께 둔다.
-- 계정 · 활동 · 태그를 지우면 함께 지워진다. 탈퇴한 계정의 행은 탈퇴 30일 뒤 하루 한 번 파기 작업이 지운다
create table recommendation_signals
(
    user_id     uuid                     not null references users (id) on delete cascade,
    activity_id uuid                     not null references activities (id) on delete cascade,
    kind        varchar(20)              not null,
    tag_id      uuid references tags (id) on delete cascade,
    created_at  timestamp with time zone not null,
    primary key (user_id, activity_id, kind),
    constraint recommendation_signals_kind_check check (kind in ('LIKE', 'DISMISS', 'LESS_FIELD', 'HIDE_PROGRAM',
                                                                 'INELIGIBLE', 'COMPLETE', 'SKIP_EARLY', 'OPEN_DETAIL',
                                                                 'REMOVE')),
    constraint recommendation_signals_tag_check check ((kind = 'LESS_FIELD') = (tag_id is not null))
);

-- 활동 · 태그를 지울 때 외래 키가 찾는 열
create index recommendation_signals_activity_id_idx on recommendation_signals (activity_id);
create index recommendation_signals_tag_id_idx on recommendation_signals (tag_id) where tag_id is not null;

-- 오늘(서울) 고른 맞춤 대기열(예전 dearby-api V52 discovery_queue와 같은 모양). 하루 동안 같은 순서로 이어 보고, "더 받기"는 같은 날짜 뒤
-- position으로 이어 붙인다. 지난 날짜는 그 회원의 새 묶음을 만들 때 지운다. 이유는 고른 때의 글을 그대로 둔다(점수는 두지 않는다)
create table discover_queue_items
(
    user_id     uuid                     not null references users (id) on delete cascade,
    queue_date  date                     not null,
    position    smallint                 not null,
    activity_id uuid                     not null references activities (id) on delete cascade,
    reasons     text[]                   not null,
    created_at  timestamp with time zone not null,
    primary key (user_id, queue_date, position)
);

create index discover_queue_items_activity_id_idx on discover_queue_items (activity_id);
