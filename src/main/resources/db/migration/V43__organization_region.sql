-- 조직 지역 검색(fixabley/dearby-server#228, docs/api/organization.md "지역"). 검색어 q의 지역 낱말과 목록 조건 region이 보는 지역을
-- 칸으로 둔다. 지역은 이름 · 종류 · 주소에서 계산하는 값이라(Regions.forSearch) 서버가 조직을 쓸 때마다 함께 쓰고, 기존 행은 다음
-- 버전 44(Kotlin 마이그레이션 OrganizationRegionFill)가 같은 함수로 채운다. 규칙을 SQL로 다시 짜면 서버와 갈라질 수 있어 여기서는 칸만 더한다.
-- 더하기만 한다(옛 서버는 이 칸을 모른다). 제약 이름은 직접 적는다. 버전 44는 위 Kotlin 마이그레이션이 쓰므로 다음 SQL 파일은 V45부터다
alter table organizations
    add column region_province varchar(10),  -- 시도 약칭(서울 · 충북 · 전남광주 …)
    add column region_city     varchar(200), -- 시군구(원본 주소의 낱말 그대로). 시도만 아는 곳과 세종은 null
    add constraint organizations_region_check check (region_city is null or region_province is not null);

-- 검색어의 시군구 낱말 찾기(region_city in (…), 검색마다 한 번)와 지역 조건이 id를 모으는 부분 질의가 탄다. 색인이 없으면 찾기가
-- 3만 4천 행을 훑어 7~19ms였고 이 색인으로 0.2ms다(2026-11-12 로컬). 시도만 준 조건은 이 색인이나 표를 훑어도 0.4~4.5ms라 시도 색인은 두지 않는다
create index organizations_region_city_idx on organizations (region_city, region_province);
