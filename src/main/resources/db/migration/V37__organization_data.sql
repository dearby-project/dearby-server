-- 조직 데이터(fixabley/dearby-server#176, docs/api/organization.md "종류 · 식별 번호 · 주소 · 연도별 표시").
-- 조직 목록을 공개 데이터로 채우려고 종류, 학교 세부, 홈페이지 도메인, 주소 · 좌표, 출처별 식별 번호, 연도별 표시를 더한다.
-- 더하기만 한다: 기존 칸 · 행은 그대로이고 새 칸은 모두 비어 있어도 된다(기존 조직 · 사용자가 더한 미확인 조직은 종류를 모른다).
-- 장소(place) 도메인은 2026-11-11 설계에만 있고 표가 없어 주소 · 좌표를 조직 칸으로 둔다. 장소 표가 생기면 옮긴다.
-- 제약 이름은 직접 적는다(저장소가 이름으로 가린다)

alter table organizations
    -- 종류: SCHOOL · COMPANY · GOVERNMENT(공공기관 포함) · CLUB(연합동아리). 로고가 없을 때 클라이언트가 종류 아이콘을 그린다
    add column kind               varchar(20),
    -- 학교 세부(종류가 SCHOOL일 때만): 세부 종류, 설립 구분(국립 · 공립 · 사립), 의학 계열이 있는지(대학의 꼬리표)
    add column school_kind        varchar(30),
    add column establishment      varchar(10),
    add column has_medical_school boolean,
    -- 학교 안의 단위: INSTITUTION(학교 본체) · COLLEGE(단과대학) · GRADUATE_SCHOOL(대학원) · DEPARTMENT(학과 · 학부).
    -- 단과대학 · 대학원 · 학과는 학교의 하위 조직(parent_id)이고 세부 종류 · 설립 구분 · 의학 계열은 학교 본체에만 둔다
    add column school_unit        varchar(20),
    -- 홈페이지 도메인(소문자 호스트 이름만, 예 samsung.com). 회사 로고는 클라이언트가 이 도메인으로 Brandfetch 주소를 만든다(저장 · 캐시 안 함)
    add column homepage_domain    varchar(253),
    add column road_address       varchar(200), -- 도로명 주소
    add column lot_address        varchar(200), -- 지번 주소
    -- WGS84 위도 · 경도. 원천 좌표 또는 도로명주소 좌표만 넣는다(저장을 금지하는 지오코더 결과는 넣지 않는다)
    add column latitude           double precision,
    add column longitude          double precision,
    add constraint organizations_kind_check check (kind in ('SCHOOL', 'COMPANY', 'GOVERNMENT', 'CLUB')),
    add constraint organizations_school_kind_check check (school_kind in (
        'ELEMENTARY', 'MIDDLE', 'HIGH', 'SPECIAL', 'UNIVERSITY', 'JUNIOR_COLLEGE', 'CYBER_UNIVERSITY',
        'GRADUATE_SCHOOL', 'SCIENCE_TECH_INSTITUTE', 'MILITARY_POLICE_ACADEMY', 'OTHER')),
    add constraint organizations_establishment_check check (establishment in ('NATIONAL', 'PUBLIC', 'PRIVATE')),
    add constraint organizations_school_unit_check check (school_unit in ('INSTITUTION', 'COLLEGE', 'GRADUATE_SCHOOL', 'DEPARTMENT')),
    add constraint organizations_school_unit_details_check check (
        school_unit is null or school_unit = 'INSTITUTION' or num_nonnulls(school_kind, establishment, has_medical_school) = 0),
    -- 학교 세부는 학교에만 둔다(kind가 null이어도 막게 is not distinct from)
    add constraint organizations_school_check check (
        kind is not distinct from 'SCHOOL' or num_nonnulls(school_kind, establishment, has_medical_school, school_unit) = 0),
    add constraint organizations_homepage_domain_check check (
        homepage_domain ~ '^([a-z0-9]([a-z0-9-]*[a-z0-9])?\.)+[a-z][a-z0-9-]*[a-z0-9]$'),
    add constraint organizations_coordinates_check check (
        num_nonnulls(latitude, longitude) <> 1
            and latitude between -90 and 90 and longitude between -180 and 180);

-- 출처별 식별 번호(DART 고유번호 · 법인등록번호 · 사업자등록번호 · 학교코드 · 기관코드 등): 다른 데이터와 잇는 열쇠이고 가져오기가 이것으로 맞춘다.
-- 출처 이름은 서버의 고정 목록(OrganizationIdentifierSource)이다. 출처가 늘 때마다 마이그레이션을 더하지 않게 DB check는 두지 않는다.
-- 한 출처의 값은 한 조직만 가진다. 한 조직은 출처마다 하나다
create table organization_identifiers
(
    organization_id uuid        not null,
    source          varchar(40) not null,
    value           varchar(64) not null,
    constraint organization_identifiers_pkey primary key (organization_id, source),
    constraint organization_identifiers_value_key unique (source, value),
    constraint organization_identifiers_organization_id_fkey
        foreign key (organization_id) references organizations (id) on delete cascade,
    constraint organization_identifiers_value_check check (value <> '' and value = btrim(value))
);

-- 연도별 표시(대기업집단 소속 · 상장 시장 · 벤처 확인 · 유니콘 등): 영구 딱지가 아니라 그해 기준의 기록이다.
-- 종류 이름은 서버의 고정 목록(OrganizationDesignationKind)이고 식별 번호와 같은 까닭으로 DB check는 두지 않는다.
-- 출처 주소는 그 기록을 확인할 수 있는 공식 페이지(https)다
create table organization_designations
(
    organization_id uuid        not null,
    kind            varchar(40) not null,
    year            smallint    not null,
    source_url      varchar(500),
    constraint organization_designations_pkey primary key (organization_id, kind, year),
    constraint organization_designations_organization_id_fkey
        foreign key (organization_id) references organizations (id) on delete cascade,
    constraint organization_designations_year_check check (year between 1900 and 2100),
    constraint organization_designations_source_url_check check (source_url ~ '^https://\S+$')
);
