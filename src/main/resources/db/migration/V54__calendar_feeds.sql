-- 캘린더 내보내기의 구독 주소(docs/api/calendar-feed.md, dearby-contracts product/02-states-policies.md "캘린더로 내보내기", #105).
-- 새 표 하나만 더한다. 기존 행은 바꾸지 않는다.
-- 회원마다 주소가 하나다(user_id가 기본 키). 주소에 든 토큰은 저장하지 않는다: 토큰은 서버만 가진 키와 id로 만들고(HMAC)
-- 여기에는 그 토큰의 SHA-256 해시(hex 64자)만 둔다. DB나 백업만으로는 주소를 알 수 없다.
--   id: 주소를 새로 만들 때마다 바뀌는 무작위 값. 토큰이 이 값에서 나오므로 바꾸면 이전 주소는 더 맞지 않는다
--   token_hash: 캘린더 앱이 부른 주소의 토큰을 이 값으로 찾는다
--   created_at: 지금 주소를 만든 시각(새로 만들면 바뀐다)
-- 계정 행을 지우면(탈퇴 2년 뒤) 함께 지워진다. 탈퇴한 계정의 주소는 그 전에도 조회가 users.deleted_at을 보고 거른다
create table calendar_feeds
(
    user_id    uuid                     not null,
    id         uuid                     not null,
    token_hash varchar(64)              not null,
    created_at timestamp with time zone not null,
    constraint calendar_feeds_pkey primary key (user_id),
    constraint calendar_feeds_token_hash_key unique (token_hash),
    constraint calendar_feeds_user_id_fkey foreign key (user_id) references users (id) on delete cascade
);
