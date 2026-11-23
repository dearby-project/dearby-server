-- 지역 색인(dearby-contracts product/02-states-policies.md "장소와 온라인" › "지역 색인" 2026-11-23, docs/api/region-field.md "지역 색인"):
-- 장소마다 시 · 도와 시 · 군 · 구를 저장하고, 좌표로 거리 검색을 할 수 있게 색인한다. "내 주변"(기기 위치, 저장하지 않음) · "조직 주변" ·
-- 지역별 거르기가 쓴다. 더하기만 한다(옛 서버는 새 칸 · 뷰를 모른다).
--
-- 1. 거리 검색: 운영 · 개발 · 테스트 DB 이미지(pgvector/pgvector:pg17)에 PostGIS가 없어 이미지를 바꾸지 않고 contrib 확장 cube + earthdistance를 쓴다.
--    둘 다 trusted 확장이고 이미지에 들어 있다. earthdistance 1.2(PG16+)는 함수 몸을 SQL 표준 꼴(@extschema:cube@)로 묶어
--    색인 식(ll_to_earth)이 search_path와 상관없이 같은 값을 낸다(pg_dump · 복원에도 안전)
create extension if not exists cube;
create extension if not exists earthdistance;

-- 2. 시 · 군 · 구: 시 · 도 약칭(place_region_code)과 짝을 이루는 시 · 군 · 구 이름("관악구" · "청주시" · "음성군"). 지역 코드는
--    "시 · 도 약칭 + 시 · 군 · 구"("서울 관악구")로 조직의 지역(organizations.region_province · region_city)과 같은 체계다(Regions.of).
--    일반구는 붙이지 않는다(성남시 분당구 → 성남시). 세종 · 읽지 못한 장소는 null. 값 check는 두지 않는다(표를 고칠 수 있게)
alter table activities
    add column place_region_city varchar(30);

alter table activity_tracks
    add column place_region_city varchar(30);

-- 일정은 지금까지 시 · 도를 응답할 때 글자에서 읽었다. 활동 장소가 없을 때 일정 장소로 거르므로 둘 다 저장한다
alter table activity_schedules
    add column place_region_code varchar(10),
    add column place_region_city varchar(30);

-- 기존 행의 시 · 군 · 구(일정은 시 · 도까지)는 다음 버전 89(Kotlin 마이그레이션 ActivityPlaceCityFill)이 Regions로 채운다.
-- 그래서 다음 SQL 파일은 V90부터다

-- 3. 거리 색인: 장소 좌표의 지구 중심 직교 좌표(ll_to_earth)에 GiST. 질의는 earth_box(중심, 반경) @> ll_to_earth(lat, lng)로 색인을 타고
--    earth_distance(…) <= 반경으로 정확히 거른다. 좌표가 없는 행은 식이 null이라 걸리지 않는다
create index activities_place_earth_idx on activities using gist (ll_to_earth(place_lat, place_lng));
create index activity_tracks_place_earth_idx on activity_tracks using gist (ll_to_earth(place_lat, place_lng));
create index activity_schedules_place_earth_idx on activity_schedules using gist (ll_to_earth(place_lat, place_lng));

-- 4. 지역 색인: 시 · 도, 시 · 도 + 시 · 군 · 구로 거르기
create index activities_place_region_idx on activities (place_region_code, place_region_city);
create index activity_tracks_place_region_idx on activity_tracks (place_region_code, place_region_city);
create index activity_schedules_place_region_idx on activity_schedules (place_region_code, place_region_city);

-- 5. 활동의 위치(계약: 활동 장소, 없으면 일정 장소들). 거르기 · 거리 · 지역 개수가 모두 이 뷰를 본다.
--    - 활동 장소: 좌표나 시 · 도를 아는 장소(이름만 있는 장소 · "온라인"은 위치가 아니다)
--    - 구분 항목이 덮어쓴 장소: 늘 넣는다(캠퍼스마다 다른 장소, #106 지역과 같다)
--    - 일정(기본 · 항목 · 일정그룹)의 장소: 활동 장소가 위치가 아닐 때만. 일정마다 장소가 다르면 모두 넣어 하나라도 맞으면 걸린다
--    뷰라서 따로 갱신할 것이 없고, 갈래마다 위의 색인을 탄다(UNION ALL로 조건이 갈래 안으로 내려간다)
create view activity_locations as
select a.id                as activity_id,
       'ACTIVITY'          as source,
       a.place_lat         as lat,
       a.place_lng         as lng,
       a.place_region_code as region_code,
       a.place_region_city as region_city
from activities a
where a.place_lat is not null
   or a.place_region_code is not null
union all
select g.activity_id,
       'TRACK',
       t.place_lat,
       t.place_lng,
       t.place_region_code,
       t.place_region_city
from activity_tracks t
         join activity_track_groups g on g.id = t.group_id
where t.place_lat is not null
   or t.place_region_code is not null
union all
select sg.activity_id,
       'SCHEDULE',
       s.place_lat,
       s.place_lng,
       s.place_region_code,
       s.place_region_city
from activity_schedules s
         join activity_schedule_groups sg on sg.id = s.group_id
         join activities a on a.id = sg.activity_id
where (s.place_lat is not null or s.place_region_code is not null)
  and a.place_lat is null
  and a.place_region_code is null;
