-- 프로필의 구직 중(fixabley/dearby-server#233, docs/api/profile.md "직업").
-- 2026-11-13 사용자 결정: "이직 중일 수도 있다". 구직 중을 지금 상태(employment_status)와 따로 켜는 칸으로 두어 재직 + 구직 중 = 이직 중이
-- 되고 현직업은 그대로 남는다. 지금 상태가 무엇이든(비어 있어도) 켤 수 있다.
-- 기존 프로필은 모두 false다. 내용을 파기한 프로필(profiles_content_check)의 check에는 넣지 않는다: V28이 employment_status를 check에
-- 넣지 않은 까닭과 같이, 옛 서버로 되돌려도 그 서버의 파기 작업이 이 칸을 몰라 실패하지 않게 한다(새 서버의 파기 작업은 이 칸도 끈다).
-- 번호가 V46인 까닭: V44는 Kotlin 마이그레이션 OrganizationRegionFill(#228)이 쓰고 V45가 마지막이다(V45 주석).
alter table profiles
    add column job_seeking boolean not null default false;
