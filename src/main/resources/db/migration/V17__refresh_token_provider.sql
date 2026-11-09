-- refresh token에 세션을 연 로그인 제공자를 둔다(fixabley/dearby-server#56).
-- 로그인·refresh 응답(TokenPair)의 provider로 싣고 refresh로 회전할 때 새 행에 그대로 옮긴다.
-- 웹이 BFF 쿠키(dearby_provider)로 따로 들던 값을 서버가 주려는 것이다.
-- 값은 user_identities.provider와 같은 표기(APPLE·GOOGLE·DISCORD). 이미 있는 행은 어느 제공자로 열었는지 몰라
-- null로 두고 응답에는 "provider": null로 나간다(그 세션의 회전도 null을 잇는다). 추측해 채우지 않는다.
-- check 제약은 이름을 직접 적는다: 제공자가 늘어 다시 만들 때 이름으로 지운다(V15·V16처럼 자동 이름을 확인하지 않게)
alter table refresh_tokens
    add column provider varchar(20),
    add constraint refresh_tokens_provider_check check (provider in ('APPLE', 'GOOGLE', 'DISCORD'));
