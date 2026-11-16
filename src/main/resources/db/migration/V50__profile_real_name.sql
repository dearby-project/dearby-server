-- 프로필의 실명(docs/api/profile.md "실명", dearby-contracts product/05-profile.md "프로필 항목").
-- 2026-11-16 사용자 결정: 닉네임과 실명을 나눈다. 이미 있던 name은 칸 이름을 그대로 두고 닉네임(늘 공개)으로 읽는다. 실명은 본인만
-- 보는 선택 칸이고 공개용 프로필에는 싣지 않는다(다른 사람에게는 명함에 담았을 때만 건넨다, V51).
-- 더하기만 한다. 기존 프로필은 모두 null이다(이름에서 옮겨 채우지 않는다: 지금 이름이 실명인지 서버가 알 수 없다).
-- 길이는 서버 규칙(Profile.REAL_NAME_MAX)과 같다. 내용을 파기한 프로필(profiles_content_check)의 check에는 넣지 않는다: V28 ·
-- V46과 같이 옛 서버로 되돌려도 그 서버의 파기 작업이 이 칸을 몰라 실패하지 않게 한다(새 서버의 파기 작업은 이 칸도 비운다).
-- 번호가 V50인 까닭: 버전 49는 Kotlin 마이그레이션 ActivityPlaceRegionFill(#106)이 쓴다(V48 주석)
alter table profiles
    add column real_name varchar(30); -- 실명. 없으면 null
