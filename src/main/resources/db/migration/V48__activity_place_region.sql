-- 활동 장소의 시 · 도 코드(fixabley/dearby-server#106, docs/api/region-field.md "저장"). 지역 목록 · 개수가 보는 칸이다.
-- 활동의 기본 장소와 구분 항목이 덮어쓴 장소마다 둔다(일정의 장소는 지역에 넣지 않아 두지 않는다). 값은 장소의 글 칸에서 읽는
-- 값이라(Regions.codeOfPlace) 서버가 활동을 쓸 때마다 함께 쓰고, 기존 행은 다음 버전 49(Kotlin 마이그레이션
-- ActivityPlaceRegionFill)이 같은 함수로 채운다. 더하기만 한다(옛 서버는 이 칸을 모른다). 버전 49는 위 Kotlin 마이그레이션이 쓰므로
-- 다음 SQL 파일은 V50부터다. V47은 같은 때 만든 알림(notifications)이 쓴다. 표를 고칠 수 있게 값 check는 두지 않는다(조직의 region_province와 같다)
alter table activities
    add column place_region_code varchar(10); -- 시도 약칭(서울 · 충북 · 전남광주 …). 장소가 없거나 읽지 못하면 null

alter table activity_tracks
    add column place_region_code varchar(10); -- 위와 같다. 장소를 덮어쓰지 않은 항목은 null
