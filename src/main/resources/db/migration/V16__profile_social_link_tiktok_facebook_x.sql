-- 소셜 링크 종류에 TikTok·Facebook·X를 더한다(fixabley/dearby-server#61·#63·#64). 항목·형식은 docs/api/profile.md "소셜 링크".
-- TikTok: 2026-11-09 사용자 결정 "지금은 직접 입력, 연결은 나중에". Facebook: 2026-11-10 사용자 요청 "SNS에 페이스북 틱톡도 추가해주세요".
-- X: 2026-11-10 사용자 요청 "x 링크도 추가해줘".
-- 셋 다 사용자 이름을 입력받는 종류라 username만 두고 url·external_id는 비운다(Facebook은 사용자 이름이 없으면 숫자 사용자 ID).
-- V9의 나머지 check(Notion만 url, GitHub만 external_id)는 그대로 맞는다. 합쳐진 V15는 고치지 않고 종류 check를 다시 만든다.
-- 제약 이름은 V15가 다시 만든 이름이고 코드 생성 DB에서 확인했다. 이름이 다르면 drop이 실패해 앱이 뜨지 않는다(if exists를 쓰지 않는다)
alter table profile_social_links
    drop constraint profile_social_links_type_check,
    add constraint profile_social_links_type_check
        check (type in ('GITHUB', 'LINKEDIN', 'BEHANCE', 'PINTEREST', 'THREADS', 'TIKTOK', 'FACEBOOK', 'X', 'NOTION'));
