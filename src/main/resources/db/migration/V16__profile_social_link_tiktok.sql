-- 소셜 링크 종류에 TikTok을 더한다(2026-11-09 사용자 결정 "지금은 직접 입력, 연결은 나중에", fixabley/dearby-server#61).
-- 항목·형식은 docs/api/profile.md "소셜 링크". TikTok은 사용자 이름을 입력받는 종류라 username만 두고 url·external_id는 비운다.
-- V9의 나머지 check(Notion만 url, GitHub만 external_id)는 그대로 맞는다. 합쳐진 V15는 고치지 않고 종류 check를 다시 만든다.
-- 제약 이름은 V15가 다시 만든 이름이고 코드 생성 DB에서 확인했다. 이름이 다르면 drop이 실패해 앱이 뜨지 않는다(if exists를 쓰지 않는다)
alter table profile_social_links
    drop constraint profile_social_links_type_check,
    add constraint profile_social_links_type_check
        check (type in ('GITHUB', 'LINKEDIN', 'BEHANCE', 'PINTEREST', 'THREADS', 'TIKTOK', 'NOTION'));
