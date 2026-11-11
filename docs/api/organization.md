# 조직 API

2026-11-09 사용자 결정: 조직은 별개 도메인이다(`domain/organization`, `application/organization`, adaptor의 저장소·컨트롤러). user·profile·project를 참조하지 않는다(profile은 현직업의 조직으로 이 도메인을 한 방향으로 부른다, #139). 조직은 프로그램을 여는 주체이고 상위 조직이 있을 수 있다(시안 ⑥: 삼성 › 삼성전자).

화면 기준은 메인 시안의 ⑤ 프로그램 화면, ⑥ 상위 조직 드롭다운, ⑦ 조직 화면이다. 1단계는 조직 항목, 공개 조회, 관리자의 만들기·고치기·지우기까지다. 조직별 프로그램 목록은 [프로그램 API](program.md)의 `GET /v1/organizations/{id}/programs`다(#94). ⑦의 개수 줄(n 프로그램 · n 모집 중 · n 지난 활동)은 그 목록 응답의 `totalCount`와 `activityCounts`로 그린다(#97. 조직 도메인은 프로그램·활동을 모르므로 조직 응답에는 싣지 않는다). 조직 팔로우는 아직 없다. 이름 검색은 목록의 `q`다(#176). 로고는 #130부터 올린 파일(업로드 id)로도 넣는다. 조직은 관리자 API로 만들고, 공개 데이터(학교 · 회사 · 정부기관 · 연합동아리)로 채우는 가져오기는 #176의 둘째 단계다(아래 "종류 · 식별 번호 · 주소 · 연도별 표시"). 2026-11-11(#139)부터 사용자도 현직업을 고르며 목록에 없는 조직을 이름으로 더할 수 있고, 그 조직은 운영자가 확인하기 전까지 미확인이다(아래 "미확인 조직").

## 항목

| 칸 | 뜻 | 규칙 |
| --- | --- | --- |
| `id` | 조직 id(UUID) | 서버가 정한다. 주소에 쓴다(아래 "주소") |
| `name` | 이름 | 필수. 앞뒤 공백을 지우고 한글은 조합형(NFC)으로 맞추며(#176) 100자까지. 공백(전각 공백, 줄 바꿈 없는 공백 포함)뿐이면 400. 다른 조직과 같아도 된다 |
| `parentId` | 상위 조직 | 선택. 아래 "상위 조직" |
| `logoUrl` | 로고 주소 | 선택. `https://`로 시작하는 500자까지 |
| `logoUploadId` | 올린 로고 | 요청에만 있다(#130). 그 관리자가 [업로드 API](uploads.md)로 `purpose` `ORGANIZATION_LOGO`(png·jpeg·webp, 2MB까지)로 받은 업로드 id. 서버가 붙여 공개 주소를 `logoUrl`로 저장하고 응답에는 `logoUrl`로 온다. `logoUrl`과 함께 보내면 400(`detail` "요청 값이 올바르지 않습니다: logoUrlOrUploadId") |
| `brandColor` | 브랜드 색 | 선택. `#RRGGBB`이고 소문자로 보내도 대문자로 저장한다 |
| `initial` | 첫 글자 | 공백이 아닌 한 글자. 비우면 이름의 첫 글자를 쓴다 |
| `verified` | 확인 여부 | 응답에만 있다(#139). 운영자가 만든 조직은 `true`, 사용자가 이름으로 더한 조직은 확인 전까지 `false`. 공개 조회에서는 늘 `true`다 |
| `kind` | 종류(#176) | 선택. `SCHOOL`(학교) · `COMPANY`(회사) · `GOVERNMENT`(정부기관, 공공기관 포함) · `CLUB`(연합동아리). 모르면 null(기존 조직, 사용자가 더한 미확인 조직) |
| `school` | 학교 세부(#176) | 선택. 종류가 `SCHOOL`일 때만. 아래 "학교 세부" |
| `homepageDomain` | 홈페이지 도메인(#176) | 선택. 소문자 호스트 이름만(예 `samsung.com`, 253자까지). 대문자 · 끝의 점은 정리해 저장하고 스킴 · 경로가 있으면 400. 한글 도메인은 퓨니코드(`xn--…`)로 보낸다 |
| `address` | 주소(#176) | 선택. `{"road": 도로명, "lot": 지번}`, 각 200자까지이고 둘 다 비우면 주소 없음(null) |
| `coordinates` | 좌표(#176) | 선택. `{"latitude", "longitude"}` WGS84. 범위 밖이면 400 |
| `identifiers` | 식별 번호(#176) | 조직 상세에만 있다. 아래 "식별 번호" |
| `designations` | 연도별 표시(#176) | 조직 상세에만 있다. 아래 "연도별 표시" |

### 썸네일

디자인 시스템 Thumbnail 규칙에 #176을 더한 순서다. 서버는 칸만 싣고 고르는 것은 클라이언트가 한다.

1. `logoUrl`이 있으면 그 로고. 로고가 없는 조직의 응답에는 상위 조직의 로고가 들어갈 수 있다(아래 "로고 이어 쓰기").
2. `homepageDomain`이 있으면 그 도메인의 회사 로고(Brandfetch Logo API hotlink `https://cdn.brandfetch.io/{domain}?c={clientId}`, 웹 · 어드민의 `NEXT_PUBLIC_BRANDFETCH_CLIENT_ID`). 서버는 이 로고를 내려받거나 저장하지 않는다(Brandfetch 약관: 프로그램으로 내려받기 · 캐시 금지). 불러오지 못하면 다음으로 넘어간다.
3. `kind`가 있으면 첫 글자 대신 종류 아이콘(학교 · 회사 · 정부기관 · 연합동아리, 2026-11-11 사용자 결정). 학교 · 기관 · 동아리 로고는 이용 허락이 필요해 넣지 않으므로 대개 여기서 그린다.
4. 그 밖에는 `brandColor` 바탕에 `initial`. 색도 없으면 앱 기본색 바탕이다(시안의 이매진컵처럼 로고도 색도 없는 경우).

`kind` · `homepageDomain`은 상세와 요약(목록 · 하위 조직 · `ancestors`), 프로그램 응답의 `organization`, 프로필 현직업의 조직에 모두 싣는다. 2의 순서 때문에 하위 조직이 상위 조직의 로고를 이어 쓰면(1) 자기 도메인 로고보다 상위 로고가 먼저 나온다. 가져온 조직에는 저장한 로고가 없어 이어 쓸 로고도 대개 없다.

## 종류 · 식별 번호 · 주소 · 연도별 표시

2026-11-11 사용자 결정(fixabley/dearby-server#176): 조직 목록을 공개 데이터로 채운다. 이 절은 그 값을 담는 칸이고, 출처별 가져오기 작업은 둘째 단계에서 더한다.

### 학교 세부

`{"kind": 세부 종류, "establishment": 설립 구분, "hasMedicalSchool": 의학 계열 있음, "unit": 단위}`, 칸마다 null이어도 된다. 모두 비우면(`{}`) 학교 세부 없음(null)으로 저장한다.

- `kind`: `ELEMENTARY`(초) · `MIDDLE`(중) · `HIGH`(고) · `SPECIAL`(특수) · `UNIVERSITY`(대학교: 일반 · 산업 · 교육 · 기술 · 방송통신 대학) · `JUNIOR_COLLEGE`(전문대학. "2년제"가 아니다, 수업 연한은 학과 속성) · `CYBER_UNIVERSITY`(사이버대학) · `GRADUATE_SCHOOL`(대학원대학) · `SCIENCE_TECH_INSTITUTE`(과학기술원: KAIST · GIST · DGIST · UNIST · KENTECH) · `MILITARY_POLICE_ACADEMY`(군 · 경찰 대학) · `OTHER`(기타)
- `establishment`: `NATIONAL`(국립) · `PUBLIC`(공립) · `PRIVATE`(사립)
- `hasMedicalSchool`: 의학 계열(대학알리미 표준분류 대계열 "의약")이 있는지의 꼬리표
- `unit`: 학교 안의 단위. `INSTITUTION`(학교 본체) · `COLLEGE`(단과대학) · `GRADUATE_SCHOOL`(대학원) · `DEPARTMENT`(학과 · 학부). null은 모름이고 기존 학교는 본체로 본다. 단과대학 · 대학원 · 학과는 학교의 하위 조직(`parentId`)이다: 학교 › 단과대학 › 학과 · 학부, 학교 › 대학원(2026-11-11 사용자 요청). 단과대학을 모르는 학과는 학교 바로 아래에 둔다.
- `kind`·`establishment`·`hasMedicalSchool`은 학교 본체(`unit`이 `INSTITUTION`이거나 null)에만 둔다. 다른 단위에 보내면 400. 학교의 `hasMedicalSchool`은 그 학교 학과의 표준분류 대계열에 "의약"이 있는지로 가져오기가 정한다.
- 하위 단위는 학교의 로고를 이어 쓴다(위 "로고 이어 쓰기"와 같은 규칙).
- 종류가 `SCHOOL`이 아닌 조직에 보내면 400. 고치기에서 종류를 학교 밖으로 바꾸며 `school`을 보내지 않으면 학교 세부를 함께 비운다.

### 식별 번호

`[{"source": 출처, "value": 값}]`. 다른 데이터와 잇는 열쇠이고 가져오기가 이것으로 같은 조직을 찾는다. 한 출처의 값은 한 조직만 가지고(다른 조직이 쓰는 값이면 409 `IDENTIFIER_TAKEN`) 한 조직은 출처마다 하나다(같은 출처를 두 번 보내면 400). 응답은 출처 이름 순이다.

| `source` | 뜻 | 값 |
| --- | --- | --- |
| `DART_CORP_CODE` | OpenDART 고유번호 | 숫자 8자리 |
| `CORPORATE_REGISTRATION_NUMBER` | 법인등록번호 | 숫자 13자리 |
| `BUSINESS_REGISTRATION_NUMBER` | 사업자등록번호 | 숫자 10자리 |
| `MOE_SCHOOL_CODE` | 교육부 대학 학교코드 | 영숫자 20자까지 |
| `NEIS_SCHOOL_CODE` | NEIS 표준학교코드 | 숫자 7자리 |
| `SCHOOL_LOCATION_ID` | 전국초중등학교위치표준데이터 학교ID | 영숫자 20자까지 |
| `AGENCY_CODE` | 행정표준코드 기관코드 | 숫자 7자리 |
| `FTC_BUSINESS_GROUP_CODE` | 공정위 기업집단 코드 | 영숫자 20자까지 |

- 목록에 null 원소가 있으면 400이다.
- 번호 출처는 하이픈을 지우고 저장한다(`130111-0006246` → `1301110006246`). 형식이 틀리거나 모르는 출처면 400.
- 같은 학교라도 출처마다 번호가 같은지 확인되지 않아(NEIS 코드와 위치표준 학교ID) 출처를 나눴다.
- 법인등록번호 · 사업자등록번호는 회사 조직(법인)에만 둔다. 공시 · 공정위 자료에 공개된 법인 번호이고, 개인사업자의 번호는 넣지 않는다.

### 연도별 표시

`[{"kind": 종류, "year": 기준 연도, "sourceUrl": 확인할 공식 페이지}]`. 영구 딱지가 아니라 그해 기준의 기록이다(대기업집단은 해마다 5월 1일 기준으로 다시 지정된다). 조직 · 종류 · 연도마다 하나이고(겹치면 400) 응답은 연도가 늦은 것부터다. `year`는 1900~2100, `sourceUrl`은 선택이고 `https://` 500자까지다.

| `kind` | 뜻 |
| --- | --- |
| `CROSS_SHAREHOLDING_RESTRICTED_GROUP` | 상호출자제한기업집단(기업집단 조직에) |
| `DISCLOSURE_GROUP` | 공시대상기업집단(기업집단 조직에) |
| `BUSINESS_GROUP_AFFILIATE` | 공시대상기업집단 소속회사 |
| `LISTED_KOSPI` · `LISTED_KOSDAQ` · `LISTED_KONEX` | 그해 상장 시장 |
| `VENTURE` | 벤처기업 확인 |
| `UNICORN` · `PRE_UNICORN` · `BABY_UNICORN` | 유니콘 · 예비유니콘 · 아기유니콘 |

중견 · 중소기업은 공식 공개 명단이 없어 두지 않는다. 기업집단과 소속회사의 관계는 표시가 아니라 상위 조직(`parentId`, 그룹 › 계열사)으로 둔다.

### 누가 바꾸나

- 종류 · 학교 세부 · 식별 번호 · 연도별 표시는 운영자만 바꾼다(값이 바뀔 때만 403, 상위 조직 바꾸기와 같다). 공개 데이터와 공식 기록에서 오는 값이라 조직 고치기 권한(`organization.edit`)으로 열지 않았다. 목록은 순서와 관계없이 같으면 바뀌지 않은 것이다.
- 홈페이지 도메인 · 주소 · 좌표는 조직 고치기 권한으로도 바꾼다.

## 주소

조직은 id로만 가리킨다(2026-11-09 사용자 결정, fixabley/dearby-server#29). API는 `/v1/organizations/{id}`, 웹 페이지는 `/organizations/{id}`다. 프로필 웹 주소(`/users/{핸들}`)와 나뉘어 웹 최상위 경로와 다투지 않고, 주소에 쓰는 이름이 없으니 예약어도 없다. 이름을 바꿔도 주소는 그대로다.

처음에 둔 slug(웹 주소에 쓰던 이름)와 `GET /v1/organizations/slug/{slug}`는 같은 날 지웠다(V8). 그 주소는 이제 404다.

## 상위 조직

- `parentId`로 바로 위 상위 조직 하나를 가리킨다. 상위의 상위도 둘 수 있다(삼성 › 삼성전자 › …).
- 자기 자신이나 자기 하위 조직(몇 단계 아래든)을 상위로 고르면 400이다. 두 조직을 동시에 서로의 상위로 고쳐도 하나만 저장된다(상위 조직을 바꾸는 고치기는 DB 잠금으로 차례를 정한다).
- 없는 조직을 상위로 고르면 400이다.
- 하위 조직이 있는 조직은 지울 수 없다(409 `HAS_CHILDREN`). 하위 조직을 먼저 옮기거나 지운다.
- 프로그램이 있는 조직도 지울 수 없다(409 `HAS_PROGRAMS`, #94). 프로그램을 다른 조직으로 옮기거나 지운다. 그 조직의 프로그램은 `GET /v1/organizations/{id}/programs`로 찾는다([프로그램 API](program.md)).
- 단계 수는 막지 않는다(2026-11-09 사용자 결정, #29: 데이터 구조는 제한 없음). 시안의 "최대 5단계"는 드롭다운을 그릴 때의 규칙으로 보고 앱이 맞춘다. 로고 이어 쓰기는 서버가 단계 수를 세지 않고 맡는다(아래).

## 미확인 조직

2026-11-11 사용자 결정(fixabley/dearby-server#139): 목록에 없는 조직(회사 · 학교)은 사용자가 현직업을 고르며 이름으로 더한다([프로필 API](profile.md) "현직업의 조직"). 운영자가 확인하기 전에는 미확인이고, 같은 조직이 여러 이름으로 생기면 운영자가 합친다.

- 만들기: 이름만 받는다(상위 조직 · 로고 · 색 없음, 첫 글자는 이름에서). 같은 이름(대소문자 · 앞뒤 공백 무시, 한글은 조합형으로 맞춤)의 미확인 조직이 있으면 새로 만들지 않고 그것을 다시 쓴다. 동시에 같은 이름을 넣어도 하나만 생긴다(미확인 이름 유일 색인). 확인된 조직은 이름으로 찾지 않는다(확인된 조직끼리는 이름이 같아도 되므로 하나로 고를 수 없다).
- 공개 조회에 나오지 않는다: 목록(`GET /v1/organizations`)과 `totalCount`에서 빠지고, 상세 · 하위 조직 목록 · 조직별 프로그램(`/{id}`, `/{id}/children`, `/{id}/programs`)은 없는 조직처럼 404, 하위 조직 목록에서도 빠진다.
- 상위 조직이 될 수 없다(만들기 · 고치기의 `parentId`로 고르면 400). 그래서 어느 조직의 `ancestors`에도, 프로그램 응답의 조직 사슬에도 미확인 조직이 들어가지 않는다. 미확인 조직 자신은 운영자가 고치기로 확인된 상위 조직을 둘 수 있다.
- 프로그램을 붙일 수 없다(프로그램 만들기 · 고치기에서 없는 조직과 같은 400, [프로그램 API](program.md)).
- 미확인 조직이 보이는 곳은 그 조직을 현직업으로 고른 사람의 프로필뿐이다(직업 공개를 켰을 때 공개용 프로필에도, `verified: false`로). 운영자는 아래처럼 걸러서 본다.
- 확인은 되돌리지 않는다. 확인하면 그때부터 공개 조회에 나오고 상위 조직이 되거나 프로그램을 붙일 수 있다.
- 탈퇴해도 그 사람이 더한 미확인 조직은 지우지 않는다(다른 사람이 고르고 있을 수 있다). 만든 사람(`created_by`)만 탈퇴 30일 뒤 파기 작업이 비운다([로그인 API](auth.md) "보관과 파기"). 아무도 고르지 않게 된 미확인 조직(오타 등)도 남으므로 운영자가 합치거나 지운다.

### 운영자: 보기 · 확인 · 합치기

API만 있고 화면은 뒤로 미뤘다.

| 메서드 · 경로 | 인가 | 요청 | 성공 응답 |
| --- | --- | --- | --- |
| GET /v1/organizations?verified=false&page=&size= | ADMIN | 없음 | 200 미확인 조직의 이름 순 목록 `{items, totalCount}` |
| GET /v1/organizations/{id} | ADMIN이면 미확인도 | 없음 | 200 조직(`verified: false`) |
| PATCH /v1/organizations/{id} | ADMIN | `{"verified": true}` | 200 조직 |
| DELETE /v1/organizations/{id}?mergeInto={대상 id} | ADMIN | 없음 | 204 |

- `verified=false` 목록은 토큰이 없으면 401, ADMIN이 없으면 403이다. 기본값(`verified=true`)은 지금까지의 공개 목록이다.
- 확인하기는 `{"verified": true}`만 받는다(`false`는 400, 칸이 빠지면 읽을 수 없는 본문 400). 이미 확인된 조직이면 그대로 200이다. 이름 · 로고 · 상위 조직은 확인한 뒤 `PUT`으로 고친다(`PUT`은 확인 여부를 바꾸지 않는다).
- 합치기는 `{id}`(미확인 조직)를 `mergeInto` 조직(확인 여부 무관)에 합치며 지운다. 그 조직을 고른 현직업은 대상 조직의 것으로 바뀐다: 조직별 직업을 대상으로 옮기고, 대상에 같은 직무 분류의 짝이 이미 있으면 그 짝을 가리키게 하며, 한 사람이 둘 다 골랐으면 원본 쪽 현직업을 지운다(그 사람의 현직업 하나가 줄어든다). 원본이 확인된 조직이면 400(확인된 조직은 하위 조직 · 프로그램이 있을 수 있어 합치지 않는다), 대상이 없거나 같은 조직이면 400, 원본이 없으면 404다. 둘을 잠그고 하므로 같은 원본의 프로필 저장과 겹치면 차례로 처리된다.
- `mergeInto` 없는 지우기는 지금까지와 같고, 현직업으로 고른 사람이 있으면 409 `HAS_CURRENT_JOBS`다(고른 사람이 없는 조직별 직업은 함께 지워진다).
- 미확인 조직의 이름을 고치기(`PUT`)로 다른 미확인 조직과 같게 바꾸면 409 `ORGANIZATION_NAME_TAKEN`이다(합치기를 쓴다).

## 로고 이어 쓰기

2026-11-09 사용자 결정(#29): 시안에 하위 조직이 상위 조직의 로고를 이어 쓰는 화면이 있어 서버가 채운다. 시안 ⑥(SCPC 화면의 조직 드롭다운)은 삼성전자와 상위 조직 삼성 두 줄에 같은 삼성 로고를, ⑦ 조직: 삼성전자는 머리 로고와 프로그램 행에 삼성 로고를 그린다. 설명 글에도 "삼성전자 → 삼성 관계는 SCPC가 삼성 로고를 계승하는 것으로 확인"과 "로고 계승"이 있다.

- 응답의 `logoUrl`은 보여 줄 로고다: 그 조직의 로고, 없으면 바로 위 상위 조직부터 올라가며 처음 만난 로고, 어디에도 없으면 `null`. 상세, 목록, 하위 조직 목록, `ancestors` 요약이 모두 같다.
- 단계 수는 세지 않는다. 시안 설명 글의 "최대 5단계"는 서버에 넣지 않았다.
- 상세 응답(조회·만들기·고치기)의 `logoInherited`가 `true`면 `logoUrl`은 상위 조직의 로고이고 이 조직에 저장한 로고는 없다. 요약에는 이 칸이 없다(보여 주기만 하는 값이라).
- 고치기는 전체 바꾸기라 `logoInherited`가 `true`인 `logoUrl`을 그대로 보내면 상위 로고가 이 조직의 로고로 저장되고, 나중에 상위 조직이 로고를 바꿔도 따라가지 않는다. 계속 이어 쓰려면 `logoUrl`을 `null`로 보낸다.
- `brandColor`와 `initial`은 이어 쓰지 않는다. 이어 쓴 로고가 있으면 썸네일은 그 로고를 그린다.

## 공통

- 기본 경로 `/v1`, JSON 이름은 camelCase다. 오류 본문은 RFC 9457 ProblemDetail이고 앱은 상태 코드와 `code`로 나눈다([로그인 API](auth.md) "공통"과 같다).
- 조회는 토큰 없이 부른다. 잘못됐거나 만료된 Bearer를 붙이면 조회도 401이다(로그인 API와 같다).
- 만들기·지우기는 관리자(역할 ADMIN)만 한다(`@RolesAllowed(UserRole.Name.ADMIN)`). 토큰이 없으면 401이고 `WWW-Authenticate: Bearer` 헤더가 붙는다. ADMIN이 없는 토큰이면 403이다.
- 고치기(`PUT`)는 관리자나 그 조직(또는 상위 조직)에서 `organization.edit` 권한을 받은 사용자가 한다(#136, [권한 · 역할 API](role.md)). 권한이 없으면 403이다. 상위 조직(`parentId`)을 바꾸는 고치기는 관리자만 한다(값이 바뀔 때만, 403). 관리자의 동작은 그대로다.
- 형식이 틀린 본문은 인가보다 먼저 확인하므로 토큰이 없어도 400이다(`@Valid`가 핸들러를 부르기 전에 돈다). 형식이 맞는 본문이어야 401·403이 나온다.
- 관리자 지정은 DB에서 직접 한다: `insert into user_roles (user_id, role) values ('<사용자 id>', 'ADMIN');`. 역할은 토큰을 발급할 때 넣으므로 그 사용자가 refresh하거나 다시 로그인한 뒤의 access token부터 ADMIN이 들어간다.

## 엔드포인트

| 메서드·경로 | 인가 | 요청 | 성공 응답 |
| --- | --- | --- | --- |
| GET /v1/organizations?page=&size=&q= | 없음 | 없음 | 200 `{items: [요약], totalCount}` |
| GET /v1/organizations/{id} | 없음 | 없음 | 200 조직 |
| GET /v1/organizations/{id}/children?page=&size= | 없음 | 없음 | 200 `{items: [요약], totalCount}` |
| POST /v1/organizations | ADMIN | 조직 본문 | 201 조직 |
| PUT /v1/organizations/{id} | ADMIN 또는 `organization.edit`(#136) | 조직 본문 | 200 조직 |
| DELETE /v1/organizations/{id} | ADMIN | 없음 | 204 |

### 조직(조회·만들기·고치기 응답)

```json
{
  "id": "6f1c…",
  "name": "삼성전자",
  "logoUrl": "https://example.com/samsung.png",
  "logoInherited": true,
  "brandColor": "#1528A4",
  "initial": "삼",
  "ancestors": [
    {"id": "0b7e…", "name": "삼성", "logoUrl": "https://example.com/samsung.png", "brandColor": "#1528A4", "initial": "삼"}
  ],
  "verified": true,
  "kind": "COMPANY",
  "school": null,
  "homepageDomain": "samsung.com",
  "address": {"road": "경기도 수원시 영통구 삼성로 129", "lot": null},
  "coordinates": null,
  "identifiers": [
    {"source": "CORPORATE_REGISTRATION_NUMBER", "value": "1301110006246"},
    {"source": "DART_CORP_CODE", "value": "00126380"}
  ],
  "designations": [{"kind": "LISTED_KOSPI", "year": 2026, "sourceUrl": "https://dart.fss.or.kr"}]
}
```

- `ancestors`는 상위 조직 사슬이다. 프로그램 응답의 `organization.ancestors`도 같은 사슬이다([프로그램 API](program.md), #97). 최상위가 맨 앞이고 마지막이 바로 위 상위 조직이며, 최상위 조직이면 빈 목록이다. ⑦의 경로 줄(삼성 › 삼성전자)은 `ancestors` 뒤에 이 조직을 붙인 순서이고, ⑥의 드롭다운(이 조직부터 위로)은 그 반대 순서다.
- 하위 조직은 싣지 않는다. ⑦의 하위 조직 칸은 `GET /v1/organizations/{id}/children`으로 쪽을 나눠 받는다(2026-11-09 사용자 결정, #29).
- 요약(목록과 하위 조직 목록의 `items`, `ancestors`)은 `id`·`name`·`logoUrl`·`brandColor`·`initial`에 썸네일 칸 `kind`·`homepageDomain`과 상위 이름 사슬 `ancestorNames`(#176)만 싣는다. `ancestorNames`는 최상위부터 바로 위 상위 조직까지의 이름이고(최상위면 빈 목록) 목록 · 검색에서 "서울대학교 › 공과대학 › 컴퓨터공학부"처럼 이름 앞에 붙여 그린다. 같은 이름의 학과가 여러 학교에 있어 이름만으로는 고를 수 없기 때문이다.
- `kind`부터의 칸(#176)은 `verified` 뒤에 더했다. 비어 있으면 null이나 빈 목록이다. `identifiers`·`designations`는 조직 상세(조회 · 만들기 · 고치기 · 확인)에만 있고 요약 · 프로그램 응답에는 없다.
- `verified`(#139)는 확인 여부이고 `ancestors` 뒤에 더했다. 공개 조회에서는 늘 `true`이고 `false`는 관리자만 본다(위 "미확인 조직").
- `logoUrl`은 보여 줄 로고이고 `logoInherited`는 그것이 상위 조직의 로고인지다(위 "로고 이어 쓰기"). 예시의 삼성전자는 저장한 로고가 없어 삼성의 로고를 보여 준다.

### GET /v1/organizations

- 확인된 조직만 준다(미확인 조직은 `verified=false`로 관리자만, 위 "미확인 조직").
- 이름 순이다: 한글 가나다순, 그다음 영문 ABC순. 이름이 같으면 id 순이라 쪽을 넘겨도 겹치거나 빠지지 않는다. 다만 학교 안의 단위(단과대학 · 대학원 · 학과)는 그 밖의 조직 뒤에 따로 이름 순으로 온다(#176: 학과가 2만 곳 안팎이라 학교 · 회사를 덮지 않게).
- `page`는 0부터(기본 0), `size`는 1~100(기본 20)이다. 범위 밖이거나 숫자가 아니면 400, 마지막 쪽을 넘긴 `page`는 빈 `items`다.
- `totalCount`는 쪽과 관계없는 전체 조직 수다(확인된 조직만 센다).
- `q`는 이름 검색이다(#176): 이름에 그 글자가 든 조직만 주고(대소문자 무시, `%`·`_`도 글자 그대로) 이름이 그 글자로 시작하는 조직을 앞에 두고, 그 안에서 위처럼 학교 안의 단위를 뒤에 둔 이름 순이다. 앞뒤 공백을 지우고 한글은 조합형으로 맞추며 비면 검색하지 않는다. 100자를 넘으면 400. `totalCount`도 맞는 조직만 센다. 공개 목록은 지금처럼 확인된 조직만이고 운영자는 `verified=false`와 함께 써 미확인 조직을 찾는다.

### GET /v1/organizations/{id}

없으면 404다. 미확인 조직도 404다(관리자 토큰이면 `verified: false`로 준다). `{id}` 자리는 UUID만 받으므로 UUID 모양이 아니면 400이다.

### GET /v1/organizations/{id}/children

- 바로 아래 확인된 하위 조직만 준다. 그 아래는 그 하위 조직으로 다시 부른다.
- 정렬과 `page`·`size` 규칙(400 포함)은 목록과 같다. `totalCount`는 그 조직의 바로 아래 하위 조직 수다.
- 없는 조직이나 미확인 조직이면 404, 하위 조직이 없으면 빈 `items`와 `totalCount` 0이다. `{id}`가 UUID 모양이 아니면 400이다.

### POST /v1/organizations

```json
{"name": "삼성전자", "parentId": "0b7e…", "logoUrl": null, "brandColor": "#1528a4", "initial": null}
```

`name`만 필수다. 201과 만든 조직(위 예시라면 `brandColor`는 `#1528A4`, `initial`은 `삼`). #176의 칸(`kind`·`school`·`homepageDomain`·`address`·`coordinates`·`identifiers`·`designations`)도 함께 보낼 수 있다(모양은 응답과 같다).

### PUT /v1/organizations/{id}

본문은 만들기와 같고 값을 모두 바꾼다. 빠진 칸은 비우므로 바꾸지 않을 값도 함께 보낸다. 다만 #176에서 더한 칸은 빠지면 그대로 둔다: 옛 본문을 보내는 클라이언트가 가져온 값을 지우지 않게 하려는 것이다. 그 칸은 null을 보내면 비우고(`identifiers`·`designations`는 null이나 빈 목록이면 모두 지운다) 값을 보내면 바꾼다(목록은 통째로). 조회 응답으로 본문을 만들 때 `logoInherited`가 `true`면 `logoUrl`은 `null`로 보낸다(위 "로고 이어 쓰기"). 로고를 바꿀 때는 `logoUrl` 대신 `logoUploadId`를 보내고, 바꾸지 않으면 받은 `logoUrl`을 그대로 보낸다(업로드로 넣은 로고도). 200과 고친 조직.

### DELETE /v1/organizations/{id}

204. 하위 조직이 있으면 409 `HAS_CHILDREN`, 프로그램이 있으면 409 `HAS_PROGRAMS`, 현직업으로 고른 사람이 있으면 409 `HAS_CURRENT_JOBS`(#139), 없는 조직이면 404다. 여럿이면 그 가운데 하나가 나온다. `?mergeInto=`는 위 "미확인 조직"의 합치기다.

## 오류

| 상태 | code | 언제 |
| --- | --- | --- |
| 400 | | 형식이 틀린 값(`detail`에 칸 이름, #176의 칸: 모르는 종류 · 출처, 학교가 아닌데 학교 세부, 형식이 틀린 식별 번호 · 도메인 · 좌표, 같은 출처 · 같은 종류와 연도를 두 번, 100자를 넘는 `q`, `logoUrl`과 `logoUploadId`를 함께 보냄 포함), 읽을 수 없는 본문(필수 칸이 빠진 본문, UUID가 아닌 `logoUploadId` 포함), 없는 상위 조직, 미확인 조직을 상위로 고름, 자기 자신이나 하위 조직을 상위로 고름, 범위 밖 `page`·`size`, UUID가 아닌 `{id}`, 확인하기에 `verified: false`, 합치기: 확인된 원본 · 없는 대상 · 같은 조직 |
| 400 | `UPLOAD_NOT_FOUND`·`UPLOAD_MISMATCH` | 로고 업로드를 붙이지 못함([업로드 API](uploads.md) "붙이기 실패"). 다른 관리자가 올린 업로드도 `UPLOAD_NOT_FOUND`다 |
| 401 | | 쓰기와 `verified=false` 목록에 토큰이 없음·잘못됨·만료, 잘못되거나 만료된 Bearer(조회 포함) |
| 403 | | ADMIN 역할이 없는 토큰으로 만들기 · 지우기 · 확인 · `verified=false` 목록, 고치기에 `organization.edit`이 없음, 관리자가 아닌데 상위 조직을 바꿈(#136), 관리자가 아닌데 종류 · 학교 세부 · 식별 번호 · 연도별 표시를 바꿈(#176) |
| 404 | | 없는 조직, 공개 조회의 미확인 조직 |
| 409 | `HAS_CHILDREN` | 하위 조직이 있는 조직 지우기 |
| 409 | `HAS_PROGRAMS` | 프로그램이 있는 조직 지우기(#94) |
| 409 | `HAS_CURRENT_JOBS` | 현직업으로 고른 사람이 있는 조직 지우기(#139, 미확인 조직은 합치기를 쓴다) |
| 409 | `IDENTIFIER_TAKEN` | 다른 조직이 같은 출처의 같은 식별 번호를 가짐(#176) |
| 409 | `ORGANIZATION_NAME_TAKEN` | 미확인 조직의 이름을 다른 미확인 조직과 같게 고침(#139) |
| 502 | | 로고를 붙이다 저장소 호출 실패(같은 업로드 id로 다시 보내도 된다) |
| 503 | `STORAGE_DISABLED` | `logoUploadId`를 보냈는데 이 서버에 파일 저장소 설정이 없음 |

## 저장

`organizations`(V3, V8, V28, V37): `id`, `name`, `parent_id`(같은 표를 가리키는 외래 키, 자기 자신은 안 된다), `logo_url`, `brand_color`, `initial`, `created_at`, `verified`(V28, 기존 행은 `true`), V37의 `kind`·`school_kind`·`establishment`·`has_medical_school`·`school_unit`·`homepage_domain`·`road_address`·`lot_address`·`latitude`·`longitude`(모두 비어도 된다, 아래), `created_by`(V28, 만든 사람. 기존 행은 null이고 운영자 · 사용자가 만들 때 넣는다. 어느 응답에도 싣지 않는다. 탈퇴 30일 뒤 파기 작업과 계정 행 삭제 때 비운다). 색·첫 글자의 형식은 DB check로도 막는다. V3의 `slug`(유일 키·형식 check 포함)와 `description`은 V8에서 지웠다(description은 시안에 없는 칸).

- 미확인 이름 유일 색인 `organizations_unverified_name_key`는 `lower(name)`(정렬 `"C"`)에 `where not verified`를 건 부분 색인이다. 사용자가 이름으로 더할 때 `on conflict do nothing`으로 넣고 그 행을 읽는다. `verified`의 기본값 `true`는 남겨 두었다: 옛 서버로 되돌려도 운영자의 조직 만들기가 실패하지 않게 하려는 것이고, 지금 서버는 늘 값을 넣는다.
- 현직업(`profile_current_jobs`)이 조직별 직업(`organization_jobs`, 조직을 지우면 cascade)을 가리켜 고른 사람이 있는 조직은 지울 수 없다. 합치기에서 조직별 직업을 옮기는 일은 포트 `OrganizationJobTransfer`를 profile의 저장소가 구현한다(조직은 profile을 모른다).
- `name`은 ICU 한국어 정렬(`ko-KR-x-icu`)로 둔다. 이미지 기본 정렬(`en_US.utf8`)로는 '삼성'이 '네이버' 앞에 와서 이름 순 목록이 가나다순이 아니었다. 운영 DB도 ICU를 쓸 수 있는 PostgreSQL이어야 한다(공식 이미지와 pgvector 이미지는 된다).
- 상위 조직을 바꾸는 고치기는 트랜잭션 단위 잠금(`pg_advisory_xact_lock(hashtext('organizations.parent_id'))`)을 잡은 뒤 순환을 본다. 잠금이 없으면 동시에 서로를 상위로 고친 두 요청이 모두 저장되는 것을 확인했다.
- 고치기는 조직 행을 잠그고(select for update) 읽은 뒤 도메인 메서드로 바꿔 저장한다(#35). 상위 조직을 고르면 계층 잠금을 먼저 잡는다. `logoUploadId`가 있으면 같은 저장을 먼저 해 보고 되돌린 뒤 트랜잭션과 잠금 밖에서 붙이고 다시 저장한다([업로드 API](uploads.md) "붙이기"). 순환·없는 상위 조직은 붙이기 전에 400으로 끝난다.
- 올린 로고도 `logo_url`에 공개 주소 전체로 저장한다(#130, 까닭은 [업로드 API](uploads.md) "키와 주소 가운데 무엇을 저장하나"). 바꾸거나 뗀 옛 로고의 파일은 저장 직후, 지우거나 합친 조직의 로고 파일은 다음 하루 작업이 저장소에서 지운다. 하위 조직이 상위 로고 주소를 그대로 저장한 경우(위 `logoInherited`)처럼 다른 곳이 같은 주소를 쓰면 남긴다([업로드 API](uploads.md) "공개 파일 지우기").
- V37(#176)는 더하기만 했다. 종류 · 학교 세부 · 설립 구분은 DB check로도 막고 학교 세부는 `kind`가 `SCHOOL`일 때만 둔다(`kind`가 null이어도 막는다). 도메인 형식, 좌표 범위와 위도 · 경도가 함께 있는지도 check다.
- 주소 · 좌표는 조직 칸에 둔다. 2026-11-11 도메인 설계의 장소(place) 도메인은 아직 표가 없어서다. 장소 표가 생기면 조직이 장소를 가리키게 옮긴다(더하기만으로). 좌표는 원천 좌표나 도로명주소 좌표만 넣고, 결과 저장을 금지하는 지오코더(브이월드 · 카카오) 결과는 넣지 않는다.
- `organization_identifiers`(조직 × 출처가 기본 키, 출처 × 값이 유일 키 `organization_identifiers_value_key`)와 `organization_designations`(조직 × 종류 × 연도가 기본 키)는 조직을 지우면 함께 지워진다. 출처 · 표시 종류 이름은 서버의 고정 목록이고 출처가 늘 때마다 마이그레이션을 더하지 않게 DB check를 두지 않았다. 고치기는 보낸 목록으로 지우고 다시 넣는다.
- 이름 검색은 색인 없이 `ILIKE`로 확인된 조직을 훑는다. 가져오기 뒤 수만 행이면 충분하다고 보았고, 느려지면 `pg_trgm` 색인을 더한다(운영 DB에 확장을 켜는 일이라 그때 정한다).
- 이어 쓴 로고는 저장하지 않고 읽을 때 정한다. 응답 하나에 나오는 조직들의 위쪽 조직을 재귀 CTE 한 번으로 읽고 `Organization.displayLogoUrl`이 고르므로(#35) 상위 조직이 로고를 바꾸면 바로 반영된다. 상세의 `ancestors`와 고치기의 순환 확인도 같은 방법으로 위쪽 조직을 읽는다.
