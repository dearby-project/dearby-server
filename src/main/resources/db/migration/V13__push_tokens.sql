-- 알림 받을 기기(2026-11-09 사용자 결정, fixabley/dearby-server#53). 규칙은 docs/api/notification.md
-- 기기(웹 브라우저·Android·iOS)마다 Firebase Cloud Messaging(FCM) 등록 토큰 하나를 둔다. 한 사용자에게 여러 개가 있을 수 있고
-- 토큰 하나는 한 사용자에게만 있다: 같은 토큰이 다른 사용자로 다시 등록되면(같은 기기에서 다른 계정으로 로그인) 그 사용자에게 옮긴다.
-- id는 지우기 주소(DELETE /v1/push-tokens/{id})에 쓴다. 토큰을 주소에 넣으면 접근 기록에 남아서다.
-- token 길이는 FCM이 정해 두지 않았다. 지금 토큰(160자 안팎)보다 넉넉하게 잡았다(PushToken.MAX_TOKEN_LENGTH와 같다).
-- registered_at은 클라이언트가 마지막으로 올린 시각이다(FCM 권장: 오래된 토큰을 가리는 기준). FCM이 그 토큰을 거절하면(UNREGISTERED 등) 지운다
create table push_tokens
(
    id            uuid primary key,
    token         varchar(1024)            not null unique,
    user_id       uuid                     not null references users (id) on delete cascade,
    platform      varchar(20)              not null check (platform in ('WEB', 'ANDROID', 'IOS')),
    registered_at timestamp with time zone not null
);
create index push_tokens_user_id_idx on push_tokens (user_id);
