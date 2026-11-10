-- 프로그램 1단계(fixabley/dearby-server#94, docs/api/program.md): 태그 사전, 조직에 딸린 프로그램, 프로그램에 붙인 태그.
-- 새 테이블만 더하고 기존 테이블과 행은 건드리지 않는다. 초기 데이터는 넣지 않는다(관리자 API로 만든다).
-- 제약 이름은 직접 적는다(저장소가 이름으로 가린다)

-- 태그 사전: 프로그램에 붙이는 낱말(시안 ⑤의 태그 칩). 어느 태그가 발견의 "분야"인지는 필터 구성이 정한다(시안 ⑭, 뒤 이슈).
-- 팔로우·필터 구성이 id로 가리키므로 이름을 고쳐도 id는 그대로다
create table tags
(
    id         uuid                             not null,
    -- 이름 순 목록이 가나다순이 되도록 조직 이름과 같은 ICU 한국어 정렬을 쓴다
    name       varchar(30) collate "ko-KR-x-icu" not null,
    created_at timestamp with time zone         not null,
    constraint tags_pkey primary key (id)
);
-- 같은 이름은 하나만 둔다. 대소문자만 다른 이름(AI·ai)도 같은 이름으로 본다.
-- 색인의 정렬은 "C"로 둔다: 같은지만 보면 되고, ICU 정렬 순서에 기대지 않아 DB 이미지의 ICU 버전이 바뀌어도 색인을 다시 만들 일이 없다
create unique index tags_name_key on tags ((lower(name)) collate "C");

-- 프로그램: 조직이 여는 것(시안 ⑤). 활동(기수·회차)은 뒤 이슈에서 이 표를 가리킨다.
-- 프로그램이 있는 조직은 지울 수 없다(organization_id 외래 키, 기본 no action)
create table programs
(
    id              uuid                              not null,
    organization_id uuid                              not null,
    name            varchar(100) collate "ko-KR-x-icu" not null,
    -- 종류. 프로그램 목록(부트캠프·동아리·공모전·해커톤·스터디·기타)과 이벤트 목록(컨퍼런스·밋업·강연·워크숍)으로 나뉘고
    -- 어느 목록인지는 종류가 정한다(ProgramKind). 늘릴 때는 아래 check도 함께 바꾼다
    kind            varchar(20)                       not null,
    description     varchar(200), -- 발견 행에 두 줄로 보이는 한 줄 설명(시안 ⑬)
    brand_color     varchar(7),   -- #RRGGBB 대문자. 커버가 없을 때의 바탕색(시안 ⑤·㉒)
    -- 커버·로고는 주소와 픽셀 크기를 함께 둔다. 크기는 대기열이 저해상도 커버를 가릴 때 쓴다(시안 ㉒: 짧은 변 600px 미만).
    -- 파일 저장(#37)이 붙기 전에는 관리자가 주소와 크기를 넣는다
    cover_url       varchar(500),
    cover_width     integer,
    cover_height    integer,
    logo_url        varchar(500),
    logo_width      integer,
    logo_height     integer,
    created_at      timestamp with time zone          not null,
    updated_at      timestamp with time zone          not null,
    constraint programs_pkey primary key (id),
    constraint programs_organization_id_fkey foreign key (organization_id) references organizations (id),
    constraint programs_kind_check check (kind in ('BOOTCAMP', 'CLUB', 'CONTEST', 'HACKATHON', 'STUDY', 'OTHER',
                                                   'CONFERENCE', 'MEETUP', 'LECTURE', 'WORKSHOP')),
    constraint programs_brand_color_check check (brand_color ~ '^#[0-9A-F]{6}$'),
    -- 셋이 모두 없거나 모두 있다. null > 0은 NULL이라 통과하므로 개수를 따로 센다
    constraint programs_cover_check check (
        num_nonnulls(cover_url, cover_width, cover_height) in (0, 3) and cover_width > 0 and cover_height > 0),
    constraint programs_logo_check check (
        num_nonnulls(logo_url, logo_width, logo_height) in (0, 3) and logo_width > 0 and logo_height > 0)
);
-- 한 조직 안에서 같은 이름은 하나만 둔다(대소문자만 다른 이름도 같은 이름). 다른 조직의 프로그램과는 같아도 된다.
-- 조직별 프로그램 목록과 조직을 지울 때 외래 키가 찾는 열(organization_id)의 색인도 겸한다. 정렬은 태그처럼 "C"
create unique index programs_organization_name_key on programs (organization_id, (lower(name)) collate "C");

-- 프로그램에 붙인 태그. 고치기는 통째 저장이라 지우고 다시 넣는다. position은 붙인 순서(0부터).
-- 프로그램을 지우면 함께 지워지고, 프로그램에 붙은 태그는 사전에서 지울 수 없다(tag_id 외래 키, 기본 no action)
create table program_tags
(
    program_id uuid    not null,
    tag_id     uuid    not null,
    position   integer not null,
    constraint program_tags_pkey primary key (program_id, tag_id),
    constraint program_tags_program_id_fkey foreign key (program_id) references programs (id) on delete cascade,
    constraint program_tags_tag_id_fkey foreign key (tag_id) references tags (id)
);
-- 태그로 프로그램 찾기(분야 화면·필터, 뒤 이슈)와 태그를 지울 때 외래 키가 찾는 열
create index program_tags_tag_id_idx on program_tags (tag_id);
