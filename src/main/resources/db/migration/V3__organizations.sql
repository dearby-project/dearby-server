-- 2026-11-09 사용자 결정: 조직은 별개 도메인이다. user·profile·project와 서로 참조하지 않는다.
-- 조직은 프로그램을 여는 주체이고 상위 조직이 있을 수 있다(시안 ⑥ 삼성 › 삼성전자). 순환은 서버가 막는다(OrganizationService).
-- 하위 조직이 있는 조직은 지울 수 없다(parent_id 외래 키, 기본 no action). 초기 데이터는 넣지 않는다(조직은 관리자 API로 만든다)
create table organizations
(
    id          uuid primary key,
    -- 웹 주소에 쓰는 이름. 소문자·숫자·하이픈 2~40자이고 하이픈으로 시작·끝나거나 두 번 잇지 않는다(OrganizationSlug). 예약어는 서버가 막는다
    slug        varchar(40)                     not null unique check (char_length(slug) >= 2 and slug ~ '^[a-z0-9]+(-[a-z0-9]+)*$'),
    -- 이름 순 목록이 가나다순이 되도록 ICU 한국어 정렬을 쓴다. 이미지 기본 정렬(en_US.utf8)은 '삼성'을 '네이버' 앞에 둔다
    name        varchar(100) collate "ko-KR-x-icu" not null,
    description varchar(1000),
    parent_id   uuid references organizations (id) check (parent_id <> id),
    logo_url    varchar(500), -- 로고 주소(https). 파일 저장은 위치를 정한 뒤 붙인다
    -- 로고가 없을 때 썸네일을 이 색 바탕에 첫 글자로 그린다(디자인 시스템 Thumbnail). 색은 #RRGGBB 대문자, 없으면 앱 기본색
    brand_color varchar(7) check (brand_color ~ '^#[0-9A-F]{6}$'),
    initial     varchar(1)                      not null check (initial <> ''),
    created_at  timestamp with time zone        not null
);
create index organizations_parent_id_idx on organizations (parent_id);
