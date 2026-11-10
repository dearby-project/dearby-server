# 조직 API

2026-11-09 사용자 결정: 조직은 별개 도메인이다(`domain/organization`, `application/organization`, adaptor의 저장소·컨트롤러). user·profile·project와 서로 참조하지 않는다. 조직은 프로그램을 여는 주체이고 상위 조직이 있을 수 있다(시안 ⑥: 삼성 › 삼성전자).

화면 기준은 메인 시안의 ⑤ 프로그램 화면, ⑥ 상위 조직 드롭다운, ⑦ 조직 화면이다. 1단계는 조직 항목, 공개 조회, 관리자의 만들기·고치기·지우기까지다. 조직별 프로그램 목록은 [프로그램 API](program.md)의 `GET /v1/organizations/{id}/programs`다(#94). ⑦의 개수 줄(n 프로그램 · n 모집 중 · n 지난 활동)은 그 목록 응답의 `totalCount`와 `activityCounts`로 그린다(#97. 조직 도메인은 프로그램·활동을 모르므로 조직 응답에는 싣지 않는다). 조직 팔로우, 이름 검색은 아직 없다. 로고는 #130부터 올린 파일(업로드 id)로도 넣는다. 초기 데이터는 넣지 않았고 조직은 관리자 API로 만든다.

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
- 만들기·고치기·지우기는 관리자(역할 ADMIN)만 한다(`@RolesAllowed(UserRole.Name.ADMIN)`). 토큰이 없으면 401이고 `WWW-Authenticate: Bearer` 헤더가 붙는다. ADMIN이 없는 토큰이면 403이다.
- 형식이 틀린 본문은 인가보다 먼저 확인하므로 토큰이 없어도 400이다(`@Valid`가 핸들러를 부르기 전에 돈다). 형식이 맞는 본문이어야 401·403이 나온다.
- 관리자 지정은 DB에서 직접 한다: `insert into user_roles (user_id, role) values ('<사용자 id>', 'ADMIN');`. 역할은 토큰을 발급할 때 넣으므로 그 사용자가 refresh하거나 다시 로그인한 뒤의 access token부터 ADMIN이 들어간다.

## 엔드포인트

| 메서드·경로 | 인가 | 요청 | 성공 응답 |
| --- | --- | --- | --- |
| GET /v1/organizations?page=&size= | 없음 | 없음 | 200 `{items: [요약], totalCount}` |
| GET /v1/organizations/{id} | 없음 | 없음 | 200 조직 |
| GET /v1/organizations/{id}/children?page=&size= | 없음 | 없음 | 200 `{items: [요약], totalCount}` |
| POST /v1/organizations | ADMIN | 조직 본문 | 201 조직 |
| PUT /v1/organizations/{id} | ADMIN | 조직 본문 | 200 조직 |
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
  ]
}
```

- `ancestors`는 상위 조직 사슬이다. 프로그램 응답의 `organization.ancestors`도 같은 사슬이다([프로그램 API](program.md), #97). 최상위가 맨 앞이고 마지막이 바로 위 상위 조직이며, 최상위 조직이면 빈 목록이다. ⑦의 경로 줄(삼성 › 삼성전자)은 `ancestors` 뒤에 이 조직을 붙인 순서이고, ⑥의 드롭다운(이 조직부터 위로)은 그 반대 순서다.
- 하위 조직은 싣지 않는다. ⑦의 하위 조직 칸은 `GET /v1/organizations/{id}/children`으로 쪽을 나눠 받는다(2026-11-09 사용자 결정, #29).
- 요약(목록과 하위 조직 목록의 `items`, `ancestors`)은 `id`·`name`·`logoUrl`·`brandColor`·`initial`만 싣는다.
- `logoUrl`은 보여 줄 로고이고 `logoInherited`는 그것이 상위 조직의 로고인지다(위 "로고 이어 쓰기"). 예시의 삼성전자는 저장한 로고가 없어 삼성의 로고를 보여 준다.

### GET /v1/organizations

- 이름 순이다: 한글 가나다순, 그다음 영문 ABC순. 이름이 같으면 id 순이라 쪽을 넘겨도 겹치거나 빠지지 않는다.
- `page`는 0부터(기본 0), `size`는 1~100(기본 20)이다. 범위 밖이거나 숫자가 아니면 400, 마지막 쪽을 넘긴 `page`는 빈 `items`다.
- `totalCount`는 쪽과 관계없는 전체 조직 수다.

### GET /v1/organizations/{id}

없으면 404다. `{id}` 자리는 UUID만 받으므로 UUID 모양이 아니면 400이다.

### GET /v1/organizations/{id}/children

- 바로 아래 하위 조직만 준다. 그 아래는 그 하위 조직으로 다시 부른다.
- 정렬과 `page`·`size` 규칙(400 포함)은 목록과 같다. `totalCount`는 그 조직의 바로 아래 하위 조직 수다.
- 없는 조직이면 404, 하위 조직이 없으면 빈 `items`와 `totalCount` 0이다. `{id}`가 UUID 모양이 아니면 400이다.

### POST /v1/organizations

```json
{"name": "삼성전자", "parentId": "0b7e…", "logoUrl": null, "brandColor": "#1528a4", "initial": null}
```

`name`만 필수다. 201과 만든 조직(위 예시라면 `brandColor`는 `#1528A4`, `initial`은 `삼`).

### PUT /v1/organizations/{id}

본문은 만들기와 같고 값을 모두 바꾼다. 빠진 칸은 비우므로 바꾸지 않을 값도 함께 보낸다. 조회 응답으로 본문을 만들 때 `logoInherited`가 `true`면 `logoUrl`은 `null`로 보낸다(위 "로고 이어 쓰기"). 로고를 바꿀 때는 `logoUrl` 대신 `logoUploadId`를 보내고, 바꾸지 않으면 받은 `logoUrl`을 그대로 보낸다(업로드로 넣은 로고도). 200과 고친 조직.

### DELETE /v1/organizations/{id}

204. 하위 조직이 있으면 409 `HAS_CHILDREN`, 프로그램이 있으면 409 `HAS_PROGRAMS`, 없는 조직이면 404다. 둘 다 있으면 둘 중 하나가 나온다.

## 오류

| 상태 | code | 언제 |
| --- | --- | --- |
| 400 | | 형식이 틀린 값(`detail`에 칸 이름, `logoUrl`과 `logoUploadId`를 함께 보냄 포함), 읽을 수 없는 본문(필수 칸이 빠진 본문, UUID가 아닌 `logoUploadId` 포함), 없는 상위 조직, 자기 자신이나 하위 조직을 상위로 고름, 범위 밖 `page`·`size`, UUID가 아닌 `{id}` |
| 400 | `UPLOAD_NOT_FOUND`·`UPLOAD_MISMATCH` | 로고 업로드를 붙이지 못함([업로드 API](uploads.md) "붙이기 실패"). 다른 관리자가 올린 업로드도 `UPLOAD_NOT_FOUND`다 |
| 401 | | 쓰기에 토큰이 없음·잘못됨·만료, 잘못되거나 만료된 Bearer(조회 포함) |
| 403 | | ADMIN 역할이 없는 토큰으로 쓰기 |
| 404 | | 없는 조직 |
| 409 | `HAS_CHILDREN` | 하위 조직이 있는 조직 지우기 |
| 409 | `HAS_PROGRAMS` | 프로그램이 있는 조직 지우기(#94) |
| 502 | | 로고를 붙이다 저장소 호출 실패(같은 업로드 id로 다시 보내도 된다) |
| 503 | `STORAGE_DISABLED` | `logoUploadId`를 보냈는데 이 서버에 파일 저장소 설정이 없음 |

## 저장

`organizations`(V3, V8): `id`, `name`, `parent_id`(같은 표를 가리키는 외래 키, 자기 자신은 안 된다), `logo_url`, `brand_color`, `initial`, `created_at`. 색·첫 글자의 형식은 DB check로도 막는다. V3의 `slug`(유일 키·형식 check 포함)와 `description`은 V8에서 지웠다(description은 시안에 없는 칸).

- `name`은 ICU 한국어 정렬(`ko-KR-x-icu`)로 둔다. 이미지 기본 정렬(`en_US.utf8`)로는 '삼성'이 '네이버' 앞에 와서 이름 순 목록이 가나다순이 아니었다. 운영 DB도 ICU를 쓸 수 있는 PostgreSQL이어야 한다(공식 이미지와 pgvector 이미지는 된다).
- 상위 조직을 바꾸는 고치기는 트랜잭션 단위 잠금(`pg_advisory_xact_lock(hashtext('organizations.parent_id'))`)을 잡은 뒤 순환을 본다. 잠금이 없으면 동시에 서로를 상위로 고친 두 요청이 모두 저장되는 것을 확인했다.
- 고치기는 조직 행을 잠그고(select for update) 읽은 뒤 도메인 메서드로 바꿔 저장한다(#35). 상위 조직을 고르면 계층 잠금을 먼저 잡는다. `logoUploadId`가 있으면 같은 저장을 먼저 해 보고 되돌린 뒤 트랜잭션과 잠금 밖에서 붙이고 다시 저장한다([업로드 API](uploads.md) "붙이기"). 순환·없는 상위 조직은 붙이기 전에 400으로 끝난다.
- 올린 로고도 `logo_url`에 공개 주소 전체로 저장한다(#130, 까닭은 [업로드 API](uploads.md) "키와 주소 가운데 무엇을 저장하나"). 바뀐 옛 로고의 파일은 저장소에 남는다.
- 이어 쓴 로고는 저장하지 않고 읽을 때 정한다. 응답 하나에 나오는 조직들의 위쪽 조직을 재귀 CTE 한 번으로 읽고 `Organization.displayLogoUrl`이 고르므로(#35) 상위 조직이 로고를 바꾸면 바로 반영된다. 상세의 `ancestors`와 고치기의 순환 확인도 같은 방법으로 위쪽 조직을 읽는다.
