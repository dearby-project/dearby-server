# 조직 API

2026-11-09 사용자 결정: 조직은 별개 도메인이다(`domain/organization`, `application/organization`, adaptor의 저장소·컨트롤러). user·profile·project를 참조하지 않는다(profile은 현직업의 조직으로 이 도메인을 한 방향으로 부른다, #139). 조직은 프로그램을 여는 주체이고 상위 조직이 있을 수 있다(시안 ⑥: 삼성 › 삼성전자).

화면 기준은 메인 시안의 ⑤ 프로그램 화면, ⑥ 상위 조직 드롭다운, ⑦ 조직 화면이다. 1단계는 조직 항목, 공개 조회, 관리자의 만들기·고치기·지우기까지다. 조직별 프로그램 목록은 [프로그램 API](program.md)의 `GET /v1/organizations/{id}/programs`다(#94). ⑦의 개수 줄(n 프로그램 · n 모집 중 · n 지난 활동)은 그 목록 응답의 `totalCount`와 `activityCounts`로 그린다(#97. 조직 도메인은 프로그램·활동을 모르므로 조직 응답에는 싣지 않는다). 조직 팔로우, 이름 검색은 아직 없다. 로고는 #130부터 올린 파일(업로드 id)로도 넣는다. 초기 데이터는 넣지 않았고 조직은 관리자 API로 만든다. 2026-11-11(#139)부터 사용자도 현직업을 고르며 목록에 없는 조직을 이름으로 더할 수 있고, 그 조직은 운영자가 확인하기 전까지 미확인이다(아래 "미확인 조직").

## 항목

| 칸 | 뜻 | 규칙 |
| --- | --- | --- |
| `id` | 조직 id(UUID) | 서버가 정한다. 주소에 쓴다(아래 "주소") |
| `name` | 이름 | 필수. 앞뒤 공백을 지우고 100자까지. 공백(전각 공백, 줄 바꿈 없는 공백 포함)뿐이면 400. 다른 조직과 같아도 된다 |
| `parentId` | 상위 조직 | 선택. 아래 "상위 조직" |
| `logoUrl` | 로고 주소 | 선택. `https://`로 시작하는 500자까지 |
| `logoUploadId` | 올린 로고 | 요청에만 있다(#130). 그 관리자가 [업로드 API](uploads.md)로 `purpose` `ORGANIZATION_LOGO`(png·jpeg·webp, 2MB까지)로 받은 업로드 id. 서버가 붙여 공개 주소를 `logoUrl`로 저장하고 응답에는 `logoUrl`로 온다. `logoUrl`과 함께 보내면 400(`detail` "요청 값이 올바르지 않습니다: logoUrlOrUploadId") |
| `brandColor` | 브랜드 색 | 선택. `#RRGGBB`이고 소문자로 보내도 대문자로 저장한다 |
| `initial` | 첫 글자 | 공백이 아닌 한 글자. 비우면 이름의 첫 글자를 쓴다 |
| `verified` | 확인 여부 | 응답에만 있다(#139). 운영자가 만든 조직은 `true`, 사용자가 이름으로 더한 조직은 확인 전까지 `false`. 공개 조회에서는 늘 `true`다 |

썸네일(디자인 시스템 Thumbnail 규칙): 로고가 있으면 로고를, 없으면 `brandColor` 바탕에 `initial`을 그린다. 색도 없으면 앱 기본색 바탕이다(시안의 이매진컵처럼 로고도 색도 없는 경우). 로고가 없는 조직의 응답에는 상위 조직의 로고가 들어갈 수 있다(아래 "로고 이어 쓰기").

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
| GET /v1/organizations?page=&size= | 없음 | 없음 | 200 `{items: [요약], totalCount}` |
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
  "verified": true
}
```

- `ancestors`는 상위 조직 사슬이다. 프로그램 응답의 `organization.ancestors`도 같은 사슬이다([프로그램 API](program.md), #97). 최상위가 맨 앞이고 마지막이 바로 위 상위 조직이며, 최상위 조직이면 빈 목록이다. ⑦의 경로 줄(삼성 › 삼성전자)은 `ancestors` 뒤에 이 조직을 붙인 순서이고, ⑥의 드롭다운(이 조직부터 위로)은 그 반대 순서다.
- 하위 조직은 싣지 않는다. ⑦의 하위 조직 칸은 `GET /v1/organizations/{id}/children`으로 쪽을 나눠 받는다(2026-11-09 사용자 결정, #29).
- 요약(목록과 하위 조직 목록의 `items`, `ancestors`)은 `id`·`name`·`logoUrl`·`brandColor`·`initial`만 싣는다.
- `verified`(#139)는 확인 여부이고 `ancestors` 뒤에 더했다. 공개 조회에서는 늘 `true`이고 `false`는 관리자만 본다(위 "미확인 조직").
- `logoUrl`은 보여 줄 로고이고 `logoInherited`는 그것이 상위 조직의 로고인지다(위 "로고 이어 쓰기"). 예시의 삼성전자는 저장한 로고가 없어 삼성의 로고를 보여 준다.

### GET /v1/organizations

- 확인된 조직만 준다(미확인 조직은 `verified=false`로 관리자만, 위 "미확인 조직").
- 이름 순이다: 한글 가나다순, 그다음 영문 ABC순. 이름이 같으면 id 순이라 쪽을 넘겨도 겹치거나 빠지지 않는다.
- `page`는 0부터(기본 0), `size`는 1~100(기본 20)이다. 범위 밖이거나 숫자가 아니면 400, 마지막 쪽을 넘긴 `page`는 빈 `items`다.
- `totalCount`는 쪽과 관계없는 전체 조직 수다(확인된 조직만 센다).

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

`name`만 필수다. 201과 만든 조직(위 예시라면 `brandColor`는 `#1528A4`, `initial`은 `삼`).

### PUT /v1/organizations/{id}

본문은 만들기와 같고 값을 모두 바꾼다. 빠진 칸은 비우므로 바꾸지 않을 값도 함께 보낸다. 조회 응답으로 본문을 만들 때 `logoInherited`가 `true`면 `logoUrl`은 `null`로 보낸다(위 "로고 이어 쓰기"). 로고를 바꿀 때는 `logoUrl` 대신 `logoUploadId`를 보내고, 바꾸지 않으면 받은 `logoUrl`을 그대로 보낸다(업로드로 넣은 로고도). 200과 고친 조직.

### DELETE /v1/organizations/{id}

204. 하위 조직이 있으면 409 `HAS_CHILDREN`, 프로그램이 있으면 409 `HAS_PROGRAMS`, 현직업으로 고른 사람이 있으면 409 `HAS_CURRENT_JOBS`(#139), 없는 조직이면 404다. 여럿이면 그 가운데 하나가 나온다. `?mergeInto=`는 위 "미확인 조직"의 합치기다.

## 오류

| 상태 | code | 언제 |
| --- | --- | --- |
| 400 | | 형식이 틀린 값(`detail`에 칸 이름, `logoUrl`과 `logoUploadId`를 함께 보냄 포함), 읽을 수 없는 본문(필수 칸이 빠진 본문, UUID가 아닌 `logoUploadId` 포함), 없는 상위 조직, 미확인 조직을 상위로 고름, 자기 자신이나 하위 조직을 상위로 고름, 범위 밖 `page`·`size`, UUID가 아닌 `{id}`, 확인하기에 `verified: false`, 합치기: 확인된 원본 · 없는 대상 · 같은 조직 |
| 400 | `UPLOAD_NOT_FOUND`·`UPLOAD_MISMATCH` | 로고 업로드를 붙이지 못함([업로드 API](uploads.md) "붙이기 실패"). 다른 관리자가 올린 업로드도 `UPLOAD_NOT_FOUND`다 |
| 401 | | 쓰기와 `verified=false` 목록에 토큰이 없음·잘못됨·만료, 잘못되거나 만료된 Bearer(조회 포함) |
| 403 | | ADMIN 역할이 없는 토큰으로 만들기 · 지우기 · 확인 · `verified=false` 목록, 고치기에 `organization.edit`이 없음, 관리자가 아닌데 상위 조직을 바꿈(#136) |
| 404 | | 없는 조직, 공개 조회의 미확인 조직 |
| 409 | `HAS_CHILDREN` | 하위 조직이 있는 조직 지우기 |
| 409 | `HAS_PROGRAMS` | 프로그램이 있는 조직 지우기(#94) |
| 409 | `HAS_CURRENT_JOBS` | 현직업으로 고른 사람이 있는 조직 지우기(#139, 미확인 조직은 합치기를 쓴다) |
| 409 | `ORGANIZATION_NAME_TAKEN` | 미확인 조직의 이름을 다른 미확인 조직과 같게 고침(#139) |
| 502 | | 로고를 붙이다 저장소 호출 실패(같은 업로드 id로 다시 보내도 된다) |
| 503 | `STORAGE_DISABLED` | `logoUploadId`를 보냈는데 이 서버에 파일 저장소 설정이 없음 |

## 저장

`organizations`(V3, V8, V28): `id`, `name`, `parent_id`(같은 표를 가리키는 외래 키, 자기 자신은 안 된다), `logo_url`, `brand_color`, `initial`, `created_at`, `verified`(V28, 기존 행은 `true`), `created_by`(V28, 만든 사람. 기존 행은 null이고 운영자 · 사용자가 만들 때 넣는다. 어느 응답에도 싣지 않는다. 탈퇴 30일 뒤 파기 작업과 계정 행 삭제 때 비운다). 색·첫 글자의 형식은 DB check로도 막는다. V3의 `slug`(유일 키·형식 check 포함)와 `description`은 V8에서 지웠다(description은 시안에 없는 칸).

- 미확인 이름 유일 색인 `organizations_unverified_name_key`는 `lower(name)`(정렬 `"C"`)에 `where not verified`를 건 부분 색인이다. 사용자가 이름으로 더할 때 `on conflict do nothing`으로 넣고 그 행을 읽는다. `verified`의 기본값 `true`는 남겨 두었다: 옛 서버로 되돌려도 운영자의 조직 만들기가 실패하지 않게 하려는 것이고, 지금 서버는 늘 값을 넣는다.
- 현직업(`profile_current_jobs`)이 조직별 직업(`organization_jobs`, 조직을 지우면 cascade)을 가리켜 고른 사람이 있는 조직은 지울 수 없다. 합치기에서 조직별 직업을 옮기는 일은 포트 `OrganizationJobTransfer`를 profile의 저장소가 구현한다(조직은 profile을 모른다).
- `name`은 ICU 한국어 정렬(`ko-KR-x-icu`)로 둔다. 이미지 기본 정렬(`en_US.utf8`)로는 '삼성'이 '네이버' 앞에 와서 이름 순 목록이 가나다순이 아니었다. 운영 DB도 ICU를 쓸 수 있는 PostgreSQL이어야 한다(공식 이미지와 pgvector 이미지는 된다).
- 상위 조직을 바꾸는 고치기는 트랜잭션 단위 잠금(`pg_advisory_xact_lock(hashtext('organizations.parent_id'))`)을 잡은 뒤 순환을 본다. 잠금이 없으면 동시에 서로를 상위로 고친 두 요청이 모두 저장되는 것을 확인했다.
- 고치기는 조직 행을 잠그고(select for update) 읽은 뒤 도메인 메서드로 바꿔 저장한다(#35). 상위 조직을 고르면 계층 잠금을 먼저 잡는다. `logoUploadId`가 있으면 같은 저장을 먼저 해 보고 되돌린 뒤 트랜잭션과 잠금 밖에서 붙이고 다시 저장한다([업로드 API](uploads.md) "붙이기"). 순환·없는 상위 조직은 붙이기 전에 400으로 끝난다.
- 올린 로고도 `logo_url`에 공개 주소 전체로 저장한다(#130, 까닭은 [업로드 API](uploads.md) "키와 주소 가운데 무엇을 저장하나"). 바꾸거나 뗀 옛 로고의 파일은 저장 직후, 지우거나 합친 조직의 로고 파일은 다음 하루 작업이 저장소에서 지운다. 하위 조직이 상위 로고 주소를 그대로 저장한 경우(위 `logoInherited`)처럼 다른 곳이 같은 주소를 쓰면 남긴다([업로드 API](uploads.md) "공개 파일 지우기").
- 이어 쓴 로고는 저장하지 않고 읽을 때 정한다. 응답 하나에 나오는 조직들의 위쪽 조직을 재귀 CTE 한 번으로 읽고 `Organization.displayLogoUrl`이 고르므로(#35) 상위 조직이 로고를 바꾸면 바로 반영된다. 상세의 `ancestors`와 고치기의 순환 확인도 같은 방법으로 위쪽 조직을 읽는다.
