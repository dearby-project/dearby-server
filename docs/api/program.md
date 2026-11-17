# 프로그램 API

프로그램은 조직이 여는 것이다(메인 시안 ⑤ 프로그램 화면: SSAFY, 카카오테크 부트캠프). 조직과 별개 도메인이고(`domain/program`, `application/program`, adaptor의 저장소·컨트롤러) 조직과 태그를 한 방향으로 참조한다. 조직과 태그는 프로그램을 모른다. 활동(기수·회차, [활동 API](activity.md)), 발견, 팔로우, 맞춤 대기열이 모두 이 프로그램을 가리킨다.

1단계(fixabley/dearby-server#94)는 프로그램 항목, 태그 사전, 공개 조회(한 건·목록·조직별 목록), 관리자의 만들기·고치기·지우기까지다. 화면 기준은 메인 시안의 ⑤ 프로그램 화면, ⑬ 발견의 프로그램 행, ㉒ 맞춤 대기열 카드다.

공개 조회(fixabley/dearby-server#97)가 응답에 상위 조직 사슬(`organization.ancestors`), 활동 개수(`activityCounts`, ⑤의 개수 줄), 최근 활동 날짜(`latestActivityDate`)를 더하고, 조직별 목록을 최근 활동 순으로 바꾸며 그 조직의 개수 합을 실었다(⑦).

아직 없는 것: 발견 행의 "활동 n개", 발견의 순서·검색·필터와 필터 구성, 팔로우, 대기열. 커버·로고는 #130부터 올린 파일(업로드 id)로도 넣는다. 초기 데이터는 넣지 않았고 프로그램과 태그는 관리자 API로 만든다. 프로그램에 딸린 활동은 [활동 API](activity.md)에 있다(#95).

## 항목

| 칸 | 뜻 | 규칙 | 근거 |
| --- | --- | --- | --- |
| `id` | 프로그램 id(UUID) | 서버가 정한다. 주소에 쓴다 | 조직과 같다(#29) |
| `organizationId` | 여는 조직 | 필수. 없는 조직이나 미확인 조직(#139, [조직 API](organization.md) "미확인 조직")이면 400. 고치기로 다른 조직에 옮길 수 있다 | ⑤의 조직 줄, ⑬ 행의 조직 줄 |
| `name` | 이름 | 필수. 앞뒤 공백을 지우고 100자까지. 공백뿐이면 400. 한 조직 안에서는 하나만(대소문자 무시, 409 `PROGRAM_NAME_TAKEN`), 다른 조직의 프로그램과는 같아도 된다 | ⑤ 이름, ⑬ 프로그램명. 길이와 유일 규칙은 정한 것 |
| `kind` | 종류 | 필수. 아래 "종류" | ⑤ 종류 줄, ⑬ 행의 종류 라벨, ⑭·⑭-b 필터 시트의 두 목록 |
| `mode` | 종류가 속한 목록 | 응답에만 있다. `PROGRAM`이나 `EVENT`. 서버가 `kind`로 정한다 | ⑬·⑬-b의 프로그램 \| 이벤트 전환 |
| `description` | 설명 | 선택. 앞뒤 공백을 지운 한 줄 200자까지(줄바꿈 400). 비우면 null | ⑬ 행의 설명 두 줄(넘치면 말줄임), ㉒ ⓘ 시트의 설명. 길이는 정한 것 |
| `brandColor` | 브랜드 색 | 선택. `#RRGGBB`이고 소문자로 보내도 대문자로 저장한다 | ⑤ 배너(커버가 없으면 브랜드 색), ㉒ 카드의 바탕 |
| `cover` | 커버 | 선택. 응답은 `{url, width, height}`. 요청은 그것이나 `{uploadId, width, height}`(아래 "이미지"). null이거나 칸 모두 | ⑤ 배너, ㉒ 카드 전면, 활동 상세 맨 위 |
| `logo` | 로고 | 선택. `cover`와 같다 | ⑤ 배너에 걸친 로고, ⑬ 행의 썸네일 |
| `websiteUrl` | 공식 사이트 | 선택. `https://`로 시작하고 공백·제어 문자가 없는 500자까지(이미지 주소와 같은 규칙) | ⑤ 맨 아래의 "공식 사이트 kakaotechbootcamp.com" 링크(#95에서 더함) |
| `tagIds`·`tags` | 태그 | 요청은 태그 id 목록(`tagIds`), 응답은 `{id, name}` 목록(`tags`). 10개까지, 넣은 순서대로. 겹치거나 없는 태그면 400 | ⑤의 태그 칩, ㉒ 카드의 분야 칩. 개수는 정한 것 |
| `organization` | 여는 조직의 요약 | 응답에만 있다. 조직 목록의 요약과 같은 다섯 칸(`id`·`name`·`logoUrl`·`brandColor`·`initial`)에 상위 조직 사슬 `ancestors`(#97)를 더하고, 그 뒤에 썸네일 칸 `kind`·`homepageDomain`(#176, [조직 API](organization.md) "썸네일")과 `autoIconUrl`, 지역 `region`(#212, 조직 API "지역")을 더한 것 | ⑬ 행의 조직 이름과 썸네일 대체 글자, ⑤의 조직 줄, ⑥의 조직 드롭다운 |
| `activityCounts` | 활동 개수 | 응답에만 있다(#97). `{open, upcoming, closed}`: 지금 모집 중, 모집 예정, 그 밖(지난 3년 안). 아래 "활동 개수" | ⑤ 개수 줄, ⑦ 프로그램 행의 모집 중 배지 |
| `latestActivityDate` | 최근 활동 날짜 | 응답에만 있다(#97). 아래 "활동 개수" | ⑦ 프로그램 행의 "최근 활동 2026년 10월" |

글 칸의 길이는 보낸 그대로 센다(인가보다 먼저 보는 형식 검사라 정리하기 전의 값을 본다). 앞뒤 공백도 글자로 세고, 풀어 쓴 자모로 붙여 넣은 한글은 자모 수로 센다. 이름·설명·태그 이름에는 줄바꿈 같은 제어 문자를 쓸 수 없다.

이미지(`cover`·`logo`):

* 요청은 `url`과 `uploadId` 가운데 정확히 하나와 `width`·`height`를 보낸다. 둘 다 보내거나 둘 다 빼면 400(`detail` "요청 값이 올바르지 않습니다: cover.urlOrUploadId", 형식 검사라 토큰이 없어도 400)이다. `width`·`height`가 빠지면 읽을 수 없는 본문 400이다.
* `url`은 `https://`로 시작하고 공백·제어 문자가 없는 500자까지, `width`·`height`는 픽셀 크기로 1~20000이다.
* `uploadId`(#130)는 그 관리자가 [업로드 API](uploads.md)로 받은 업로드 id다. 커버는 `purpose` `PROGRAM_COVER`(5MB까지), 로고는 `PROGRAM_LOGO`(2MB까지)로 받는다(png·jpeg·webp). 서버가 붙여 공개 주소를 `url`로 저장하므로 응답은 늘 `{url, width, height}`다. 커버와 로고에 같은 업로드 id를 넣으면 400이다.
* 업로드로 넣어도 크기는 올리는 쪽이 잰 값을 보낸다. 서버는 이미지를 열지 않으므로 주소로 넣든 업로드로 넣든 크기가 맞는지 확인하지 않는다.
* 고치기는 전체 바꾸기라 받은 응답의 `{url, width, height}`를 그대로 보내면 그 이미지가 그대로 남는다(업로드로 넣은 이미지도). 바꾸는 칸만 `{uploadId, width, height}`로 보낸다.
* 크기는 화면이 저해상도 이미지를 가릴 때 쓴다. ㉒ 대기열 카드는 커버의 짧은 변이 600px 미만이면 커버를 쓰지 않는다(아래 "썸네일과 커버").

## 여는 쪽(host)

2026-11-11 사용자 결정(#117, 1안): 프로그램은 조직이 열거나 사용자가 연다. 사용자가 연 프로그램은 조직이 없어 `organizationId` · `organization`이 null이고, 응답의 `host`가 여는 쪽을 늘 담는다. 앱 · 웹은 조직 줄 · 썸네일 · 개설자 줄을 `host`로 그린다(`organization`은 조직 사슬 `ancestors`가 필요한 곳에만 쓴다).

```json
"host": {"type": "ORGANIZATION", "id": "1062…", "name": "삼성", "logoUrl": "https://example.com/samsung.png", "brandColor": "#1428A0", "initial": "삼", "handle": null}
"host": {"type": "USER", "id": null, "name": "김도윤", "logoUrl": "https://…/public/profile-images/22e2….jpg", "brandColor": null, "initial": "김", "handle": "doyun"}
```

| 칸 | 타입 | null | 뜻 |
| --- | --- | --- | --- |
| `type` | `ORGANIZATION` · `USER` | 아니오 | 여는 쪽. 모르는 값은 `ORGANIZATION`처럼 다룬다 |
| `id` | UUID | `USER`면 null | 조직 id(`organization.id`와 같다). 사용자 id는 싣지 않는다(사용자는 `handle`로 가리킨다) |
| `name` | 글 | 아니오 | 조직 이름, 또는 연 사람의 프로필 이름 |
| `logoUrl` | https 주소 | 예 | 조직: 보여 줄 로고(상위 조직에서 이어 쓴 로고 포함, `organization.logoUrl`과 같다). 사용자: 프로필 사진(`imageUrl`) |
| `brandColor` | `#RRGGBB` | 예 | 조직의 브랜드 색. 사용자는 늘 null |
| `initial` | 한 글자 | 아니오 | 썸네일 대체 글자: 조직의 첫 글자, 사용자는 프로필 이름의 첫 글자 |
| `handle` | 글 | `ORGANIZATION`이면 null | 사용자의 프로필 주소 핸들(웹 `/users/{handle}`, [프로필 API](profile.md)) |

* 조직이 여는 프로그램(지금까지의 모든 프로그램)은 `organizationId` · `organization`이 그대로 있고 `host`는 그 조직의 요약이다. 기존 응답의 칸은 바뀌지 않고 `host`만 더해진다.
* 사용자가 연 프로그램은 `organizationId: null`, `organization: null`, `host.type: USER`다. 앱이 `organization`을 옵셔널로 읽게 바뀐 뒤에 이 프로그램이 공개 목록에 나온다(iOS #74 · Android #76).
* 연 사람이 탈퇴하면(또는 프로필이 없으면) 그 프로그램은 공개 조회에서 빠진다(아래 "공개 범위와 숨김"). 그래도 그 프로그램이 보이는 곳(운영자 · 운영하는 사람의 조회, 담은 사람의 내 활동 · 프로필 활동, 내 프로그램)에서는 `host`가 null이다. 화면은 `host`를 null일 수 있게 읽는다.
* `name`은 프로필 이름이고, 프로필 이름이 비었으면 핸들이다.
* 시안의 "작성자"(개설자 줄의 역할 · 확인 표시)는 이력(#101)이 생긴 뒤 `host`에 칸을 더한다. 지금은 없다(무소속과 같다).

## 사용자가 여는 프로그램

2026-11-11 사용자 결정(#117): 사용자가 연 프로그램은 운영자 승인 없이 공개 범위대로 바로 보인다.

* 만들기(`POST /v1/programs`)에서 `organizationId`를 빼거나 null로 보내면 사용자가 여는 프로그램이다. 로그인한 누구나 열 수 있고(권한이 필요 없다) 만든 사람이 그 프로그램의 개설자 역할을 받는다([권한 · 역할 API](role.md)). 프로필이 없으면 409 `PROFILE_REQUIRED`다(`host`가 프로필이다).
* 사용자가 연 프로그램은 수집한 범위가 아니다: 개설자가 역할을 만들고 공동 운영자에게 준다(role.md "수집한 범위").
* 이름은 연 사람마다 하나다(대소문자 무시, 409 `PROGRAM_NAME_TAKEN`). 다른 사람의 프로그램과는 같아도 된다.
* 조직이 여는 프로그램과 사용자가 연 프로그램은 서로 바꿀 수 없다(고치기에서 `organizationId`를 null ↔ 값으로 바꾸면 운영자가 아니면 403, 운영자도 400 `organizationId`). 권한 사슬과 개설자의 뜻이 바뀌기 때문이다.
* 운영자가 아니면 커버 · 로고를 임의 주소(`url`)로 넣을 수 없고 업로드 id로만 넣는다(400 `cover.url` · `logo.url`). 고치기에서 지금 저장된 주소를 그대로 보내는 것은 된다(받은 응답을 그대로 보내는 고치기). 조직 범위에서 권한을 받은 사람도 같다.
* 소개 세 칸(둘째 시안 L②-d, 모두 선택): `recommendedFor`(이런 분께 추천해요) · `goodToKnow`(미리 알면 좋아요) · `takeaways`(얻어 가는 것). 칸마다 글 줄 목록(10줄까지, 줄마다 앞뒤 공백을 지운 한 줄 100자까지, 빈 줄은 400)이고 빼면 빈 목록이다. 비면 상세에 그 묶음이 없다. 조직 프로그램에도 쓸 수 있다.
* 소개 글은 지금의 `description`(한 줄 200자)이다. 링크는 `websiteUrl`이다.
* 지우기는 지금처럼 바로 지운다(되살리는 경로 없음, 2026-11-11 조율 세션 답). README "사용자 리소스는 soft delete" 규칙과 다르다: 활동이 있으면 409 `HAS_ACTIVITIES`, 참가 기록이 있는 활동은 409 `HAS_PARTICIPATIONS`라 참여 이력은 사라지지 않는다.
* 새 회차는 서버 복제 없이 클라이언트가 받은 활동에서 id를 빼고 이름 · 일정을 바꿔 `POST /v1/activities`로 만든다.
* 이슈 본문의 "연관 프로그램"과 시안의 "작성자"(내 이력의 역할)는 이번 범위 밖이다(이력 #101 뒤).
* 남용 대비는 운영자 숨김만으로 시작한다(사용자당 개설 수 제한 없음, 조율 세션 답 4).
* 운영자가 `organizationId` 없이 만들면 운영자 본인이 연 사용자 프로그램이 된다(host는 운영자의 프로필, 개설자 역할은 붙지 않는다: 운영자는 체계 밖이다. 프로필이 없으면 409 `PROFILE_REQUIRED`). 조직 프로그램을 만들 때 `organizationId`를 빠뜨리지 않는다.
* 소개 세 칸과 `tagIds`의 목록 안에 null을 넣으면 400이다.

## 공개 범위와 숨김

| `visibility` | 뜻 |
| --- | --- |
| `PUBLIC` | 발견(목록 · 개수)에 바로 나온다 |
| `LINK_ONLY` | 링크(id)로만 열린다. 목록 · 개수 · 홈에 나오지 않는다. 사용자가 여는 프로그램의 기본값(시안 ㉙-b2 · L②-b "링크를 받은 사람만") |

* 만들기에서 빼면 조직 프로그램은 `PUBLIC`(지금까지와 같다), 사용자 프로그램은 `LINK_ONLY`다. 고치기에서 빼면 지금 값 그대로다(전체 바꾸기의 예외: 이 칸을 모르는 관리 화면이 공개 범위를 바꾸지 않게). 개설자만 보는 비공개는 두지 않는다.
* 운영자는 숨길 수 있다(`PUT /v1/programs/{id}/hidden`, 풀기는 `DELETE`, ADMIN만). 응답의 `hiddenAt`이 숨긴 시각이다. 숨김은 프로그램 단위다(회차 하나만 숨기기 없음).

| 조회 | PUBLIC | LINK_ONLY | 숨김 · 연 사람 탈퇴 |
| --- | --- | --- | --- |
| `GET /v1/programs`, `GET /v1/organizations/{id}/programs`(목록 · `totalCount` · 조직의 `activityCounts`) | 나온다 | 빠진다 | 빠진다 |
| `GET /v1/activities`(홈, `programId` 없이) | 나온다 | 빠진다 | 빠진다 |
| `GET /v1/programs/{id}`, `GET /v1/activities?programId=`, `GET /v1/programs/{id}/activities`, `GET /v1/activities/{id}` | 열린다 | 열린다 | 404. 운영자와 그 프로그램을 운영하는 사람(`program.edit`, 개설자 포함)의 토큰이면 열린다 |
| 내 활동 · 프로필 활동 · 내 프로그램(`GET /v1/my-programs`) | 나온다 | 나온다 | 나온다(본인 기록은 거르지 않는다) |

* 규칙의 기준은 `ProgramView.viewable`(Kotlin)이고 목록 · 개수의 SQL은 `adaptor/persistence/ProgramListing.kt`가 같은 규칙을 한 벌 더 둔다. 바꿀 때는 둘을 함께 바꾼다.
* "연 사람 탈퇴"는 연 사람의 계정이 탈퇴했거나 프로필이 없는 것이다(`host`를 만들 수 없다).
* 숨긴 프로그램도 개설자는 보고 고치고 활동을 만들 수 있다(권한 판정은 공개 여부를 보지 않는다).
* 참가 기록 쓰기(내 활동 담기 · 단계 기록)는 공개 규칙을 보지 않는다: 숨긴 프로그램의 활동도 id를 알면 담을 수 있다(본인 기록이고 다른 사람에게 보이지 않는다). 앱 참여 신청은 열리는 프로그램만 받는다(숨기면 새 신청은 404, 이미 있는 신청자와 운영하는 사람의 결정은 그대로, [참가 기록 API](participation.md) "앱 참여 신청").

## 운영자용 목록

`GET /v1/programs`는 공개 호출(조건을 하나도 보내지 않음)의 결과가 그대로다. 어드민 프로그램 관리(#182)를 위해 운영자(ADMIN)만 쓰는 조건 네 개를 더했다.

| 조건 | 값 | 뜻 |
| --- | --- | --- |
| `includeHidden` | `true`·`false`(기본 `false`) | `true`면 숨긴 프로그램과 연 사람이 탈퇴한(`host`가 null인) 프로그램, 곧 공개 조회로 열리지 않는 것을 더한다 |
| `includeLinkOnly` | `true`·`false`(기본 `false`) | `true`면 `LINK_ONLY` 프로그램을 더한다 |
| `host` | `ORGANIZATION`·`USER` | 여는 쪽으로 거른다. 조직이 여는 것만, 또는 사용자가 연 것만. 모르는 값은 400 `host` |
| `q` | 글 | 이름 검색: [조직 API](organization.md)의 `q`와 같은 규칙으로 이름에 그 글자가 든 프로그램만(대소문자 무시, `%`·`_`도 글자 그대로), 앞뒤 공백을 지우고 한글은 조합형으로 맞추며 비면 검색하지 않는다. 100자를 넘으면 400 `q` |

* 조건끼리는 모두 만족해야 한다(AND). `includeHidden`과 `includeLinkOnly`는 둘 다 `false`면 공개 목록과 같은 범위이고, 켜는 만큼 범위가 넓어진다. 각 항목의 `visibility`·`hiddenAt`·`host`로 어떤 것인지 가린다.
* 정렬(이름 순, 같으면 id 순), `page`·`size`, `totalCount`(거른 결과의 전체 수)는 공개 목록과 같다. `q`가 있어도 이름 앞쪽 일치를 앞에 두지 않는다(조직 검색과 다르다: 이름 순을 유지해 쪽 넘김이 같은 규칙이다).
* `q`는 누구나 쓴다([발견 API](discover.md) "검색"): `q`만 보내면 공개 목록을 이름으로 거른다. 나머지 조건을 하나라도 보내면(값이 기본값과 같아도) 운영자만 쓴다. 토큰이 없으면 401, ADMIN이 아니면 403이다. 조직 목록의 `verified=false`와 같은 규칙이다. 조건을 무시하고 공개 결과를 주면 어드민 화면이 숨긴 것을 못 보는 이유를 알 수 없어서 거절로 정했다.
* 조건은 `GET /v1/programs`에만 있다. 조직별 목록·활동 목록은 그대로다.
* 규칙의 기준은 `ProgramListing.filtered`(SQL)이고 `ProgramView.viewable`과 함께 바꾼다. 마이그레이션은 없다.

## 종류

시안 ⑭·⑭-b의 필터 시트는 종류를 두 목록으로 나눈다("어드민 필터 구성은 두 목록(kinds.program · kinds.event)을 따로 가집니다"). 프로그램마다 종류 하나를 두고, 어느 목록인지(`mode`)는 종류가 정한다.

| `kind` | 화면 이름 | `mode` |
| --- | --- | --- |
| `BOOTCAMP` | 부트캠프 | `PROGRAM` |
| `CLUB` | 동아리 | `PROGRAM` |
| `CONTEST` | 공모전 | `PROGRAM` |
| `HACKATHON` | 해커톤 | `PROGRAM` |
| `STUDY` | 스터디 | `PROGRAM` |
| `OTHER` | 기타 | `PROGRAM` |
| `CONFERENCE` | 컨퍼런스 | `EVENT` |
| `MEETUP` | 밋업 | `EVENT` |
| `LECTURE` | 강연 | `EVENT` |
| `WORKSHOP` | 워크숍 | `EVENT` |

* 화면 이름·순서·아이콘·노출은 서버의 필터 구성이 정한다(시안 ⑭ 설명, 뒤 이슈). 그 전까지는 위 표의 이름을 쓴다.
* 종류는 늘 수 있다. 앱은 모르는 `kind`를 받아도 멈추지 않아야 하고, 그때 어느 탭에 둘지는 `mode`로 정한다.
* 활동 행과 활동 상세의 종류 라벨도 그 활동이 속한 프로그램의 종류다(아래 "결정과 근거").

## 썸네일과 커버

`cover`·`logo`·`brandColor`는 이 프로그램에 넣은 값 그대로다. 조직 응답의 `logoUrl`이 "보여 줄 로고"(상위 조직의 로고를 이어 쓴 값)인 것과 뜻이 다르다. 화면마다 대신 그리는 규칙이 달라서(㉒는 작은 커버를 버리고, ⑤ 배너는 커버가 없으면 색만 칠한다) 서버가 보여 줄 값 하나를 정하지 않고, 받은 프로그램을 고쳐 그대로 보내도 대신 그린 값이 저장되지 않는다.

| 그릴 것 | 순서 |
| --- | --- |
| 로고(⑤ 아바타, ⑬ 썸네일) | `logo.url`, 없으면 조직 썸네일 순서([조직 API](organization.md) "썸네일": `organization.logoUrl`(상위 조직에서 이어 쓴 로고 포함) → `autoIconUrl` → 회사면 Brandfetch → 종류 아이콘), 없으면 바탕색에 `organization.initial` |
| 바탕색 | `brandColor`, 없으면 `organization.brandColor`, 없으면 앱 기본색(청록 `#007F80`). 시안의 "로고 대표색"을 이 칸으로 읽었다(아래 "정한 것") |
| ⑤ 배너 | `cover`, 없으면 바탕색만 |
| ㉒ 대기열 카드 | `cover`가 있고 `min(cover.width, cover.height)`가 600 이상이면 커버 전면, 아니면 로고(위 순서)와 바탕색 |

* 썸네일의 대체 글자는 조직의 첫 글자다(⑬-b: 코틀린 멀티플랫폼 워크숍의 썸네일은 Kotlin User Group Seoul의 K). 프로그램에는 첫 글자 칸이 없다.
* 조직의 `brandColor`는 상위 조직에서 이어 쓰지 않는다([조직 API](organization.md) "로고 이어 쓰기"). 색이 없는 하위 조직의 프로그램은 상위 조직의 로고에 앱 기본색 바탕이 될 수 있다.

## 태그

태그 사전은 프로그램에 붙이는 낱말의 목록이다(⑤의 태그 칩: 데이터·AI, 클라우드, 프로젝트, 멘토링). 따로 둔 작은 도메인이고(`domain/tag`, `application/tag`) 다른 도메인을 참조하지 않는다. 프로그램이 태그를 id로 가리킨다.

| 칸 | 뜻 | 규칙 |
| --- | --- | --- |
| `id` | 태그 id(UUID) | 서버가 정한다. 이름을 고쳐도 그대로다 |
| `name` | 이름 | 필수. 앞뒤 공백을 지우고 30자까지. 공백뿐이면 400. 같은 이름은 하나만(대소문자 무시, 409 `TAG_NAME_TAKEN`) |

* 범주 칸은 없다. 어느 태그가 발견의 "분야"인지는 필터 구성이 정한다(시안 ⑦-FL: "분야 = 필터 구성 분야 섹션에 노출된 태그"). 분야 화면과 분야 팔로우는 태그 id를 쓴다(시안 ⑦-F 설명: "팔로우 대상 종류 FIELD (태그 id)").
* 분야 목록 · 화면(`GET /v1/fields` · `/v1/fields/{id}` · `/v1/fields/{id}/programs`, #106)은 [지역 · 분야 API](region-field.md)에 있다. 필터 구성(#98) 전이라 지금은 모든 태그가 분야다.
* 이름을 바꾸면 그 태그를 붙인 프로그램은 새 이름으로 보인다.
* 붙인 곳이 있는 태그는 지울 수 없다(409 `TAG_IN_USE`). 프로그램에서 먼저 뗀다. 그 태그를 붙인 공개 프로그램은 `GET /v1/fields/{id}/programs`(#106)로 찾는다(숨긴 · 링크 공개 프로그램은 운영자용 목록에서 찾는다).
* 한글은 조합형(NFC)으로 맞춰 저장한다. 풀어 쓴 자모로 붙여 넣은 이름도 같은 이름으로 본다. 프로그램 이름도 같다.

## 공통

* 기본 경로·JSON 이름·오류 본문은 [로그인 API](auth.md) "공통"과 같다. 열거 값은 대문자 이름 그대로 쓴다(`BOOTCAMP`, `EVENT`).
* 조회는 토큰 없이 부른다. 잘못됐거나 만료된 Bearer를 붙이면 조회도 401이다.
* 만들기·고치기·지우기는 관리자(역할 ADMIN)나 권한이 있는 사용자가 한다(#136, [권한 · 역할 API](role.md)): 만들기는 `organizationId` 조직(또는 상위 조직)에서 `program.create`, 고치기는 `program.edit`, 지우기는 개설자. 운영자가 아닌 사람이 만들면 그 프로그램의 개설자 역할을 받는다. 다른 조직으로 옮기는 고치기는 관리자만 한다(값이 바뀔 때만). 토큰이 없으면 401(`WWW-Authenticate: Bearer`), 권한이 없으면 403이다. 관리자 지정은 [조직 API](organization.md) "공통"과 같고 관리자의 동작은 그대로다.
* 태그 만들기·고치기·지우기는 지금처럼 관리자만 한다.
* 형식이 틀린 본문은 인가보다 먼저 확인하므로 토큰이 없어도 400이다. 형식이 맞는 본문이어야 401·403이 나온다. 없는 조직·태그, 겹친 태그, 같은 이름처럼 저장할 때 아는 것은 관리자 토큰이어야 나온다.

## 엔드포인트

| 메서드·경로 | 인가 | 요청 | 성공 응답 |
| --- | --- | --- | --- |
| GET /v1/programs?page=&size= | 없음 | 없음 | 200 `{items: [프로그램], totalCount}` |
| GET /v1/programs/{id} | 없음(운영자면 숨긴 것도) | 없음 | 200 프로그램 + `followerCount` · `following`([팔로우 API](follow.md) "조직 · 시리즈 페이지의 칸") |
| GET /v1/organizations/{id}/programs?page=&size= | 없음 | 없음 | 200 `{items: [프로그램], totalCount, activityCounts}` |
| POST /v1/programs | ADMIN 또는 `program.create`(#136), `organizationId` 없으면 로그인한 누구나(#117) | 프로그램 본문 | 201 프로그램 |
| PUT · DELETE /v1/programs/{id}/hidden | ADMIN | 없음 | 200 프로그램(#117) |
| PUT /v1/programs/{id} | ADMIN 또는 `program.edit` | 프로그램 본문 | 200 프로그램 |
| DELETE /v1/programs/{id} | ADMIN 또는 개설자 | 없음 | 204 |
| GET /v1/my-programs | 로그인 | 없음 | 200 `{items: [프로그램], totalCount}` |
| GET /v1/tags?page=&size= | 없음 | 없음 | 200 `{items: [태그], totalCount}` |
| GET /v1/regions/{code}/programs · /v1/fields/{id}/programs | 없음 | 없음 | 200 `{items: [프로그램], totalCount, activityCounts}`([지역 · 분야 API](region-field.md), #106) |
| POST /v1/tags | ADMIN | `{name}` | 201 태그 |
| PUT /v1/tags/{id} | ADMIN | `{name}` | 200 태그 |
| DELETE /v1/tags/{id} | ADMIN | 없음 | 204 |

### 프로그램(조회·만들기·고치기 응답, 목록의 항목)

```json
{
  "id": "a776…",
  "name": "SSAFY",
  "kind": "BOOTCAMP",
  "mode": "PROGRAM",
  "description": "삼성 청년 SW·AI 아카데미, 1년 무료 교육과 월 지원금, 수료 뒤 취업 지원까지",
  "brandColor": "#1428A0",
  "cover": {"url": "https://example.com/ssafy-cover.png", "width": 1200, "height": 630},
  "logo": null,
  "websiteUrl": "https://www.ssafy.com",
  "tags": [
    {"id": "320f…", "name": "데이터·AI"},
    {"id": "4eb7…", "name": "웹·앱"}
  ],
  "organization": {"id": "1062…", "name": "삼성", "logoUrl": "https://example.com/samsung.png", "brandColor": "#1428A0", "initial": "삼", "kind": "COMPANY", "homepageDomain": "samsung.com", "autoIconUrl": null, "region": "경기 수원시"},
  "activityCounts": {"open": 1, "upcoming": 0, "closed": 0},
  "latestActivityDate": "2026-12-18",
  "host": {"type": "ORGANIZATION", "id": "1062…", "name": "삼성", "logoUrl": "https://example.com/samsung.png", "brandColor": "#1428A0", "initial": "삼", "handle": null},
  "visibility": "PUBLIC",
  "hiddenAt": null,
  "recommendedFor": [],
  "goodToKnow": [],
  "takeaways": []
}
```

* 한 건과 목록의 항목, 만들기·고치기 응답, 활동 응답 안의 `program`이 같은 모양이다(시안 설명 글의 ProgramSummary). 예시의 끝 세 칸은 #97이 더했다.
* `host` · `visibility` · `hiddenAt` · `recommendedFor` · `goodToKnow` · `takeaways`(#117)는 끝에 더했다. 사용자가 연 프로그램은 `organization`이 null이다(위 "여는 쪽(host)").
* `tags`는 붙인 순서다.
* `organization.logoUrl`은 조직 API처럼 보여 줄 로고다(그 조직의 로고, 없으면 가장 가까운 상위 조직의 로고).
* `organization.ancestors`는 [조직 API](organization.md)의 조직 응답과 같은 상위 조직 사슬이다: 최상위가 맨 앞, 마지막이 바로 위 상위 조직, 최상위 조직이면 빈 목록. 항목은 조직 요약(다섯 칸과 #176의 `kind`·`homepageDomain`·`autoIconUrl`·`ancestorNames`, #212의 `region`)이고 각자 보여 줄 로고를 싣는다. ⑥의 드롭다운(이 조직부터 위로)은 `organization` 뒤에 `ancestors`를 거꾸로 붙인 순서라 조직 조회를 따로 부르지 않는다.

### 활동 개수

* `activityCounts`는 응답을 만든 시각의 그 프로그램 활동 수다. 모집 상태와 지난 3년의 뜻은 [활동 API](activity.md) "모집 상태"·"지난 활동 묶음"과 같다: `open` + `upcoming` + `closed`는 공개 목록 `GET /v1/activities?programId=`의 `totalCount`와 같다(3년보다 오래된 활동은 어디에도 세지 않는다).
* 시안 ⑤의 개수 줄 "1 모집 중 · 0 모집 예정 · 0 지난 활동"이 `open`·`upcoming`·`closed`다. `closed`에는 모집은 끝났지만 활동 기간이 진행 중이거나 앞으로인 활동, 모집 기간이 없는 활동도 든다.
* `latestActivityDate`는 그 프로그램 활동들의 기준일(활동 API "지난 활동 묶음"의 기준일) 가운데 가장 늦은 날이다. 앞으로의 날짜도 들고 3년 창은 보지 않는다. 활동이 없거나 날짜가 하나도 없으면 null. ⑦ 행에는 "최근 활동 2026년 10월"로 보이는데, 앞으로의 날짜일 때 어떤 글로 보일지는 화면이 정한다.
* 셈은 프로그램 저장소가 `activities` 표를 읽기만 해서 한다(program은 activity 도메인을 모른다). 쪽마다 프로그램 id로 묶은 집계 한 번이다.

### GET /v1/programs

* 이름 순이다(한글 가나다순, 그다음 영문 ABC순). 이름이 같으면 id 순이라 쪽을 넘겨도 겹치거나 빠지지 않는다.
* `page`는 0부터(기본 0), `size`는 1~100(기본 20)이다. 범위 밖이거나 숫자가 아니면 400, 마지막 쪽을 넘긴 `page`는 빈 `items`다.
* `totalCount`는 쪽과 관계없는 전체 프로그램 수다.
* 관리 화면용 목록이다. 발견(⑬)의 순서(모집 중 → 모집 예정 → 나머지)와 검색·필터는 뒤 이슈가 따로 만든다.

### GET /v1/programs/{id}

없으면 404다. `{id}`가 UUID 모양이 아니면 400이다.

### GET /v1/organizations/{id}/programs

* 그 조직에 바로 딸린 프로그램만 준다. 하위 조직의 프로그램은 그 하위 조직으로 다시 부른다(⑦ 삼성전자 화면의 프로그램은 삼성전자의 것만이다).
* 최근 활동 순이다(#97, 그 전에는 이름 순): `latestActivityDate` 내림차순, 활동 날짜가 없는 프로그램은 끝, 같으면 이름 순, 그다음 id 순이라 쪽을 넘겨도 겹치거나 빠지지 않는다(분이 바뀌어도 이 순서는 바뀌지 않는다).
* `page`·`size` 규칙은 목록과 같다. `totalCount`는 그 조직에 바로 딸린 프로그램 수다.
* `activityCounts`(#97)는 그 조직에 바로 딸린 모든 프로그램의 `activityCounts` 합이다(쪽의 합이 아니다). ⑦의 개수 줄 "3 프로그램 · 0 모집 중 · 5 지난 활동"은 `totalCount` · `activityCounts.open` · `activityCounts.closed`다. 하위 조직의 프로그램은 세지 않는다(시안의 삼성전자는 하위 조직이 없어 판별할 수 없어 목록과 같은 결로 정했다).
* 없는 조직이나 미확인 조직이면 404, 프로그램이 없으면 빈 `items`, `totalCount` 0, 개수 모두 0이다.

### GET /v1/my-programs

내가 운영하는 프로그램(#117 개설자 보기). 받은 역할로 `program.edit`을 가진 프로그램 전부다(개설자 포함, 조직이나 상위 조직에서 받은 역할도). 권한 판정의 목록용 SQL([권한 · 역할 API](role.md) "판정")을 쓴다.

* 이름 순(같으면 id 순)이고 쪽을 나누지 않는다(`page` · `size` 없음, `totalCount`는 `items` 수). 한 사람이 운영하는 프로그램은 많지 않다고 보았다.
* 운영자도 자기가 받은 역할만 나온다(운영자의 전체 권한으로 모든 프로그램이 나오지 않는다).
* 항목은 프로그램 응답 그대로다. 토큰이 없으면 401.

### POST /v1/programs

```json
{
  "organizationId": "1062…",
  "name": "SSAFY",
  "kind": "BOOTCAMP",
  "description": "삼성 청년 SW·AI 아카데미, 1년 무료 교육과 월 지원금, 수료 뒤 취업 지원까지",
  "brandColor": "#1428a0",
  "cover": {"url": "https://example.com/ssafy-cover.png", "width": 1200, "height": 630},
  "logo": null,
  "websiteUrl": "https://www.ssafy.com",
  "tagIds": ["320f…", "4eb7…"]
}
```

* 커버·로고를 올린 파일로 넣을 때는 `"cover": {"uploadId": "22e2…", "width": 1200, "height": 630}`처럼 보낸다(위 "이미지").
* `organizationId`·`name`·`kind`가 필수다. 가장 작은 본문은 `{"organizationId": "…", "name": "…", "kind": "CONTEST"}`이다.
* `description`·`brandColor`·`cover`·`logo`·`websiteUrl`은 빼거나 null이면 없는 것이다. `tagIds`는 빼면 빈 목록이고 null을 보내면 400이다.
* 빠진 `organizationId`·`kind`, 모르는 `kind`(소문자 포함), `cover`·`logo` 안에서 빠진 `width`·`height`, UUID가 아닌 `uploadId`는 읽을 수 없는 본문 400이다. 그 밖의 형식 오류는 `detail`에 칸 이름이 실린다(`cover.width`처럼).
* 201과 만든 프로그램.

### PUT /v1/programs/{id}

* 본문은 만들기와 같고 값을 모두 바꾼다. 빠진 칸은 비우므로 바꾸지 않을 값도 함께 보낸다(`tagIds`를 빼면 태그를 모두 뗀다). `websiteUrl`(#95에서 더한 칸)도 같다: 이 칸을 모르고 보낸 고치기는 공식 사이트를 비운다.
* 받은 프로그램을 고쳐 그대로 보내도 된다. 본문이 모르는 칸(`id`·`mode`·`tags`·`organization`)은 무시하므로 `organizationId`와 `tagIds`만 채워 보낸다.
* 같은 프로그램을 동시에 고치면 차례로 저장되어 나중 것이 남는다.
* 200과 고친 프로그램. 없는 프로그램이면 404다.

### DELETE /v1/programs/{id}

204. 붙인 태그도 함께 떼어진다(태그 사전의 태그는 남는다). 없는 프로그램이면 404이고, 지운 프로그램은 조회·목록·고치기에서 빠진다(404). 조직처럼 바로 지운다(되살리는 경로 없음).

활동이 있는 프로그램은 지울 수 없다(409 `HAS_ACTIVITIES`, #95). 활동을 먼저 지우거나 다른 프로그램으로 옮긴다([활동 API](activity.md)).

### 태그

```json
{"id": "320f…", "name": "데이터·AI"}
```

* `GET /v1/tags`: 이름 순이고 `page`·`size`·`totalCount` 규칙은 프로그램 목록과 같다.
* `POST /v1/tags`: `{"name": "데이터·AI"}`. 201과 만든 태그.
* `PUT /v1/tags/{id}`: 이름을 바꾼다. 200과 바뀐 태그. 없는 태그면 404다.
* `DELETE /v1/tags/{id}`: 204. 없는 태그면 404, 붙인 곳이 있으면 409 `TAG_IN_USE`다.

## 오류

| 상태 | code | 언제 |
| --- | --- | --- |
| 400 | | 형식이 틀린 값(`detail`에 칸 이름, 이미지의 `url`과 `uploadId`를 함께 보내거나 둘 다 뺌 포함), 읽을 수 없는 본문(필수 칸이 빠진 본문, 모르는 `kind` 포함), 없는 조직이나 미확인 조직(`organizationId`), 없는 태그·겹친 태그(`tagIds`), 범위 밖 `page`·`size`, UUID가 아닌 `{id}`, 커버와 로고에 같은 업로드 id |
| 400 | `UPLOAD_NOT_FOUND`·`UPLOAD_MISMATCH` | 커버·로고 업로드를 붙이지 못함([업로드 API](uploads.md) "붙이기 실패"). 다른 관리자가 올린 업로드도 `UPLOAD_NOT_FOUND`다 |
| 401 | | 쓰기에 토큰이 없음·잘못됨·만료, 잘못되거나 만료된 Bearer(조회 포함) |
| 403 | | 권한이 없는 토큰으로 쓰기(#136: 프로그램은 `program.create` · `program.edit` · 개설자, 태그는 ADMIN), 관리자가 아닌데 다른 조직으로 옮김 |
| 404 | | 없는 프로그램, 없는 태그(`/v1/tags/{id}`), 없는 조직이나 미확인 조직(`/v1/organizations/{id}/programs`) |
| 409 | `PROGRAM_NAME_TAKEN` | 그 조직에 같은 이름의 프로그램이 있음(만들기, 이름이나 조직을 바꾸는 고치기), 사용자가 연 프로그램은 연 사람마다 같은 이름(#117) |
| 409 | `PROFILE_REQUIRED` | 프로필 없이 사용자 프로그램 만들기(#117) |
| 409 | `TAG_NAME_TAKEN` | 같은 이름의 태그가 있음(만들기·이름 바꾸기) |
| 409 | `TAG_IN_USE` | 붙인 곳이 있는 태그 지우기 |
| 409 | `HAS_ACTIVITIES` | 활동이 있는 프로그램 지우기 |
| 409 | `HAS_PROGRAMS` | 프로그램이 있는 조직 지우기(`DELETE /v1/organizations/{id}`, [조직 API](organization.md)) |
| 502 | | 커버·로고를 붙이다 저장소 호출 실패(같은 업로드 id로 다시 보내도 된다) |
| 503 | `STORAGE_DISABLED` | 업로드 id를 보냈는데 이 서버에 파일 저장소 설정이 없음 |

## 저장

V22가 새 테이블 셋을 더한다. 기존 테이블과 행은 바꾸지 않는다. V23(#95)이 `programs.website_url` 칸을 더했다(기존 프로그램은 null).

* `tags`: `id`, `name`(ICU 한국어 정렬), `created_at`. 유일 색인 `tags_name_key`는 `lower(name)`이고 색인의 정렬은 `"C"`다(같은지만 보므로 ICU 정렬 순서에 기대지 않게 했다. DB 이미지의 ICU 버전이 바뀌어도 색인을 다시 만들지 않는다).
* `programs`: `id`, `organization_id`(조직을 가리키는 외래 키, 프로그램이 있는 조직은 지울 수 없다), `name`(ICU 한국어 정렬), `kind`, `description`, `brand_color`, `cover_url`·`cover_width`·`cover_height`, `logo_url`·`logo_width`·`logo_height`, `website_url`(V23), `created_at`, `updated_at`. 활동(`activities.program_id`, V23)이 이 표를 가리키고 활동이 있는 프로그램은 지울 수 없다(저장소는 그 외래 키의 이름만 알아 409 `HAS_ACTIVITIES`로 바꾼다).
    * 종류·색 형식과 "이미지 세 칸은 모두 없거나 모두 있다"는 DB check로도 막는다. 종류를 늘릴 때는 `programs_kind_check`도 함께 바꾼다.
    * 유일 색인 `programs_organization_name_key`는 `(organization_id, lower(name))`이고(정렬은 태그처럼 `"C"`) 조직별 목록의 색인도 겸한다.
    * `mode`는 저장하지 않는다(`ProgramKind`가 정한다).
* `program_tags`: `program_id`(프로그램을 지우면 함께 지워진다), `tag_id`(붙은 태그는 사전에서 지울 수 없다), `position`(붙인 순서, 0부터). 고치기는 통째 저장이라 지우고 다시 넣는다.
* 업로드로 넣은 커버·로고도 같은 `cover_url`·`logo_url`에 공개 주소 전체로 저장한다(#130, 까닭은 [업로드 API](uploads.md) "키와 주소 가운데 무엇을 저장하나"). 스키마는 그대로다. 바꾸거나 뗀 옛 이미지의 파일은 저장 직후, 지운 프로그램의 파일은 다음 하루 작업이 저장소에서 지운다(다른 곳이 같은 주소를 쓰면 남긴다, [업로드 API](uploads.md) "공개 파일 지우기").
* 고치기는 프로그램 행을 잠그고(select for update) 읽은 뒤 도메인 메서드로 바꿔 저장한다(#35). 업로드 id가 있으면 같은 저장을 먼저 한 번 해 보고 되돌린 뒤 트랜잭션 밖에서 붙이고 다시 저장한다([업로드 API](uploads.md) "붙이기"). 그래서 같은 이름 충돌 같은 실패는 붙이기 전에 409로 끝난다. 붙인 태그를 다시 쓰기 전에 붙일 태그 행을 먼저 잡는다(for key share). 잡지 않으면 계속 붙여 둘 태그를 지우려는 요청과 서로를 기다려 교착이 났다(같은 태그로 고치기와 그 태그 지우기를 동시에 300번씩 보내 500이 13번 나오는 것을 확인했고, 고친 뒤에는 200과 409만 나온다).
* 조회는 프로그램, 조직, 태그를 차례로 읽으므로 한 시점의 DB를 보게 한다(REPEATABLE READ). 읽는 사이에 프로그램을 옮기고 옛 조직을 지워도 응답이 깨지지 않는다. 다른 서비스가 자기 트랜잭션 안에서 프로그램 조회를 부르면 그쪽 트랜잭션의 격리 수준을 따른다.

* V34(#117)은 `programs`의 `organization_id` not null을 풀고 칸을 더한다: `opened_by`(사용자를 가리키는 외래 키, 계정 행을 지우면 null), `visibility`(not null, 기본 `PUBLIC`, check), `hidden_at`, `recommended_for` · `good_to_know` · `takeaways`(글 배열, 기본 빈 배열). 기존 행의 값은 바꾸지 않는다(모두 조직 프로그램 · PUBLIC · 숨김 없음). check `programs_host_check`(조직과 연 사람이 함께 있지 않다), 유일 색인 `programs_opener_name_key`(`(opened_by, lower(name))`, 조직 없는 행만).
    * 연 사람의 이름 · 핸들 · 사진은 프로그램 저장소가 `profiles` · `users`를 읽기만 해서 얻는다(program은 profile 도메인을 모른다). 사진 주소는 업로드의 공개 주소 규칙으로 키에서 만든다.
    * 배포 메모(V34): 이전 서버(V33까지 아는 서버)를 다시 띄워도 뜬다. 다만 이전 서버는 `organization_id`를 필수로 읽으므로 사용자가 연 프로그램이 생긴 뒤에는 그 행이 든 조회가 500이 된다(되돌리려면 사용자 프로그램을 먼저 숨기는 것으로는 부족하고 지워야 한다). 숨김 · 공개 범위도 모른다.
    * 병합 순서: 앱이 `organization`을 옵셔널로 읽는 판(iOS #74 · Android #76)이 먼저 나가야 한다. 그 전에 사용자 프로그램이 PUBLIC으로 생기면 옛 앱 판은 목록 전체를 읽지 못한다.

## 결정과 근거

시안이 근거인 것:

* 프로그램 단위: 발견·대기열의 한 줄, 한 장이 프로그램이다(⑬ 설명 "발견은 프로그램 단위", ㉒ 설명 "카드 하나가 프로그램").
* 종류 두 목록과 그 값: ⑭(부트캠프·동아리·공모전·해커톤·스터디·기타), ⑭-b(컨퍼런스·밋업·강연·워크숍), "해커톤은 프로그램".
* 설명: ⑬ 설명 "프로그램명 아래 설명 … 두 줄, 넘치면 말줄임, 없으면 줄 없음"(2026-11-03 밤). ⑤ 설명 글의 "소개 글(프로그램에 설명 필드가 없음)"은 그보다 앞선 문장이라 ⑬을 따랐다.
* 커버의 크기 메타: ㉒ 설명 "커버가 없거나 저해상도(짧은 변 600px 미만)이면 조직 로고 76 + 브랜드 색 바탕(로고 대표색, 없으면 청록 #007F80)".
* 태그 사전과 분야: ⑭ 설명 "분야(태그 사전의 분야 태그)", 어드민 필터 구성 "분야 섹션에 보일 태그(태그 사전에서 고름)".
* 썸네일 대체 글자가 조직의 첫 글자인 것: ⑬·⑬-b 행.

정한 것(시안에 없거나 모호해 추천안으로 정함, 되돌릴 수 있다):

* 종류는 활동이 아니라 프로그램에 둔다. 시안의 이벤트 탭 설명은 "종류 컨퍼런스·밋업·강연·워크숍의 활동을 가진 프로그램"이라 적어 종류가 활동에 있는 듯 읽히지만, ⑤의 종류 줄과 ⑬ 행의 종류 라벨, 필터의 "프로그램 n개"는 프로그램 단위다. 한 프로그램이 다른 종류의 활동을 열어야 하면 활동에 덮어쓰는 칸을 더하면 된다.
* `mode`라는 이름: 시안이 "프로그램 모드·이벤트 모드"라 부른다.
* 응답은 저장한 값 그대로이고 대신 그리기는 화면이 한다(위 "썸네일과 커버"). 조직 API는 서버가 보여 줄 로고를 채우지만(#29) 프로그램은 화면마다 규칙이 다르고 이미지 크기가 따라가야 해서 나눴다.
* ㉒의 "조직 로고 76"은 프로그램 로고가 있을 때 어느 쪽인지 시안이 말하지 않는다. 프로그램 로고를 먼저 쓰는 것으로 적었다.
* ㉒의 바탕은 시안 글자로 "브랜드 색 바탕(로고 대표색, 없으면 청록)"이다. 서버는 로고에서 색을 뽑지 않고 관리자가 넣은 `brandColor`를 그 색으로 본다.
* 로고에도 크기를 받는다: 이슈 범위가 "커버·로고와 크기 메타"다. 시안에서 크기를 쓰는 곳은 커버뿐이다.
* 한 조직 안에서 같은 이름을 막는다: 다시 보낸 만들기가 겹친 프로그램을 만들지 않게 하려는 것이다. 유일 색인은 언제든 뺄 수 있지만 나중에 넣으려면 겹친 행을 먼저 정리해야 한다.
* 길이와 개수: 이름 100자(조직과 같다), 설명 200자, 태그 이름 30자, 프로그램마다 태그 10개, 이미지 주소 500자(조직 로고와 같다), 이미지 크기 1~20000.
* 태그는 이름이 아니라 id로 붙인다: 이름으로 찾거나 만들면 오타가 사전에 쌓이고, 팔로우와 필터 구성이 id로 가리킨다.
* 프로그램과 태그는 바로 지운다: 관리자가 만드는 자료라 조직과 같게 했다(soft delete는 사용자 리소스, README "규칙").
* 조직별 목록은 바로 딸린 프로그램만: 하위 조직 목록(`/children`)과 같은 규칙이다.

정할 것:

* 한 조직 안 같은 이름 막기를 유지할지.

## 뒤 이슈가 알아야 할 것

* 활동(#95, 만들었다): `activities.program_id`가 `programs.id`를 가리키고 활동이 있는 프로그램 지우기는 409 `HAS_ACTIVITIES`다. 종류와 태그는 프로그램의 것을 쓴다. 프로그램별 활동 목록은 `GET /v1/programs/{id}/activities`다([활동 API](activity.md)).
* 공개 조회(#97, 했다): 위 "활동 개수"와 `organization.ancestors`. 조직별 목록은 최근 활동 순이다.
* 하위 조직 행의 모집 중 배지: ⑦ 설명 글은 하위 조직 행에도 "모집 중이 있으면 오른쪽에 개수 배지"라고 적었지만, 조직 단위 개수(하위 조직의 프로그램까지 셀지)가 정해지지 않았고 조직 도메인은 프로그램·활동을 모르므로 #97은 넣지 않았다. 하위 조직 행은 지금 조직 요약(`GET /v1/organizations/{id}/children`)이다.
* 지역 · 분야(#106, 했다): 프로그램 저장소의 목록 · 개수 · 활동 개수가 범위 `ProgramScope`(모두 · 조직 · 지역 · 분야)를 받는다. 지역은 활동 장소의 시 · 도 코드(`activities` · `activity_tracks`의 `place_region_code`)를 읽기만 해서 센다([지역 · 분야 API](region-field.md)).
* 발견: `GET /v1/programs`는 이름 순 관리 목록이다. 발견의 순서·검색·필터는 이 주소의 뜻을 바꾸지 말고 따로 둔다. 필터 구성이 태그 id를 담으면 지워진 태그를 어떻게 다룰지 정한다(지금은 프로그램에 붙은 태그만 지우기를 막는다).
* 팔로우·대기열: 대상은 프로그램 id와 태그 id다. 외래 키 없이 id만 담는 행은 프로그램·태그를 지울 때의 정리를 정해야 한다. 태그를 가리키는 외래 키를 더하면 태그 지우기는 그대로 409 `TAG_IN_USE`가 된다.
* 파일 저장(#130, 했다): `cover`·`logo`가 `uploadId`를 받는다(용도 `PROGRAM_COVER`·`PROGRAM_LOGO`). 서버가 이미지 크기를 재지 않으므로 크기는 올리는 쪽이 계속 보낸다.
* 직접 개설(#117, 했다): 위 "사용자가 여는 프로그램" · "공개 범위와 숨김". 발견의 검색 · 필터를 만들 때도 `ProgramListing.listed`를 쓴다.
