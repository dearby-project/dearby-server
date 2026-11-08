# 조직 API

2026-11-09 사용자 결정: 조직은 별개 도메인이다(`domain/organization`, `application/organization`, adaptor의 저장소·컨트롤러). user·profile·project와 서로 참조하지 않는다. 조직은 프로그램을 여는 주체이고 상위 조직이 있을 수 있다(시안 ⑥: 삼성 › 삼성전자).

화면 기준은 메인 시안의 ⑤ 프로그램 화면, ⑥ 상위 조직 드롭다운, ⑦ 조직 화면이다. 1단계는 조직 항목, 공개 조회, 관리자의 만들기·고치기·지우기까지다. 조직별 프로그램 목록과 개수 줄(n 프로그램 · n 모집 중 · n 지난 활동), 조직 팔로우, 이름 검색, 로고 파일 저장은 아직 없다. 초기 데이터는 넣지 않았고 조직은 관리자 API로 만든다.

## 항목

| 칸 | 뜻 | 규칙 |
| --- | --- | --- |
| `id` | 조직 id(UUID) | 서버가 정한다 |
| `slug` | 웹 주소에 쓰는 이름 | 필수. 아래 "slug" |
| `name` | 이름 | 필수. 앞뒤 공백을 지우고 100자까지. 다른 조직과 같아도 된다 |
| `description` | 소개 | 선택. 1000자까지, 공백뿐이면 비운다 |
| `parentId` | 상위 조직 | 선택. 아래 "상위 조직" |
| `logoUrl` | 로고 주소 | 선택. `https://`로 시작하는 500자까지. 파일 저장은 위치를 정한 뒤 붙인다 |
| `brandColor` | 브랜드 색 | 선택. `#RRGGBB`이고 소문자로 보내도 대문자로 저장한다 |
| `initial` | 첫 글자 | 공백이 아닌 한 글자. 비우면 이름의 첫 글자를 쓴다 |

썸네일(디자인 시스템 Thumbnail 규칙): 로고가 있으면 로고를, 없으면 `brandColor` 바탕에 `initial`을 그린다. 색도 없으면 앱 기본색 바탕이다(시안의 이매진컵처럼 로고도 색도 없는 경우).

## slug

- 소문자 `a`~`z`와 숫자를 하이픈 하나로 이은 2~40자다. 하이픈으로 시작하거나 끝나지 않고 두 번 잇지 않는다. `samsung-electronics`는 되고 `-samsung`, `samsung-`, `samsung--x`, `Samsung`, `삼성`은 400이다.
- 다른 조직이 쓰는 slug면 409 `SLUG_ALREADY_TAKEN`이다.
- 웹 주소의 첫 경로로 쓰므로 웹 최상위 경로와 겹칠 수 있는 이름은 예약어로 막는다(400). 웹 경로를 정하면 이 목록(`OrganizationSlug`)을 그것과 맞춘다.
    - 화면·자원: `activities` `programs` `organizations` `orgs` `events` `cards` `projects` `regions` `fields` `tags` `apps` `users` `profiles` `profile` `discover` `explore` `search` `map` `calendar` `feed` `follow` `following` `followers` `favorites` `notifications` `settings` `me` `my` `home` `wallet` `qr` `share` `invite`
    - 로그인·계정: `auth` `login` `logout` `signin` `signout` `signup` `join` `register` `account` `oauth` `callback` `verify`
    - 서버·정적 파일: `admin` `api` `v1` `www` `app` `static` `assets` `public` `images` `img` `media` `files` `uploads` `cdn` `health` `status` `robots` `sitemap` `favicon` `manifest` `well-known`
    - 안내·정책: `about` `help` `support` `contact` `terms` `privacy` `policy` `legal` `blog` `news` `docs` `faq` `careers` `jobs` `press` `download`
    - 그 밖: `dearby` `official` `system` `null` `undefined` `new` `edit`
- 고치기도 예약어를 다시 본다. 나중에 예약어가 된 slug를 쓰는 조직은 slug를 바꿔야 다른 칸도 고칠 수 있다.
- 고치기로 slug를 바꾸면 예전 웹 주소는 열리지 않는다. 옛 주소를 넘겨 주는 기록은 두지 않는다.
- 한글 이름에서 자동으로 만들지 않는다. 관리자가 만들 때 정한다(예: 삼성전자는 `samsung-electronics`).

## 상위 조직

- `parentId`로 바로 위 상위 조직 하나를 가리킨다. 상위의 상위도 둘 수 있다(삼성 › 삼성전자 › …).
- 자기 자신이나 자기 하위 조직(몇 단계 아래든)을 상위로 고르면 400이다. 두 조직을 동시에 서로의 상위로 고쳐도 하나만 저장된다(상위 조직을 바꾸는 고치기는 DB 잠금으로 차례를 정한다).
- 없는 조직을 상위로 고르면 400이다.
- 하위 조직이 있는 조직은 지울 수 없다(409 `HAS_CHILDREN`). 하위 조직을 먼저 옮기거나 지운다.
- 단계 수는 막지 않는다. 시안의 "최대 5단계"는 드롭다운과 로고 계승을 그릴 때의 규칙으로 보고 앱이 맞춘다.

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
| GET /v1/organizations/slug/{slug} | 없음 | 없음 | 200 조직 |
| POST /v1/organizations | ADMIN | 조직 본문 | 201 조직 |
| PUT /v1/organizations/{id} | ADMIN | 조직 본문 | 200 조직 |
| DELETE /v1/organizations/{id} | ADMIN | 없음 | 204 |

### 조직(조회·만들기·고치기 응답)

```json
{
  "id": "6f1c…",
  "slug": "samsung-electronics",
  "name": "삼성전자",
  "description": null,
  "logoUrl": null,
  "brandColor": "#1528A4",
  "initial": "삼",
  "ancestors": [
    {"id": "0b7e…", "slug": "samsung", "name": "삼성", "logoUrl": "https://example.com/samsung.png", "brandColor": "#1528A4", "initial": "삼"}
  ],
  "children": []
}
```

- `ancestors`는 상위 조직 사슬이다. 최상위가 맨 앞이고 마지막이 바로 위 상위 조직이며, 최상위 조직이면 빈 목록이다. ⑦의 경로 줄(삼성 › 삼성전자)은 `ancestors` 뒤에 이 조직을 붙인 순서이고, ⑥의 드롭다운(이 조직부터 위로)은 그 반대 순서다.
- `children`은 바로 아래 하위 조직이다(이름 순). 그 아래는 그 조직을 다시 조회한다.
- 요약(목록의 `items`, `ancestors`, `children`)은 `id`·`slug`·`name`·`logoUrl`·`brandColor`·`initial`만 싣는다.
- `logoUrl`은 그 조직에 저장한 값 그대로다. 상위 조직의 로고를 물려받아 채우지 않는다.

### GET /v1/organizations

- 이름 순이다: 한글 가나다순, 그다음 영문 ABC순. 이름이 같으면 id 순이라 쪽을 넘겨도 겹치거나 빠지지 않는다.
- `page`는 0부터(기본 0), `size`는 1~100(기본 20)이다. 범위 밖이거나 숫자가 아니면 400, 마지막 쪽을 넘긴 `page`는 빈 `items`다.
- `totalCount`는 쪽과 관계없는 전체 조직 수다.

### GET /v1/organizations/{id}, GET /v1/organizations/slug/{slug}

없으면 404다. `{id}` 자리는 UUID만 받으므로 UUID 모양이 아니면 400이다. slug는 글자 그대로 찾는다(대문자는 없는 slug라 404).

### POST /v1/organizations

```json
{"slug": "samsung-electronics", "name": "삼성전자", "description": null, "parentId": "0b7e…", "logoUrl": null, "brandColor": "#1528a4", "initial": null}
```

`slug`와 `name`만 필수다. 201과 만든 조직(위 예시라면 `brandColor`는 `#1528A4`, `initial`은 `삼`).

### PUT /v1/organizations/{id}

본문은 만들기와 같고 값을 모두 바꾼다. 빠진 칸은 비우므로 바꾸지 않을 값도 함께 보낸다. 200과 고친 조직.

### DELETE /v1/organizations/{id}

204. 하위 조직이 있으면 409 `HAS_CHILDREN`, 없는 조직이면 404다.

## 오류

| 상태 | code | 언제 |
| --- | --- | --- |
| 400 | | 형식이 틀린 값(`detail`에 칸 이름), 읽을 수 없는 본문(필수 칸이 빠진 본문 포함), 예약어 slug, 없는 상위 조직, 자기 자신이나 하위 조직을 상위로 고름, 범위 밖 `page`·`size`, UUID가 아닌 `{id}` |
| 401 | | 쓰기에 토큰이 없음·잘못됨·만료, 잘못되거나 만료된 Bearer(조회 포함) |
| 403 | | ADMIN 역할이 없는 토큰으로 쓰기 |
| 404 | | 없는 조직 |
| 409 | `SLUG_ALREADY_TAKEN` | 다른 조직이 쓰는 slug |
| 409 | `HAS_CHILDREN` | 하위 조직이 있는 조직 지우기 |

## 저장

`organizations`(V5): `id`, `slug`(유일), `name`, `description`, `parent_id`(같은 표를 가리키는 외래 키, 자기 자신은 안 된다), `logo_url`, `brand_color`, `initial`, `created_at`. slug·색·첫 글자의 형식은 DB check로도 막는다.

- `name`은 ICU 한국어 정렬(`ko-KR-x-icu`)로 둔다. 이미지 기본 정렬(`en_US.utf8`)로는 '삼성'이 '네이버' 앞에 와서 이름 순 목록이 가나다순이 아니었다. 운영 DB도 ICU를 쓸 수 있는 PostgreSQL이어야 한다(공식 이미지와 pgvector 이미지는 된다).
- 상위 조직을 바꾸는 고치기는 트랜잭션 단위 잠금(`pg_advisory_xact_lock(hashtext('organizations.parent_id'))`)을 잡은 뒤 순환을 본다. 잠금이 없으면 동시에 서로를 상위로 고친 두 요청이 모두 저장되는 것을 확인했다.
