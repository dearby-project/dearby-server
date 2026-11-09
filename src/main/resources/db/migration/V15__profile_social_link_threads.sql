-- 소셜 링크 종류에 Threads를 더한다(2026-11-09 사용자 요청 "스레드도 소셜링크에 추가해줘", fixabley/dearby-server#57).
-- 항목·형식은 docs/api/profile.md "소셜 링크". Threads는 사용자 이름을 입력받는 종류라 username만 두고 url·external_id는 비운다.
-- V9의 나머지 check(Notion만 url, GitHub만 external_id)는 그대로 맞는다. 이미 합쳐진 V9는 고치지 않고 종류 check만 바꾼다.
-- 제약 이름은 V9가 이름 없이 만든 칸 check에 Postgres가 붙인 이름(테이블_칸_check)이다. 같은 이미지(pgvector/pgvector:pg17)의
-- 코드 생성 DB에서 확인했다. 이름이 다르면 drop이 실패해 앱이 뜨지 않는다(조용히 넘어가지 않게 if exists를 쓰지 않는다)
alter table profile_social_links
    drop constraint profile_social_links_type_check,
    add constraint profile_social_links_type_check
        check (type in ('GITHUB', 'LINKEDIN', 'BEHANCE', 'PINTEREST', 'THREADS', 'NOTION'));
