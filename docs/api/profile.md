# 프로필 API

2026-11-09 결정: 프로필은 user와 따로 둔 도메인이다(profile이 user를 참조하고 user는 profile을 모른다). 처음에는 프로필이 없고, 사용자가 핸들과 이름을 넣어 직접 만든다. 가입할 때 만들지 않고 핸들도 자동으로 정하지 않는다.

- 공통 규칙(경로 `/v1`, JSON camelCase, 시각 ISO 8601, 오류 본문 ProblemDetail과 `code`, Bearer 인증과 핸들러 인가 애너테이션)은 [로그인 API](auth.md) "공통"과 같다.
- 항목과 규칙은 메인 시안 ㉗ 내 프로필을 따른다: ㉗-a 내 프로필 탭, ㉗-b 프로필 수정(연락처 묶음 포함), ㉗-c 계정, ㉗-c2 핸들 바꾸기, ㉗-i 다른 사람 프로필, ㉗-j·㉗-j3 명함 고치기(연락처·링크).
- 사진은 [업로드 API](uploads.md)로 올려 업로드 id로 넣는다(fixabley/dearby-server#130, 아래 "사진"). 버전 기록은 아직 없다.
- 이름은 둘이다(2026-11-16 사용자 결정, 아래 "닉네임과 실명"). `name`은 닉네임이고 누구에게나 보인다. `realName`은 실명이고 본인만 본다. 이 문서에서 "이름"이라고만 쓴 곳은 닉네임(`name`)이다.
- 프로필 항목을 골라 묶어 건네는 명함은 [명함 API](card.md)에 있다.

## 주소

프로필 API 주소는 `/v1/profiles` 아래다(2026-11-09 사용자 결정). 연결해서 넣는 소셜 링크(GitHub)만 `/v1/social-links/{종류}`, 연결해서 들어오는 연락처(디스코드)의 공개 여부만 `/v1/contacts/{종류}`다. 웹 페이지 주소는 `/users/{핸들}`이라 API 주소와 다르다: 웹 `/users/doyun` 페이지가 API `GET /v1/profiles/doyun`을 부른다.

- 내 프로필은 `/v1/profiles/me`로 가리키고 서버가 토큰의 사용자로 찾는다.
- 문자 그대로의 경로(`/me`, `/handle/{handle}`)가 `/{handle}`보다 먼저 맞는다. 그래도 헷갈리지 않게 `me`·`handle`은 핸들 예약어다(아래 "예약어").

## 엔드포인트

| 메서드·경로 | 인가 | 요청 | 성공 응답 |
| --- | --- | --- | --- |
| GET /v1/profiles/me | USER | 없음 | 200 MyProfile |
| POST /v1/profiles | USER | `{handle, name, realName?, employmentStatus?, currentJobs?, desiredJobIds?, jobSeeking?, jobPublic?, bio?, bioPublic?, socialLinks?, links?, contacts?, imageUploadId?}` | 201 MyProfile |
| PATCH /v1/profiles/me | USER | 바꿀 칸만 `{handle?, name?, realName?, employmentStatus?, currentJobs?, desiredJobIds?, jobSeeking?, jobPublic?, bio?, bioPublic?, socialLinks?, links?, contacts?, imageUploadId?}` | 200 MyProfile |
| GET /v1/profiles/handle/{handle} | USER | 없음 | 200 `{available, reason}` |
| GET /v1/profiles/{handle} | 없음 | 없음 | 200 공개용 프로필 `{handle, name, job, bio, socialLinks, links, contacts, imageUrl, employmentStatus, currentJobs, desiredJobs, jobSeeking}`(이 주인의 명함을 받은 사람에게는 칸이 더 온다, 아래 "다른 사람 프로필") |
| POST /v1/social-links/github | USER | `{code, codeVerifier, redirectUri}` | 200 `{type, username, public}` |
| PATCH /v1/social-links/github | USER | `{public}` | 200 `{type, username, public}` |
| DELETE /v1/social-links/github | USER | 없음 | 204 |
| GET /v1/social-links/github/repositories?page= | USER | 없음 | 200 `{items: [{fullName, private, owned, fork, createdAt, pushedAt}], nextPage}`(공개 저장소) |
| POST /v1/social-links/github/repositories | USER | `{code, codeVerifier?, redirectUri}` | 200 같은 모양(GitHub App에 내어 준 저장소, 비공개·조직 포함) |
| POST /v1/social-links/github/contributions | USER | `{fullNames}` | 200 `{items: [{fullName, commitCount, issueCount, pullRequestCount, importRequired}]}`(저장소마다 내 기여 수) |
| PATCH /v1/contacts/discord | USER | `{public}` | 200 `{type, value, externalId, public, verified}` |

이메일 연락처를 새 주소로 바꾸는 것은 [이메일 인증 API](email-verification.md)로 한다(#163): `POST /v1/profiles/me/email-verifications`. 전화 연락처를 새 번호로 바꾸는 것은 [휴대폰 인증 API](phone-verification.md)로 한다(#164): `POST /v1/profiles/me/phone-verifications`.

고치기는 PATCH 하나다. PUT은 없다(`PUT /v1/profiles/me`는 405). GitHub는 사용자 이름을 입력받지 않고 연결해서 넣는다(아래 "GitHub 연결"). 주소의 종류 이름(`github`)이 토큰 사용자의 그 소셜 링크를 가리킨다(`/v1/identities/{provider}`와 같은 방식). 디스코드 연락처도 입력받지 않고 연결한 디스코드 계정에서 가져오며 `/v1/contacts/discord`는 공개 여부만 바꾼다(아래 "연락처").

MyProfile:

```json
{"handle": "doyun", "name": "김도윤", "job": null, "jobPublic": true, "bio": "iOS와 온디바이스 AI를 만들어요.", "bioPublic": false, "socialLinks": [{"type": "github", "username": "doyun", "url": null, "public": true}, {"type": "linkedin", "username": "doyun-kim", "url": null, "public": false}, {"type": "notion", "username": null, "url": "https://doyun.notion.site/Portfolio-0123456789abcdef0123456789abcdef", "public": true}], "links": [{"url": "https://doyun.dev", "title": "블로그", "public": true}, {"url": "https://notion.so/doyun", "title": null, "public": false}], "contacts": [{"type": "email", "value": "doyun@example.com", "externalId": null, "public": false, "verified": true}, {"type": "phone", "value": "010-1234-5678", "externalId": null, "public": false, "verified": null}, {"type": "instagram", "value": "doyun.dev", "externalId": null, "public": true, "verified": null}, {"type": "discord", "value": "doyun", "externalId": "175928847299117063", "public": false, "verified": null}], "joinedAt": "2026-10-20T01:47:09.112816+09:00", "imageUrl": "https://dearby-uploads-prod.s3.ap-northeast-2.amazonaws.com/public/profile-images/22e233da-3c61-487e-93d6-ae7a85d61f62.jpg", "employmentStatus": "EMPLOYED", "currentJobs": [{"organization": {"id": "0858…", "name": "삼성전자", "logoUrl": "https://example.com/samsung.png", "brandColor": null, "initial": "삼", "ancestors": [{"id": "6685…", "name": "삼성", "logoUrl": "https://example.com/samsung.png", "brandColor": null, "initial": "삼"}], "verified": true}, "job": {"id": "c241…", "name": "iOS", "ancestors": [{"id": "115f…", "name": "개발"}]}, "rank": {"id": "e4a2…", "name": "선임", "ancestors": [{"id": "7d10…", "name": "회사"}]}}], "desiredJobs": [{"id": "fb6b…", "name": "PM", "ancestors": [{"id": "5098…", "name": "기획 · PM"}]}], "jobSeeking": true, "realName": "김도윤"}
```

- 비운 선택 항목은 null이다. `socialLinks`는 늘 배열이고 연결한 것(github)과 입력한 것을 합쳐 종류 순서(github, linkedin, behance, pinterest, threads, tiktok, facebook, x, notion)로 온다. 항목에는 사용자 이름(`username`)만 오고 주소는 앱이 붙인다. Notion만 `username` 대신 페이지 주소(`url`)가 오고, 쓰지 않는 쪽 칸은 null이다(아래 "소셜 링크"). `links`도 늘 배열이고 넣은 순서로 온다. `contacts`도 늘 배열이고 입력한 것과 연결한 디스코드를 합쳐 종류 순서(email, phone, instagram, discord, line, whatsapp)로 온다. 디스코드만 `externalId`(디스코드 사용자 id)가 오고 다른 종류는 null이다(아래 "연락처"). 이메일·전화만 `verified`(인증한 값인지, 이메일 #163·전화 #164)가 true·false이고 다른 종류는 null이다.
- `joinedAt`은 프로필을 만든 시각이다(`profiles.created_at`, 2026-11-09 사용자 결정 fixabley/dearby-server#25). 계정 가입 시각은 쓰지 않는다. 화면에는 "2026년 10월에 가입"처럼 보인다.
- `jobPublic`·`bioPublic`과 항목마다의 `public`은 교환 전 프로필에 보일지다(아래 "공개용 프로필").
- 직업은 `employmentStatus`(지금 상태) · `currentJobs`(현직업) · `desiredJobs`(희망 직무)와 `jobSeeking`(구직 중, 지금 상태와 따로 켜는 불리언, #233)이다(#139, 아래 "직업"). 두 목록은 늘 배열이고 고른 순서로 온다. `jobSeeking`은 늘 불리언이고 `desiredJobs` 뒤에 더했다. 자유 글 `job`은 늘 null이다(곧 없앤다, 아래 "자유 글 직업").
- `imageUrl`은 프로필 사진의 공개 주소이고 없으면 null이다(아래 "사진"). 로그인 제공자의 사진(연결된 로그인의 `avatarUrl`)과는 따로다.
- `realName`은 실명이고 없으면 null이다(아래 "닉네임과 실명"). `jobSeeking` 뒤에 더했다. MyProfile에만 있다.

## 내 프로필

### 아직 없을 때

가입만 하고 프로필을 만들지 않은 사용자는 `GET /v1/profiles/me`가 404 `PROFILE_NOT_FOUND`다. 앱은 이 응답을 받으면 만들기 화면을 띄운다. 로그인 응답은 새 계정이어도 200이므로 처음 가입인지도 이것으로 판단한다.

```json
{"title": "Not Found", "status": 404, "detail": "프로필을 찾을 수 없습니다", "instance": "/v1/profiles/me", "code": "PROFILE_NOT_FOUND"}
```

`PATCH /v1/profiles/me`도 프로필이 없으면 같은 404다. 핸들 사용 가능 확인은 프로필이 없어도 부를 수 있다.

토큰은 맞지만 계정이 지워졌으면(access token은 1분 동안 남는다) 만들기는 401이다. 보기·고치기는 계정과 함께 프로필도 지워져 위와 같은 404 `PROFILE_NOT_FOUND`다. 서버는 프로필 경로에서 계정을 따로 찾지 않는다(#25): 만들기는 저장할 때의 사용자 FK 위반으로 지워진 계정을 안다.

### 만들기: POST /v1/profiles

- 핸들과 이름은 꼭 넣고 나머지는 빼도 된다. 201과 MyProfile을 준다.
- 이미 프로필이 있으면 409 `PROFILE_ALREADY_EXISTS`다.
- 핸들에는 아래 "핸들" 규칙을 바꾸기와 똑같이 적용한다.
- 이름 미리 채우기는 서버가 하지 않는다. 앱은 연결된 로그인 목록(`GET /v1/identities/me`)의 `displayName`으로 이름 칸을 채워 둘 수 있다. 30자를 넘으면 잘라 채운다. `displayName`은 null일 수 있다(애플은 첫 인가 때만 이름을 준다).

### 고치기: PATCH /v1/profiles/me

프로필 수정 화면의 완료(㉗-b)와 핸들 바꾸기 시트(㉗-c2)가 함께 쓴다(2026-11-09 사용자 결정). 보낸 칸만 바꾸고 200과 MyProfile을 준다.

| 보낸 값 | `handle`·`name` | `bio`·`realName`·`employmentStatus` | `socialLinks`·`links`·`contacts`·`currentJobs`·`desiredJobIds` | `imageUploadId` |
| --- | --- | --- | --- | --- |
| 칸을 빼면 | 그대로 | 그대로 | 그대로 | 그대로 |
| `null` | 400(`handle`은 `HANDLE_INVALID`) | 비운다 | 모두 지운다 | 사진을 지운다 |
| 값 | 바꾼다 | 바꾼다(`bio`·`realName`은 빈 문자열도 비운다) | 통째로 바꾼다(배열 순서대로, 빈 배열이면 모두 지운다) | 그 업로드의 사진으로 바꾼다 |

`job`은 보내도 읽지 않는다(모르는 칸이라 무시하고 200, 아래 "자유 글 직업").

`jobPublic`·`bioPublic`·`jobSeeking`은 빼거나 null이면 그대로, `true`·`false`면 바꾼다. 소셜 링크·링크·연락처의 공개 여부는 목록과 함께 통째로 바뀐다(아래 "공개용 프로필").

`socialLinks`로 바꾸고 지우는 것은 사용자 이름·페이지 주소를 입력하는 종류(linkedin·behance·pinterest·threads·tiktok·facebook·x·notion)뿐이다. 연결한 GitHub는 `socialLinks`를 보내도 그대로 있고, `socialLinks`에 github를 넣으면 400이다. `contacts`도 같다: 입력하는 종류(email·phone·instagram·line·whatsapp)만 바꾸고, 디스코드는 그대로 있으며 `contacts`에 discord를 넣으면 400이다.

이메일은 고치기로 새 주소가 되지 않는다(#163, 아래 "이메일 바꾸기"): `contacts`의 이메일이 지금 값과 글자 그대로 다르거나 없던 이메일을 넣으면 400 `EMAIL_CHANGE_REQUIRES_VERIFICATION`이다. 같은 값이면 인증 여부가 그대로 남고, 공개 여부 바꾸기와 이메일 지우기(빼고 보내기)는 된다.

- 빈 본문(`{}` 또는 본문 없음)은 아무것도 바꾸지 않고 200이다.
- 항목 규칙(아래 "항목")은 지금 값에 보낸 칸을 합친 결과에 적용한다.
- `handle`을 보내면 아래 "핸들" 규칙(형식·예약어·사용 중)을 적용한다. 지금 핸들과 같으면(대소문자만 다른 경우 포함) 핸들은 그대로다. 바꾸면 옛 핸들은 바로 풀린다(아래 "핸들 바꾸기").
- 핸들과 다른 칸을 같이 보내면 한 트랜잭션에서 바꾼다. 하나라도 틀리면(예: 새 핸들과 빈 이름) 아무것도 바뀌지 않는다.
- 형식 오류(400)를 모두 본 뒤 핸들 사용 중(409)을 본다. 사용 중인 핸들과 규칙에 맞지 않는 칸을 함께 보내면 400이다.
- 같은 프로필의 고치기·GitHub 연결·공개 여부(GitHub·디스코드)·끊기가 겹치면 프로필 행을 잠그고 불러와 차례로 처리한다(fixabley/dearby-server#35).

### 닉네임과 실명

2026-11-16 사용자 결정(dearby-contracts `product/05-profile.md` "프로필 항목"): 평소에 보이는 이름(닉네임)과 본명(실명)을 나눈다.

- `name`은 닉네임이다. 칸 이름은 바꾸지 않았다: 네 클라이언트가 이미 `name`으로 읽고 쓰고, 지금까지의 뜻(핸들 옆에 늘 보이는 이름)이 닉네임과 같다. 필수이고 누구에게나 보인다(공개용 프로필, 신청자 · 참가자 목록, 사용자가 연 프로그램의 연 사람).
- `realName`은 실명이다. 선택이고 1~30자, 한 줄이다. 앞뒤 공백을 지우고 비면 null이다. 줄바꿈과 제어 문자는 400이다(닉네임과 같은 규칙).
- 만들기(`POST /v1/profiles`)에서 빼거나 null이면 실명 없이 만든다. 고치기(`PATCH /v1/profiles/me`)는 `bio`와 같다: 빼면 그대로, null이나 빈 문자열이면 비우고, 값이면 바꾼다.
- 실명은 본인만 본다. MyProfile(`GET /v1/profiles/me`, 만들기 · 고치기 응답, 연락처 인증 응답)에만 싣는다. 공개용 프로필(`GET /v1/profiles/{handle}`)과 신청자 · 참가자 응답에는 싣지 않고, 공개 여부 칸(`realNamePublic` 같은 것)도 없다. 다른 사람에게는 명함에 담아 건넸을 때만 그 명함을 받은 사람에게 보인다([명함 API](card.md), [명함 건네기 API](card-exchange.md)).
- 서버는 실명이 진짜인지 확인하지 않는다. 받은 글자를 그대로 둔다.
- 기존 프로필의 실명은 모두 null이다. 지금 이름이 실명인지 서버가 알 수 없어 옮겨 채우지 않았다.
- 비운 실명을 담고 있던 명함에서는 그 항목이 빠진다([명함 API](card.md) "프로필에서 없어진 항목").
- 배포 메모(V50): `profiles.real_name` 칸 하나만 더한다. 이전 서버(V49까지 아는 서버)를 다시 띄워도 뜨고 기존 응답은 그대로다(새 칸을 모른다). 이전 서버로 프로필을 고쳐도 실명은 남는다(그 칸을 쓰지 않는다). 다만 이전 서버의 파기 작업은 탈퇴한 계정의 실명을 비우지 않는다. 되돌리기는 스키마를 두고 이전 서버로 되돌린다.

### 사진

2026-11-10(#130): 프로필 수정 ㉗-b의 사진 바꾸기. 파일은 [업로드 API](uploads.md)로 올리고 업로드 id를 `imageUploadId`로 보낸다.

- 만들기(`POST /v1/profiles`)와 고치기(`PATCH /v1/profiles/me`)가 받는다. 만들기에서 빼거나 null이면 사진 없이 만든다. 고치기는 위 표대로 빼면 그대로, `null`이면 지우고, 업로드 id면 바꾼다.
- 업로드는 그 토큰의 사용자가 `purpose` `PROFILE_IMAGE`로 받은 것이어야 한다(png·jpeg·webp, 5MB까지). 한 업로드 id는 한 번만 붙는다.
- 응답의 `imageUrl`은 공개 주소다. 서버는 공개 키(`public/profile-images/{업로드 id}.{확장자}`)를 저장하고 응답할 때 공개 주소 설정(`STORAGE_PUBLIC_BASE_URL`)과 합친다. 이 서버에 그 설정이 없으면 사진이 있어도 null이다.
- 서버는 이미지를 줄이거나 자르지 않는다. 화면은 원 80(㉗-a) 등으로 잘라 그리므로 클라이언트가 정사각형에 가깝게 줄여 올린다(예: 짧은 변 512px, JPEG).
- 사진은 이름처럼 늘 공개다(아래 "공개용 프로필"). 공개 여부 칸은 없다.
- 다른 칸과 함께 보내면 한 번에 바뀐다. 다른 칸이 틀리면(400·409) 사진을 붙이기 전에 거절되어 그 업로드 id를 다시 쓸 수 있다. 사진을 붙인 뒤 저장이 실패하는 드문 경우(그 사이 다른 사람이 같은 핸들을 가져감)에는 그 업로드 id를 다시 쓸 수 없고 새로 올린다.
- 바꾸거나 지운 옛 사진의 파일은 저장이 끝난 직후 저장소에서 지운다([업로드 API](uploads.md) "공개 파일 지우기"). 지우기가 실패하면 하루 한 번 다시 지우고 그동안은 옛 주소를 아는 사람이 볼 수 있다.

#### 웹이 구현할 순서

1. 파일을 고르면 정사각형에 가깝게 잘라 줄이고 JPEG(또는 png·webp)로 만든다. 5MB를 넘지 않게 한다. HEIC·빈 `file.type`은 변환한다.
2. 웹 서버(BFF)가 토큰으로 `POST /v1/uploads` `{"purpose": "PROFILE_IMAGE", "contentType": "image/jpeg", "size": 바이트 수}`를 부른다. 201의 `id`·`url`·`headers`·`expiresAt`만 브라우저에 넘긴다. 400 `UPLOAD_TYPE_NOT_ALLOWED`·`UPLOAD_TOO_LARGE`는 1번을 고치고, 429 `UPLOAD_RATE_LIMITED`는 잠시 뒤, 503 `STORAGE_DISABLED`는 사진 바꾸기를 숨긴다.
3. 브라우저가 `fetch(url, {method: "PUT", headers, body: file, credentials: "omit"})`로 저장소에 바로 올린다(Authorization 헤더 없이). 실패 표는 [업로드 API](uploads.md) "올리기 실패".
4. 200이면 웹 서버가 `PATCH /v1/profiles/me` `{"imageUploadId": "<id>"}`를 부른다(완료 버튼에서 다른 칸과 함께 보내도 된다). 200 응답의 `imageUrl`을 그린다. 프로필이 아직 없으면 `POST /v1/profiles`에 `imageUploadId`를 함께 보낸다.
5. 실패하면: 400 `UPLOAD_NOT_FOUND`·`UPLOAD_MISMATCH`는 1번부터 다시(새 업로드), 502는 같은 `imageUploadId`로 다시, 400·409의 다른 칸 오류는 그 칸을 고쳐 같은 `imageUploadId`로 다시 보낸다.
6. 사진 지우기는 `PATCH /v1/profiles/me` `{"imageUploadId": null}`이다.

### 항목

| 칸 | 필수 | 규칙 | 시안 |
| --- | --- | --- | --- |
| `name` | 예 | 닉네임. 1~30자, 한 줄 | ㉗-b `이름 *`, ㉗-a 사진 옆 큰 이름 한 줄 |
| `realName` | | 실명. 1~30자, 한 줄. 본인만 본다(위 "닉네임과 실명") | 시안 없음(2026-11-16 결정) |
| `employmentStatus`·`currentJobs`·`desiredJobIds`·`jobSeeking` | | 아래 "직업". `jobSeeking`은 불리언이고 만들기에서 빼거나 null이면 `false` | ㉗-a 직업 한 줄 |
| `bio` | | 150자까지, 3줄까지(줄바꿈 두 번) | ㉗-a 소개(최대 3줄) |
| `jobPublic`·`bioPublic` | | 불리언. 만들기에서 빼거나 null이면 `false`. 값이 없는 직업(지금 상태 · 현직업 · 희망 직무가 모두 비고 `jobSeeking`도 `false`)·소개는 늘 `false` | |
| `socialLinks` | | `[{type, username?, url?, public?}]`, 입력 종류(linkedin·behance·pinterest·threads·tiktok·facebook·x·notion)만, 종류마다 하나. `username`은 그 서비스의 사용자 이름, Notion은 `username` 대신 `url`(페이지 주소)을 쓰고 종류에 맞지 않는 쪽 칸은 보지 않는다(아래 "소셜 링크"). `public`은 빼거나 null이면 `false` | ㉗-j3 SNS |
| `links` | | `[{url, title?, public?}]`, 5개까지, `url`은 http·https 주소 500자까지, `title`은 한 줄 30자까지, 같은 `url`은 한 번만 | 개인 사이트·블로그처럼 소셜 링크 종류에 없는 주소 |
| `contacts` | | `[{type, value, public?}]`, 입력 종류(email·phone·instagram·line·whatsapp)만, 종류마다 하나. `value`의 형식은 아래 "연락처". `public`은 빼거나 null이면 `false`. `verified`·`externalId`는 보내도 보지 않는다. 고치기에서 이메일·전화는 지금 값만(아래 "이메일 바꾸기"·"전화 바꾸기") | ㉗-b 연락처, ㉗-j 연락처·링크 |

- 문자열은 앞뒤 공백을 지워 저장하고, 비운 선택 항목은 null이 된다. 이름을 비우면 400이다(실명은 비울 수 있다).
- 글자 수는 유니코드 문자(code point) 단위다. 이모지 하나는 1자지만 여러 문자를 합친 이모지(가족·피부색)는 여러 자로 센다.
- 줄바꿈(`\n`)은 소개만 받는다. `\r\n`은 `\n`으로 바꾼다. 이름 · 실명의 줄바꿈과 그 밖의 제어 문자(탭 등)는 400이다.
- `links`의 주소는 스킴(`http`·`https`)과 호스트가 있는 전체 주소로 보낸다. 시안은 `notion.so/…`처럼 스킴 없이 보여 주지만 서버는 스킴을 붙여 주지 않으므로 앱이 붙여 보낸다.
- 시안에 길이 숫자가 없어 화면 배치로 정했다. 이름은 사진 옆 큰 글씨 한 줄이라 짧게 두었다. 소개는 화면에 3줄까지 보이는 것을 기준으로 영문 3줄쯤인 150자로 두었다(한글로 3줄을 넘으면 화면에서 줄임표로 자른다).
- `links`의 개수·길이도 시안에 숫자가 없어 정한 기본값이다(2026-11-09). `links`는 소개 링크 하나(`bioLink`)를 대신한다: 2026-11-09 사용자 결정으로 `bioLink`를 없애고 링크 여러 개를 둔다. 요청에 `bioLink`를 보내면 모르는 칸이라 무시한다.
- 같은 길이가 DB 컬럼에도 있다(`V4__profile.sql`, `V7__profile_cleanup.sql`, `V9__profile_social_link_username.sql`). 바꿀 때는 `Profile`·`ProfileLink`·`SocialLinkType`과 마이그레이션을 함께 바꾼다.

### 직업

2026-11-11 사용자 결정(fixabley/dearby-server#139): 자유 글 직업(`job`)을 지금 상태 · 현직업 · 희망 직무로 정규화한다. 2026-11-13 사용자 결정(#233)으로 구직 중(`jobSeeking`)을 더했다. 넷은 `jobPublic` 하나로 함께 공개한다. 이력(careerEntry)은 나중에 넣는다(지금 프로필의 이력 자리는 [참가 기록 API](participation.md)의 활동 단위 기록이다).

| 칸 | 요청 | 응답 | 규칙 |
| --- | --- | --- | --- |
| 지금 상태 | `employmentStatus` | 같은 칸 | `EMPLOYED`(재직) · `STUDENT`(학생) · `UNEMPLOYED`(무직) · `FREELANCE`(프리랜서) 가운데 하나, 비울 수 있다. 모르는 값은 읽을 수 없는 본문(400) |
| 현직업 | `currentJobs: [{organizationId?, organizationName?, jobId?, rankId?}]` | `currentJobs: [{organization, job, rank}]` | 5개까지, 고른 순서. 조직은 `organizationId`(목록에서 고름)와 `organizationName`(목록에 없어 새로 넣음) 가운데 하나만. `jobId`는 [직무 분류](job-category.md) id(어느 깊이든)이고 학생처럼 직무가 없으면 뺀다. `rankId`는 [직급 분류](rank-category.md) id(어느 깊이든, #227)이고 없으면 뺀다. 없는 분류면 400. 같은 조직 · 직무를 두 번 넣으면 직급이 달라도 400. 지금 상태가 무직이면 현직업이 없어야 한다(400) |
| 희망 직무 | `desiredJobIds: [id]` | `desiredJobs: [{id, name, ancestors}]` | 직무 분류 id(어느 깊이든), 고른 순서. 정리한 뒤 5개까지(넘으면 400) |
| 구직 중 | `jobSeeking` | 같은 칸(늘 불리언) | `true`·`false`. 지금 상태와 따로 켠다(아래 "구직 중"). 만들기에서 빼거나 null이면 `false`, 고치기에서 빼거나 null이면 그대로 |

- 응답의 `currentJobs[].organization`은 [프로그램 API](program.md)의 `organization`과 같은 모양(요약 다섯 칸과 상위 조직 사슬 `ancestors`)에 `verified`(확인 여부)를 더하고, 그 뒤에 썸네일 칸 `kind`·`homepageDomain`(#176, [조직 API](organization.md) "썸네일")과 `autoIconUrl`, 지역 `region`(#212, 조직 API "지역")을 더한 것이다. `job`은 고른 분류의 `{id, name, ancestors}`이고 직무가 없으면 null이다. `rank`(#227, `job` 뒤에 더했다)는 고른 직급 분류의 같은 모양 `{id, name, ancestors}`이고 직급이 없으면 null이다.
- 응답의 `desiredJobs[]`와 `currentJobs[].job` · `currentJobs[].rank`의 `ancestors`는 맨 위부터 바로 위 부모까지의 분류 사슬(`{id, name}`)이다. 화면은 이름만 보이고 필요하면 사슬로 묶어 보인다.
- 분류 이름(`currentJobs[].job.name`, `currentJobs[].rank.name`, `desiredJobs[].name`, 세 곳의 `ancestors[].name`)은 요청의 `Accept-Language`로 고른 글 하나다. 내 프로필 조회 · 만들기 · 고치기와 공개용 프로필 모두 같다. 고르는 규칙(헤더 없음 · 지원하지 않는 언어면 영어, 영어가 없으면 한국어)은 [직무 분류 API](job-category.md) "이름의 언어"와 같다. 프로필 응답에는 모든 언어의 글(`names`)을 싣지 않는다. 조직 이름은 언어를 나누지 않는다. 이 문서의 응답 예는 `Accept-Language: ko`일 때다.
- 무직 규칙은 합친 결과에 적용한다: 현직업이 남아 있는데 지금 상태만 `UNEMPLOYED`로 보내면 400이다(현직업을 저절로 지우지 않는다). `currentJobs: null`을 함께 보낸다.
- 직업 줄의 글자(화면, #233): 재직(`EMPLOYED`) + 구직 중이면 "이직 중", 그 밖에 구직 중이면(학생 · 무직 · 프리랜서 · 지금 상태 없음) "구직 중"이다. 구직 중이 아니면 지금 상태의 글자(재직 · 학생 · 무직 · 프리랜서)만 보인다. 서버는 글자를 내려주지 않고 `employmentStatus`와 `jobSeeking` 두 칸만 준다.
- 표시 규칙(화면, #139 댓글): 현직업은 조직 화면(⑦)의 경로 줄과 같은 꼴로 `조직 사슬 › 조직 · 고른 분류 이름`이다(예: `삼성 › 삼성전자 · 백엔드`, 직무가 없으면 `OO대학교 · 학생`처럼 지금 상태). 좁아서 넘치면 가운데 상위 조직을 `…`로 줄이고 맨 위 조직과 바로 위 조직은 남기는 것이 추천안이다. 희망 직무는 고른 것 하나가 가는 테두리 배지 하나다(회색 채움 배지는 쓰지 않는다).
- 미확인 조직(`verified: false`)은 조직 화면이 없어(`GET /v1/organizations/{id}`가 404) 경로 줄에서 누를 수 없게 그린다.

#### 구직 중

- 2026-11-13 사용자 결정(#233): "이직 중일 수도 있다". 구직 중을 지금 상태(`employmentStatus`)의 값으로 두지 않고 따로 켜는 칸 `jobSeeking`으로 둔다. 재직 + 구직 중이 이직 중이고 현직업은 그대로 남는다. 지금 상태가 비어 있어도 켤 수 있다.
- 무직 규칙은 그대로다: 지금 상태가 `UNEMPLOYED`면 현직업이 없어야 한다(400). `jobSeeking`은 이 규칙에 걸리지 않는다(무직 + 구직 중 · 재직 + 구직 중 모두 저장된다).
- 미결이던 "무직의 화면 글자"는 이렇게 정했다: `UNEMPLOYED`의 글자는 "무직"이고, 구직 중 · 쉬는 중 같은 구분은 `employmentStatus`에 값을 더하지 않고 `jobSeeking`이 말한다. 쉬는 중은 따로 두지 않는다(`jobSeeking`이 `false`인 무직).
- `jobSeeking: true`도 직업의 한 칸이다: 지금 상태 · 현직업 · 희망 직무가 모두 비어도 `jobSeeking`이 `true`면 값이 있는 직업이라 `jobPublic`을 켤 수 있다. 반대로 `jobSeeking`을 `false`로 꺼서 넷이 모두 비면 `jobPublic`도 `false`가 된다.
- 기존 프로필은 모두 `false`다(V46).

#### 현직업의 조직

- `organizationId`는 확인된 조직이든 미확인 조직이든 받는다(다른 사람이 더한 미확인 조직도 공개 프로필에서 본 id로 고를 수 있다). 없는 조직이면 400.
- `organizationName`은 목록에 없는 조직(회사 · 학교)을 이름으로 더한다([조직 API](organization.md) "미확인 조직"). 같은 이름(대소문자 · 앞뒤 공백 무시, 한글은 조합형으로 맞춤)의 미확인 조직이 있으면 그것을 다시 쓰고, 없으면 미확인 조직을 만든다. 확인된 조직은 이름으로 찾지 않는다(확인된 조직은 이름이 겹칠 수 있다): 화면이 목록에서 고르게 하고, 목록에 없을 때만 이름을 보낸다. 이름은 한 줄 100자까지.
- 만든 조직은 저장과 한 트랜잭션이라 같은 요청의 다른 칸이 틀리면(400 · 409) 만들어지지 않는다.
- 조직별 직업(조직 × 직무 분류의 짝)은 미리 채우지 않고 현직업을 저장할 때 없으면 생긴다(아래 "저장").

#### 현직업의 직급

- 2026-11-12 사용자 결정(#227): 현직업마다 [직급 분류](rank-category.md) 하나를 고를 수 있다(사원 · 대리 · 과장, 장관 · 청장 …). 어느 깊이든 받고 갈래 노드(정부기관 · 회사 · 대학교 · 학교 · 동아리)도 받는다. 서버는 고른 조직의 종류와 직급의 갈래가 맞는지 보지 않는다. 고르기 화면은 고른 조직에서 쓸 직급(#231, [직급 분류 API](rank-category.md) "조직에서 쓸 직급")을 먼저 보인다.
- 직급은 조직별 직업(조직 × 직무 짝)이 아니라 사람의 현직업 하나에 붙는다. 같은 조직 · 직무라도 사람마다 직급이 다르다.
- `currentJobs`를 보내면 직급도 함께 통째로 바뀐다. `rankId`를 빼고 보내면 그 현직업의 직급이 지워진다. `currentJobs`를 보내지 않으면 직급도 그대로다.
- 고른 사람이 있는 직급 분류는 지울 수 없다(직급 분류 API "지우기", 409 `RANK_CATEGORY_IN_USE`).
- 미확인 조직 합치기 때 같은 사람이 두 조직의 같은 직무를 모두 골랐으면 남는 조직(합쳐 받는 쪽)의 현직업 하나만 남으므로 그 행의 직급이 남는다. 한쪽만 골랐으면 그 현직업이 직급과 함께 옮겨진다.

#### 희망 직무

- 조상과 자손을 함께 고르면(개발과 백엔드) 저장할 때 자손만 남긴다(조상은 자손에 들어 있다). 같은 분류를 두 번 고르면 하나만 남긴다. 400이 아니라 정리해서 저장하고 응답에 정리된 목록을 준다. 남은 것의 순서는 보낸 순서다.
- 운영자가 분류를 옮겨 저장된 희망 직무에 조상과 자손이 함께 남을 수 있다. 그대로 보여 주고 다음 저장 때 정리한다.

#### 고르기 화면의 검색

- 직무를 고르는 화면의 검색은 클라이언트가 [직무 분류 나무](job-category.md)(`GET /v1/job-categories`)를 받아 그 안에서 이름과 별칭(`aliases`)으로 거른다(#173). 직급도 같다([직급 분류 나무](rank-category.md) `GET /v1/rank-categories`). 서버 검색 API는 없다. 벡터 검색은 검색이 자주 빗나갈 때 다시 본다. 프로필 응답에는 별칭을 싣지 않는다.

#### 공개

- `jobPublic`이 꺼져 있으면 공개용 프로필에서 지금 상태는 null, 현직업 · 희망 직무는 빈 배열, `jobSeeking`은 `false`다(`jobSeeking`은 늘 불리언이라 구직 중이 아닌 것과 숨긴 것을 가르지 않는다). 켜져 있으면 넷 모두 내 프로필과 같은 모양으로 실린다(미확인 조직의 이름 포함).
- 넷이 모두 비면 `jobPublic`은 늘 `false`다(아래 "공개용 프로필"의 값이 없는 항목 규칙).

#### 자유 글 직업

- 2026-11-11 사용자 결정: V28이 운영 DB의 `profiles.job`을 모두 지우고(null) `job_public`도 껐다. 되돌리기는 배포 전 자동 DB 백업으로만 할 수 있다.
- 기존 클라이언트가 깨지지 않게 응답의 `job` 칸은 남겨 두고 늘 null로 준다. 요청의 `job`은 읽지 않는다(보내도 저장되지 않는다).
- 곧 없앤다: 웹 · 앱이 새 칸으로 옮긴 뒤 응답의 `job`과 DB 칸을 뺀다. 새 클라이언트는 `job`을 읽지도 보내지도 않는다.

#### 정할 것

- 희망 직무 상한(지금 5, 이슈 초안은 3), 현직업 상한(지금 5, 이슈에 숫자가 없어 링크와 같게 두었다).
- 자격 키 "취업상태"와 지금 상태가 같은 사실을 두 번 묻는 문제: 지금 상태를 원천으로 두고 자격 값은 거기서 읽는 것을 추천한다(이 작업에서는 잇지 않았다).
- 다니는 회사 · 학교가 공개 프로필에 보인다: 직업 공개 하나로 묶을지(지금), 조직만 따로 숨길 수 있게 할지.
- 경로 줄의 조직을 누르면 조직 화면으로 갈지.

### 소셜 링크

2026-11-09 사용자 결정(fixabley/dearby-server#20): 주소 대신 그 서비스의 사용자 이름을 저장하고 주소(도메인)는 앱이 붙인다. Notion만 사용자 이름 대신 페이지 주소를 받고 서버는 형식만 본다("노션은 링크 추가하면 링크 검증만 하자").

| `type` | 이름 | 넣는 법 | 앱이 붙이는 주소 |
| --- | --- | --- | --- |
| `github` | GitHub | GitHub 연결(아래 "GitHub 연결") | `https://github.com/{username}` |
| `linkedin` | LinkedIn | 사용자 이름 입력 | `https://www.linkedin.com/in/{username}` |
| `behance` | Behance | 사용자 이름 입력 | `https://www.behance.net/{username}` |
| `pinterest` | Pinterest | 사용자 이름 입력 | `https://www.pinterest.com/{username}` |
| `threads` | Threads | 사용자 이름 입력 | `https://www.threads.com/@{username}` |
| `tiktok` | TikTok | 사용자 이름 입력(연결은 나중에, #62) | `https://www.tiktok.com/@{username}` |
| `facebook` | Facebook | 사용자 이름 입력(사용자 이름이 없으면 숫자 사용자 ID) | `https://www.facebook.com/{username}` |
| `x` | X | 사용자 이름 입력 | `https://x.com/{username}` |
| `notion` | Notion | 페이지 주소 입력(`url`) | 받은 주소 그대로(아래 "Notion 페이지 주소") |

- 응답에는 이 순서로 온다. 모르는 종류(예전의 `instagram` 포함)는 400이다.
- 순서는 넣는 법으로 묶었다: 연결하는 GitHub, 사용자 이름을 입력하는 종류, 페이지 주소를 입력하는 Notion. Threads(#57), TikTok(#61), Facebook(#63), X(#64)는 사용자 이름 종류의 끝에 차례로 더해 이미 있던 종류의 순서를 바꾸지 않았다.
- Threads·TikTok 주소는 경로의 사용자 이름 앞에 `@`가 붙는다. 저장한 값에는 `@`가 없으니(입력의 앞 `@` 하나는 뗀다) 앱이 붙인다. `threads.com`이 지금 주소다: 옛 주소 `www.threads.net/@이름`과 `@`를 뺀 `www.threads.com/이름`은 `www.threads.com/@이름`으로 넘어간다(301, 2026-11-09 확인). TikTok은 `tiktok.com/@이름`이 `www.tiktok.com/@이름`으로 넘어가고(301) `@`를 뺀 `www.tiktok.com/이름`은 404 쪽으로 간다(302, 2026-11-09 확인). TikTok 도움말도 사용자 이름이 `@username` 꼴로 프로필 주소를 이룬다고 적는다(아래 "사용자 이름 형식").
- Facebook은 사용자 이름을 정하지 않은 계정의 주소가 `facebook.com/profile.php?id=숫자`다. 이 숫자(사용자 ID)는 사용자 이름이 없어도 만들어지고 다른 사람이 ID로 프로필을 볼 수 있다고 Facebook이 적는다([사용자 이름과 사용자 ID](https://www.facebook.com/help/211813265517027)). 그래서 사용자 이름 칸에 그 숫자를 넣고, 앱은 같은 꼴(`www.facebook.com/{숫자}`)로 주소를 붙인다. 로그인한 브라우저에서 `facebook.com/4`와 `profile.php?id=4`가 모두 그 프로필(`facebook.com/zuck`)로 열렸다(2026-11-10). 사용자 이름이 없는 계정의 숫자 주소는 확인하지 못했다. `profile.php?id=…` 주소를 통째로 넣으면 다른 종류처럼 400이고 `@`는 붙이지 않는다.
- X 주소는 `x.com/{username}`이다. 옛 주소 `twitter.com/이름`은 `x.com/이름`으로 넘어가고(301), `x.com/@이름`도 `/이름`으로 넘어간다(301, 2026-11-10 확인). 앱은 `@` 없이 붙인다.
- 인스타그램은 소셜 링크에서 뺐다. 프로필 연락처로 옮겼다(아래 "연락처", #49). 소셜 링크의 `socialLinks`에 `instagram`을 보내면 400이다. Notion은 OAuth로 연결하지 않는다(#21은 보류).
- 사용자 이름은 앞뒤 공백과 앞의 `@` 하나를 떼고 아래 형식을 확인한다. 대소문자는 보낸 그대로 둔다.
- 주소를 통째로 붙여 넣으면 형식에 맞지 않아 400이다. 앱은 입력 칸 앞에 주소 앞부분(`linkedin.com/in/`)을 보여 주고 사용자 이름만 받는다.
- 입력 종류는 본인 계정·페이지인지 확인하지 않는다. 남의 사용자 이름이나 페이지도 넣을 수 있으니 화면에서 본인 확인된 링크처럼 보이지 않게 한다. 본인 확인이 되는 것은 GitHub뿐이다.
- 종류를 늘릴 때는 `SocialLinkType`과 `profile_social_links`의 check를 마이그레이션으로 함께 바꾼다.

#### 사용자 이름 형식

공식 규칙이 있으면 그대로 따르고, 공식 규칙이 없거나 실제 주소가 공식 규칙보다 넓으면 주소에 안전한 문자만 본다. 맞는 이름을 막지 않으려는 것이다. 모두 2026-11-09에 확인했다.

| `type` | 서버가 확인하는 형식 | 근거 |
| --- | --- | --- |
| `linkedin` | 글자(라틴 외 글자 포함)·숫자·하이픈 3~100자 | 공식: 직접 정하는 주소는 3~100자이고 공백·기호·특수문자와 "LinkedIn"이라는 단어를 쓸 수 없으며 대소문자를 가리지 않는다([도움말 a542685](https://www.linkedin.com/help/linkedin/answer/a542685)). 하이픈은 공식 문구에 없지만 프로필을 만들 때 자동으로 정해지는 주소에 하이픈·숫자가 섞이고 악센트 글자 같은 라틴 외 글자도 들어간다는 보고가 있어 받는다 |
| `behance` | 영문·숫자·밑줄·하이픈 1~100자(저장 칸 길이) | 공식 도움말에 형식 규칙이 없다([주소 바꾸기 안내](https://help.behance.net/hc/en-us/articles/204484884)는 바꾸는 곳만 적는다). 비공식 안내가 말하는 문자(영문·숫자·밑줄·하이픈, 3~40자)만 보고 길이는 막지 않는다 |
| `pinterest` | 영문·숫자·밑줄 3~30자, 숫자만은 안 된다 | 공식: 글자만 또는 글자·숫자·밑줄, 3~30자, 공백·문장부호 없음, 숫자만으로는 안 된다([Edit your profile](https://help.pinterest.com/en/article/edit-your-profile) "Edit your username") |
| `threads` | 영문·숫자·마침표·밑줄 1~30자(연락처 `instagram`과 같다) | 공식 규칙을 확인하지 못했다. Threads API 문서는 `username`을 "Handle or unique username on Threads."라고만 적는다([Threads Profiles](https://developers.facebook.com/docs/threads/threads-profiles)). Instagram과 연결한 계정은 사용자 이름을 Instagram에서 바꾸고 Threads에 함께 적용된다는 도움말([Where to manage settings for Threads](https://help.instagram.com/1207185479989246))은 본문이 열리지 않아 검색 요약(표의 "Name and username" 줄: 바꾸는 곳 Instagram, 적용되는 곳 Threads and Instagram)으로만 봤다. 그래서 Instagram과 같은 규칙으로 보고 연락처 Instagram(아래 "연락처")의 문자와 길이를 쓴다. Instagram 없이 이메일·전화로 만든 Threads 프로필도 있다([Open Terms Archive 메모](https://opentermsarchive.org/en/memos/threads-expands-profile-creation-beyond-instagram-users/), 2025-05-14 개인정보처리방침 변경). 그 사용자 이름 규칙은 확인하지 못했다 |
| `tiktok` | 영문·숫자·밑줄·마침표 2~24자, 끝은 마침표가 아니다 | 공식: "Your username must contain 2 to 24 characters.", "Usernames can only contain letters, numbers, underscores, and periods. However, periods can't be added to the end of a username."([Changing your username](https://support.tiktok.com/en/getting-started/setting-up-your-profile/changing-your-username), 본문은 스크립트로 그려져 브라우저로 읽었다. 한국어판은 "영문, 숫자, 밑줄, 마침표"). 사용자 이름은 30일에 한 번 바꿀 수 있다(같은 도움말) |
| `facebook` | 영문·숫자·마침표 1~100자(저장 칸 길이). 숫자 사용자 ID도 이 형식에 맞는다 | 공식(2026-11-10, 한국어판을 브라우저로 읽었다): "사용자 이름에는 영숫자(A-Z, 0-9)와 마침표(.)만 포함할 수 있습니다", "사용자 이름은 5자 이상이어야 합니다", 마침표와 대문자로 사용자 이름을 구별하지 않는다(johnsmith55와 John.Smith55는 같다)([맞춤 사용자 이름 가이드라인](https://www.facebook.com/help/105399436216001)). 5자는 새로 정하는 이름의 규칙이고 실제 주소에는 더 짧은 예전 이름이 있어(`facebook.com/zuck`, 4자) 길이는 막지 않는다. 최대 길이도 공식 문구에 없다. Facebook은 앞으로 알파벳이 아닌 문자를 지원할 수 있다고 적는다([사용자 이름 찾기·바꾸기](https://www.facebook.com/help/162586890471598)). 그때 넓힌다 |
| `x` | 영문·숫자·밑줄 1~15자 | 공식(2026-11-10, 브라우저로 읽었다): "Your username cannot be longer than 15 characters.", "A username can only contain alphanumeric characters (letters A-Z, numbers 0-9) with the exception of underscores"([Help with username registration](https://help.x.com/en/managing-your-account/x-username-rules)), "Your username must be more than 4 characters long and can be up to 15 characters or less."([How to change your X username](https://help.x.com/en/managing-your-account/change-x-handle)). 최소 길이는 새로 정하는 이름의 규칙이고 실제로는 더 짧은 예전 이름이 열려(`x.com/ev`, 2자) 막지 않는다 |
| `github` | 확인하지 않는다 | GitHub가 준 `login`을 그대로 저장하고 계정은 바뀌지 않는 GitHub 사용자 id로 가린다(GitHub 문서에도 개인 계정 사용자 이름 규칙은 없다) |

- 확인하지 않는 것: LinkedIn의 "LinkedIn" 단어 금지, Facebook의 도메인 확장자(.com 등)·일반 단어 금지, X의 "X"·"Admin" 단어 금지, 서비스마다의 예약어와 중복, 실제로 있는 계정인지.
- 확인하지 못한 것: LinkedIn 자동 주소에 한글이 들어가는지(들어와도 받는다), Behance의 실제 규칙, Pinterest가 대소문자를 가리는지, Threads의 공식 규칙과 Instagram 없이 만든 프로필의 규칙, Threads가 대소문자를 가리는지(대문자 주소 `www.threads.com/@ZUCK`도 200으로 열리기는 한다), TikTok이 대소문자를 가리는지(`www.tiktok.com/@TikTok`도 200).
- 라틴 외 글자가 든 LinkedIn 이름은 앱이 주소를 붙일 때 퍼센트 인코딩한다. 서버는 퍼센트 인코딩된 값(`%C3%A9`)을 받지 않으므로 앱이 풀어서 보낸다.
- 서비스에서 이름을 바꾸면 저장한 이름은 그대로라 주소가 깨진다. LinkedIn은 옛 주소를 6개월만 이어 주고 Behance는 이어 주지 않는다. GitHub는 옛 주소가 404가 되고 옛 이름을 다른 사람이 가져갈 수 있다. GitHub는 다시 연결하면 새 이름을 받는다. TikTok은 이름을 바꾸면(30일에 한 번) 프로필 주소도 바뀐다고 적는다("Changing your username will also change your profile link.", 위 TikTok 근거와 같은 도움말). Facebook도 이름을 바꾸면 프로필 주소가 바뀌고 옛 이름은 다시 쓰지 못할 수 있다고 적는다([사용자 이름 찾기·바꾸기](https://www.facebook.com/help/162586890471598)). 숫자 사용자 ID를 넣었으면 이름이 바뀌어도 열린다(`facebook.com/4`가 지금 이름 주소로 넘어간다). X는 이름을 바꾸면 옛 이름을 다른 사람이 바로 가져갈 수 있다고 적는다(위 X 근거의 "How to change your X username").

#### Notion 페이지 주소

네트워크로 열어 보지 않고 형식만 본다(2026-11-09 사용자 결정). 받은 주소는 앞뒤 공백만 지워 그대로 저장한다.

- `https`만 받는다.
- 호스트(대소문자는 가리지 않는다)가 아래 가운데 하나여야 한다.

| 호스트 | 무엇인가 | 근거(2026-11-09 확인) |
| --- | --- | --- |
| `notion.site`와 그 하위 도메인(`이름.notion.site`) | 웹에 게시한(Publish) 페이지. 하위 도메인은 사용자가 정한다 | [Manage your Notion Sites](https://www.notion.com/help/manage-your-notion-sites), 페이지 객체의 `public_url` 예시 [developers.notion.com/reference/page](https://developers.notion.com/reference/page) |
| `notion.so`·`www.notion.so` | 앱의 페이지 주소(2026년 6월 전). 지금도 열린다 | [Notion API 변경 기록](https://developers.notion.com/page/changelog) "Existing notion.so links continue to open correctly", [2025-09-03 업그레이드 FAQ](https://developers.notion.com/guides/get-started/upgrade-faqs-2025-09-03)의 `https://notion.so/workspace/…` 예시 |

- 결정을 기다리는 것: `app.notion.com`. 2026년 6월부터 Notion 앱이 페이지 주소로 `app.notion.com/p/…`를 쓰고(같은 변경 기록 "Notion app links in API responses use the new app domain", [Manage your Notion Sites](https://www.notion.com/help/manage-your-notion-sites) "Internally, you will still see the URL as app.notion.com/p/acme", [Notion 소유 도메인 목록](https://www.notion.com/help/allowlist-ip)), 지금 앱에서 복사하는 워크스페이스 페이지 주소가 이 모양이다. 지시받은 호스트 목록에는 없어 지금은 거절한다(더하면 이 호스트 하나만, `SocialLink.kt`의 한 줄).

- 사용자 정보(`@`)가 든 주소는 거절한다(`https://notion.so@다른.호스트`처럼 보이는 곳과 실제 호스트가 다를 수 있다).
- 500자까지(`links`의 주소와 같다). 경로·쿼리·조각은 보지 않는다: 게시한 사이트는 경로에 페이지 id가 없을 수 있고(유료 요금제의 slug, 도메인 첫 화면) 앱 주소에는 `?v=`·`#블록` 같은 것이 붙는다.
- 받지 않는 것: 사용자 지정 도메인(유료 요금제에서 Notion Sites를 자기 도메인으로 게시한 페이지)은 주소만으로 Notion 페이지인지 가릴 수 없어 받지 않는다. `notion.com`·`www.notion.com`은 안내·마케팅 사이트(`/help` 등)라 받지 않는다(개발자 문서 예시에 `https://notion.com/…` 페이지 주소가 있지만 지금은 열리지 않는다).
- 앱 주소(notion.so)는 워크스페이스 안 페이지라 "웹에서 링크가 있는 누구나"를 켜지 않았으면 다른 사람이 열 수 없다. Notion은 게시한 페이지의 notion.site 주소를 공유하라고 안내한다([Public pages and web publishing](https://www.notion.com/help/public-pages-and-web-publishing)). 서버는 공개 여부를 열어 보지 않는다.
- Notion은 주소 모양이 다시 바뀔 수 있다고 밝혔다("their domain and path format may change again"). 호스트 목록은 `SocialLink.kt`의 한 곳에 있다.

### 연락처

2026-11-09 사용자 결정(fixabley/dearby-server#49) "연락처가 프로필에 있으면 좋겠어": 연락처는 프로필이 가진다. #32에서 명함에만 두기로 했던 것을 바꿨다. 보이는 범위는 항목마다의 공개 여부(아래 "공개용 프로필", 새 항목은 비공개)와 앞으로의 명함(#48)이 정한다.

| `type` | 이름 | 넣는 법 | `value` |
| --- | --- | --- | --- |
| `email` | 이메일 | 직접 입력 | 이메일 주소 |
| `phone` | 전화 | 직접 입력 | 전화번호(받은 그대로) |
| `instagram` | Instagram | 사용자 이름 입력 | 사용자 이름. 주소는 앱이 붙인다(`https://www.instagram.com/{value}`) |
| `discord` | 디스코드 | 디스코드 연결(`POST /v1/identities/discord`) | 연결한 디스코드 계정의 사용자 이름(친구 추가에 쓰는 이름). 프로필 주소는 앱이 `externalId`로 붙인다(`https://discord.com/users/{externalId}`) |
| `line` | LINE | LINE ID 입력 | LINE ID. 주소는 앱이 붙인다(`https://line.me/R/ti/p/~{value}`) |
| `whatsapp` | WhatsApp | 전화번호 입력 | 국제 형식 전화번호의 숫자만. 주소는 앱이 붙인다(`https://wa.me/{value}`) |

- `externalId`는 연결 종류(디스코드)의 그 계정 id다(#59). 입력 종류(email·phone·instagram·line·whatsapp)는 null이다. 요청의 `externalId`는 보지 않는다.
- 응답에는 이 순서로 온다. 종류마다 하나라 여섯까지다. 모르는 종류(`kakaotalk` 등)는 400이다. 카카오톡은 넣지 않는다(사용자 결정). LINE·WhatsApp은 메신저·통화가 주류인 서비스라 연락처로 더했다(#89, 2026-11-10 사용자 결정). 서버는 값만 저장하고 링크는 클라이언트가 붙인다.
- 같은 종류를 둘 이상 보내면 400이다. 시안 ㉗-b의 "연락처 추가"는 아직 넣지 않은 종류를 고르는 것으로 본다(아래 "정한 것").
- 이메일은 인증을 거쳐 바꾼다(#163, 아래 "이메일 바꾸기"). 응답의 `verified`가 true인 이메일만 시안의 "인증됨"으로 보인다. 만들기에서 넣은 이메일과 V29 전에 넣은 이메일은 인증 안 됨이다. 전화도 인증을 거쳐 바꾼다(#164, 아래 "전화 바꾸기"). `verified`가 true인 전화만 "인증됨"으로 보인다. 만들기에서 넣은 전화와 V29 전에 넣은 전화는 인증 안 됨이고 남의 번호일 수 있으니 화면에서 확인된 연락처처럼 보이지 않게 한다.
- 값은 앞뒤 공백을 지워 저장한다. Instagram은 앞의 `@` 하나도 뗀다. 이메일·전화·Instagram은 대소문자를 보낸 그대로 둔다.
- LINE은 앞의 `@` 하나, 이어서 `~` 하나도 떼고(둘 뒤의 공백도 지운다)(`@lineid` → `lineid`) 소문자로 바꿔 저장한다. LINE ID가 소문자만 쓰므로 정보를 잃지 않고, 모바일 키보드가 첫 글자를 대문자로 바꿔도 막지 않으려는 것이다.
- WhatsApp은 `+`, 공백, 하이픈, 괄호를 모두 떼 숫자만 저장한다(`+82 10-1234-5678` → `821012345678`).

#### 형식

맞는 값을 막지 않도록 오타를 잡을 만큼만 본다(소셜 링크 "사용자 이름 형식"과 같은 생각). 실제로 있는 주소·번호·계정인지는 보지 않는다.

| `type` | 서버가 확인하는 형식 | 근거 |
| --- | --- | --- |
| `email` | 공백 없는 글자 + `@` 하나 + 점이 든 도메인, 254자까지 | 길이는 RFC 5321의 주소 길이(경로 256자에서 꺾쇠 둘을 뺀 254자). 그 밖의 RFC 5322 문법(따옴표 든 이름 등)은 보지 않는다 |
| `phone` | 숫자 7~15개, 맨 앞의 `+` 하나, 사이의 공백·하이픈·괄호. 25자까지 | 나라를 가리지 않는다(아래 "정한 것"). 15자리는 국제 번호(E.164)의 최대 길이다. `010-1234-5678`, `01012345678`, `+82 10-1234-5678`, `(02) 123-4567` 모두 받는다 |
| `instagram` | 영문·숫자·마침표·밑줄 1~30자 | 공식 도움말을 확인하지 못했다(help.instagram.com이 본문을 내려주지 않았다, 2026-11-09). 비공식 안내 두 곳([HandleGrab](https://www.handlegrab.com/blog/instagram-username-rules), [InstaNamez](https://instanamez.com/instagram-username-rules/))이 함께 말하는 문자와 30자만 본다. 마침표를 처음·끝에 두거나 이어 쓸 수 없다는 규칙은 InstaNamez 본문이 공식 도움말에서 확인되지 않는다고 스스로 밝혀 막지 않는다. 두 곳 모두 대소문자를 가리지 않는다고 적는다 |
| `line` | 영문 소문자·숫자·마침표·하이픈·밑줄 1~30자(대문자는 소문자로 바꾼 뒤 본다) | 문자는 LINE 고객센터 도움말이 말한다: "LINE IDs can only contain lowercase half-width alphanumeric characters, periods (.), hyphens (-), and underscores (_)."([About LINE IDs and how to set, check, and share them](https://help.line.me/line/?contentId=20000126), 2026-11-10 읽음). 길이는 이 도움말에 없다. 4~20자로 알려졌지만 공식으로 확인하지 못해 맞는 값을 막지 않도록 1~30자로 넉넉히 둔다 |
| `whatsapp` | 숫자 7~15개, 맨 앞은 0이 아님(`[1-9][0-9]{6,14}`). 입력의 `+`·공백·하이픈·괄호는 뗀 뒤 본다 | WhatsApp 도움말(click to chat)이 말하는 `wa.me` 번호 꼴: 국제 형식이고 맨 앞의 0과 `+`, 괄호, 하이픈이 없다. 예로 한국 010-1234-5678은 `821012345678`이다. 길이는 국제 번호(E.164)의 7~15자리를 쓴다(7은 PHONE과 같은 하한이다) |
| `discord` | 확인하지 않는다 | 디스코드가 준 `username`을 그대로 보여 준다 |

- 전화번호는 받은 그대로 둔다(나라 번호를 붙이거나 하이픈을 고치지 않는다). 휴대폰 인증으로 넣은 번호는 Firebase가 준 국제 형식(`+821012345678`) 그대로다. 화면은 `+82`로 시작하는 번호를 국내 표기로 바꿔 보인다. 앱은 걸기·문자 주소(`tel:`)를 만들 때 숫자와 `+`만 남긴다.
- WhatsApp 값이 0으로 시작하면 400이다(국제 형식이 아니다). 오류 문장이 나라 번호부터 넣으라고 안내한다. 서버는 나라 번호를 붙여 주지 않는다(`010-1234-5678`이 한국 번호인지 알 수 없다).
- 형식을 좁히면 이미 저장한 값을 불러오지 못할 수 있다. 그때는 마이그레이션으로 행을 고친다.

#### LINE·WhatsApp 주소

서버는 값만 저장하고 링크는 클라이언트가 붙인다.

| `type` | 주소 | 비고 |
| --- | --- | --- |
| `line` | `https://line.me/R/ti/p/~{LINE ID}` | `/R/` 경로는 LINE이 앱으로 바로 여는 주소로 등록해 둔 묶음이라 앱이 깔려 있으면 앱이 열린다(`line.me/.well-known/apple-app-site-association`과 LINE Developers "Using LINE features with the LINE URL scheme" 문서로 확인). 다만 개인 ID에 `~`를 붙인 꼴이 `/R/`에서 동작하는지는 실기기에서 확인하지 못했다 |
| `whatsapp` | `https://wa.me/{숫자}` | WhatsApp 공식 도움말 click to chat. 한국 010-1234-5678은 `https://wa.me/821012345678` |

- LINE ID는 사용자가 정한 영문 소문자 ID이고 설정하면 바꾸거나 지울 수 없다(위 도움말). 설정하지 않은 사람은 LINE ID가 없으니 `line` 연락처를 넣을 수 없다.
- WhatsApp 값은 전화번호라 공개로 켜면 번호가 그대로 남에게 드러난다. 앱은 켜기 전에 안내한다. 전화와 마찬가지로 본인 확인은 없다.

#### 이메일 바꾸기

2026-11-11 사용자 요청(#163, 같은 날 Firebase로 바꿈): 이메일은 Firebase 이메일 링크 로그인을 마친 뒤 받은 ID 토큰으로 바뀐다. 주소는 토큰의 것이고 인증됨·비공개로 시작한다. 인증 전에는 기존 이메일이 그대로다. 흐름·규칙·오류는 [이메일 인증 API](email-verification.md)에 있다.

- 고치기(`PATCH /v1/profiles/me`)로 다른 주소를 넣거나 없던 이메일을 넣으면 400 `EMAIL_CHANGE_REQUIRES_VERIFICATION`이다. 같은 값(대소문자까지)·공개 여부 바꾸기·지우기는 된다.
- 만들기(`POST /v1/profiles`)는 이메일을 받고 인증 안 됨으로 저장한다. 프로필이 있어야 인증을 요청할 수 있어서다.
- 인증되면 이메일 연락처가 새 주소로 바뀌고 `verified: true`다. 새 주소는 기존 이메일의 공개 여부와 관계없이 비공개로 시작한다(2026-11-11 결정).
- 인증 여부는 공개 프로필에도 실린다(공개로 켠 이메일만).

#### 전화 바꾸기

2026-11-11 사용자 요청(#164): 전화는 Firebase 전화 인증(문자 코드)을 마친 뒤 받은 ID 토큰으로 바뀐다. 번호는 토큰의 것(국제 형식 `+821012345678`, 한국만)이고 인증됨·비공개로 시작한다. 흐름·규칙·오류는 [휴대폰 인증 API](phone-verification.md)에 있다.

- 고치기로 다른 번호를 넣거나 없던 번호를 넣으면 400 `PHONE_CHANGE_REQUIRES_VERIFICATION`이다. 같은 값(글자 그대로, 표기가 다르면 다른 값)·공개 여부 바꾸기·지우기는 된다.
- 만들기는 전화를 받고 인증 안 됨으로 저장한다(이메일과 같다).
- 인증 여부는 공개 프로필에도 실린다(공개로 켠 전화만).

#### 디스코드

- 입력받지 않는다. 로그인·연결 때 저장한 디스코드 계정의 사용자 이름(`username`, [로그인 API](auth.md) "디스코드")을 읽어 보여 준다. 디스코드에서 이름을 바꾸면 다음 디스코드 로그인이나 다시 연결 때 바뀐다.
- 디스코드가 연결돼 있지 않으면 `contacts`에 `discord`가 없다. 앱은 그때 연결 버튼을 보여 주고 연결(`POST /v1/identities/discord`)로 이어 간다. 연결이 끝나면 내 프로필을 다시 불러온다.
- 사용자 이름을 아직 받지 못한 계정도 `discord`가 없다: 이 기능 전(`V11__identity_username.sql` 전)에 연결한 디스코드 계정이다. 앱의 연결 버튼으로 같은 계정을 다시 연결하면(204) 사용자 이름이 채워진다. 다음 디스코드 로그인 때도 채워진다.
- `externalId`는 디스코드 사용자 id(로그인·연결 때 받은 ID 토큰의 `sub`, `user_identities.subject`)다. 디스코드 프로필 주소는 사용자 이름이 아니라 이 숫자 id를 쓴다(`https://discord.com/users/{externalId}`, 사용자 이름 주소는 `channels/@me`로 넘어간다고 2026-11-09 사용자가 확인했다). 디스코드 id는 Snowflake 문자열이다([Reference](https://docs.discord.com/developers/reference) "Snowflakes": 숫자지만 문자열로 온다).
- 디스코드 사용자 id는 사용자가 바꿀 수 없는 고정 식별자다. 사용자 이름과 달리 계정마다 하나로 정해지고 계정을 만든 시각이 들어 있다(같은 문서 "Convert Snowflake to DateTime"). 그래서 디스코드를 공개로 켰을 때만 남에게 나간다: 공개용 프로필에는 디스코드 항목 통째로 공개로 켰을 때만 실리고, 끄면 항목과 함께 빠진다. 한 번 본 사람은 끈 뒤에도 그 id로 계정을 찾을 수 있다.
- 공개 여부는 `PATCH /v1/contacts/discord {"public": true}`로 바꾼다. 200과 `{"type": "discord", "value": "doyun", "externalId": "175928847299117063", "public": true}`를 준다. `public`이 빠지면 400, 프로필이 없으면 404 `PROFILE_NOT_FOUND`, 디스코드가 없으면(위 두 경우) 404다.
- 처음 보일 때는 비공개다. 같은 디스코드 계정을 다시 연결해도 공개 여부는 그대로다. 연결을 끊고 다른 디스코드 계정을 연결하면 새 항목이라 비공개로 돌아간다(공개 여부를 정한 계정 id를 함께 둔다).
- 연결 해제(`DELETE /v1/identities/discord`)는 프로필을 건드리지 않는다. 디스코드가 없어지면 연락처에서도 빠진다. 공개 여부 행은 남아 있다가 끊긴 동안 프로필을 고치면 지워진다. 그래서 끊었다가 같은 계정을 다시 연결하면, 그 사이 프로필을 고치지 않았으면 끊기 전 공개 여부가 돌아오고 고쳤으면 비공개로 시작한다.

#### 정한 것

시안과 이슈에 숫자·규칙이 없어 2026-11-09에 정했고, 같은 날 사용자가 앞의 둘(종류마다 하나, 전화 규칙)을 확인했다. 뒤의 둘은 근거가 없거나 노출이 늘지 않아 조율 세션이 정했다(#51).

- 종류마다 하나: 이슈의 종류(이메일·전화·Instagram·디스코드)가 하나씩이고 시안 ㉗-j도 이메일·전화를 하나씩 켜고 끈다. 디스코드는 연결 계정이 하나뿐이다. 여러 개(개인·학교 이메일 등)가 필요해지면 응답은 이미 배열이라 모양을 바꾸지 않고 규칙과 저장 키만 바꾼다.
- 전화는 나라를 가리지 않는다: 형식 검사는 오타를 막는 것이고, 한국 번호만 받으면 외국 번호를 쓰는 참여자를 막는다. 나라별 번호 규칙은 따로 라이브러리가 있어야 정확히 볼 수 있다. 문자 인증(#164)을 붙이면서 인증한 번호만 국제 형식(E.164)으로 두기로 했다. 직접 넣는 번호는 지금처럼 받은 그대로다.
- Instagram 사용자 이름의 마침표 위치(처음·끝·연속)는 막지 않는다: 공식 규칙을 확인하지 못해 근거 없이 막지 않는다.
- 디스코드를 끊었다가 같은 계정을 다시 연결할 때의 공개 여부는 위 "연결 해제"대로 둔다: 같은 계정이라 노출이 새로 늘지 않는다.

### 공개용 프로필

2026-11-09 사용자 결정(fixabley/dearby-server#33): 교환 전 프로필(`GET /v1/profiles/{handle}`, 비로그인 포함)에 보일 항목을 사용자가 항목마다 켜고 끈다. 새로 넣은 항목은 비공개로 시작한다.

| 항목 | 공개 여부 | 켜고 끄는 곳 |
| --- | --- | --- |
| 핸들·이름 | 늘 공개 | 없음(주소와 알아보기에 필요하다) |
| 사진 | 늘 공개 | 없음(#130, 아래) |
| 실명 | 늘 비공개 | 없음(공개용 프로필에 싣지 않는다. 명함에 담아 건넨다, [명함 API](card.md)) |
| 직업(지금 상태 · 현직업 · 희망 직무 · 구직 중을 함께)·소개 | `jobPublic`·`bioPublic` | `POST /v1/profiles`, `PATCH /v1/profiles/me` |
| 사용자 이름·페이지 주소를 입력하는 소셜 링크 각각 | 항목의 `public` | `socialLinks`(만들기·고치기) |
| 링크 각각 | 항목의 `public` | `links`(만들기·고치기) |
| GitHub | 항목의 `public` | `PATCH /v1/social-links/github {public}` |
| 연락처(이메일·전화·Instagram·LINE·WhatsApp) 각각 | 항목의 `public` | `contacts`(만들기·고치기) |
| 디스코드 연락처 | 항목의 `public` | `PATCH /v1/contacts/discord {public}` |

- 새로 넣은 항목은 비공개다: 만들기에서 공개 여부를 빼거나 null이면 `false`, 목록 항목에서 `public`을 빼거나 null이면 `false`, 새로 연결한 GitHub와 디스코드도 `false`다.
- 값이 없는 직업(`jobSeeking: false` 포함)·소개는 공개 여부가 늘 `false`다. 비운 뒤 다시 넣으면 새로 넣은 항목이라 비공개로 시작한다(값과 함께 `jobPublic: true`를 보내면 바로 공개).
- 직업·소개의 값만 고치면(`jobPublic`을 빼면) 공개 여부는 그대로다.
- `socialLinks`·`links`·`contacts`는 통째로 바뀌므로 공개 여부도 보낸 목록대로 바뀐다. 바꾸지 않는 항목도 지금의 `public`을 함께 보낸다(빼면 비공개가 된다). 앱은 내 프로필의 항목을 고쳐 보내면 되는데, `socialLinks`에서는 github 항목을, `contacts`에서는 discord 항목을 빼고 보낸다(넣으면 400).
- GitHub와 디스코드는 고치기의 `socialLinks`·`contacts`에 넣을 수 없어 공개 여부를 따로 바꾼다. 같은 계정을 다시 연결하면 공개 여부는 그대로다.
- 내 프로필(`GET /v1/profiles/me`)은 모든 항목과 공개 여부를 준다. 공개용 프로필의 모양은 아래 "다른 사람 프로필"에 있다.
- 사진을 늘 공개로 둔 근거(2026-11-10 추천안, 정할 것): ㉗-i 교환 전 다른 사람 프로필이 이름·핸들 옆에 아바타 원을 그리고(시안 예시는 사진이 없어 첫 글자), ㉗-b에 사진 공개 토글이 없다. 반대쪽 근거는 "새로 넣은 항목은 비공개로 시작한다"(#33)이다. 비로그인도 핸들만 알면 사진을 본다. 나중에 공개 여부를 두면 `imagePublic` 칸을 더하면 되고 응답 모양은 그대로다.
- `V10__profile_visibility.sql`이 칸을 더할 때 이미 있던 항목도 모두 비공개로 두었다. 그 전까지 교환 전 프로필에 보이던 직업·소개도 켜기 전까지는 보이지 않는다. `V28__job_normalization.sql`이 자유 글 직업을 지우며 직업 공개 여부도 모두 껐다(#139).

## GitHub 연결

2026-11-09 사용자 결정(#20): GitHub는 사용자 이름을 입력받지 않고 GitHub 로그인(OAuth)으로 계정을 확인해 넣는다. 디스코드 로그인과 같은 PKCE 구조다([로그인 API](auth.md) "디스코드"). 근거 문서는 GitHub의 [Authorizing OAuth apps](https://docs.github.com/en/apps/oauth-apps/building-oauth-apps/authorizing-oauth-apps)이고 2026-11-09에 확인했다.

### 흐름(PKCE)

1. 앱·웹이 `codeVerifier`(영문·숫자와 `-` `.` `_` `~`로 된 43~128자 무작위 값), `codeChallenge = BASE64URL(SHA256(codeVerifier))`, 무작위 `state`를 연결할 때마다 새로 만든다.
2. GitHub 인가 주소를 연다. scope는 넣지 않는다: scope가 없어도 공개 정보(`login`·`id`)는 읽을 수 있다. 다른 GitHub 계정을 고르게 하려면 `prompt=select_account`를 더한다.

```
https://github.com/login/oauth/authorize?client_id=<GITHUB_CLIENT_ID>&redirect_uri=<redirectUri>&state=<state>&code_challenge=<codeChallenge>&code_challenge_method=S256
```

3. 돌아온 주소의 `state`가 보낸 값과 같은지 앱·웹이 확인한다. `error=access_denied`면 사용자가 취소한 것이다.
4. 로그인한 상태로 `POST /v1/social-links/github {code, codeVerifier, redirectUri}`를 부른다. `redirectUri`는 2번의 값과 글자 하나까지 같아야 한다. 인가 code는 10분 뒤 만료된다(GitHub 문서). OAuth 표준대로 한 번만 쓸 수 있다고 보지만, 다시 쓴 code를 GitHub가 어떤 error로 알리는지는 확인하지 못했다.
5. 성공하면 200과 연결한 소셜 링크 `{"type": "github", "username": "octocat", "public": false}`를 준다. 내 프로필의 `socialLinks`에도 나온다. 새로 연결한 GitHub는 비공개로 시작한다(위 "공개용 프로필").

앱·웹은 GitHub Client ID(공개 값)를 빌드 설정으로 가진다.

### 서버가 하는 일

1. 설정(`GITHUB_CLIENT_ID`·`GITHUB_CLIENT_SECRET`·`GITHUB_REDIRECT_URIS`)이 하나라도 비면 GitHub를 부르지 않고 503 `PROVIDER_DISABLED`다. 앱은 이때 연결 버튼을 숨긴다.
2. `redirectUri`가 `GITHUB_REDIRECT_URIS`에 글자 그대로 있는지 본다. 없으면 GitHub를 부르지 않고 400이다.
3. `https://github.com/login/oauth/access_token`에서 client id·client secret·`code`·`redirect_uri`·`code_verifier`로 토큰을 받는다(`Accept: application/json`). PKCE를 써도 GitHub는 client secret을 요구한다.
4. 받은 토큰으로 `GET https://api.github.com/user`를 한 번 불러 `id`·`login`을 읽는다(`User-Agent: dearby-server`, `X-GitHub-Api-Version: 2026-03-10`).
5. `login`을 사용자 이름으로, `id`를 `external_id`로 저장한다. GitHub 토큰은 저장하지 않고 버린다(새로 만든 OAuth 앱이 함께 주는 refresh token도).

| 상황 | 응답 |
| --- | --- |
| 처음 연결 | 200, 저장(비공개) |
| 같은 GitHub 계정(같은 id)을 다시 연결 | 200, 사용자 이름만 새로 받고 공개 여부는 그대로다. GitHub에서 이름을 바꿨을 때 다시 연결한다 |
| 다른 GitHub 계정이 이미 연결돼 있음 | 409 `SOCIAL_LINK_ALREADY_CONNECTED`. 먼저 끊고 다시 연결한다 |
| 프로필이 없음 | 404 `PROFILE_NOT_FOUND` |
| 인가 code가 틀림·만료(`bad_verification_code`), `redirect_uri`가 인가 요청과 다름(`redirect_uri_mismatch`), `code_verifier`가 빠짐·다름(`invalid_grant`로 온다는 보고) | 401. 처음부터 다시 한다 |
| 사용자의 GitHub 기본 이메일이 인증되지 않음(`unverified_user_email`) | 400 |
| GitHub가 응답하지 않음, 5xx, client secret이 틀린 설정 오류, 예상하지 못한 응답 | 502 |

- GitHub는 토큰 교환 실패를 대개 HTTP 200과 본문의 `error`로 준다([오류 목록](https://docs.github.com/en/apps/oauth-apps/maintaining-oauth-apps/troubleshooting-oauth-app-access-token-request-errors): `bad_verification_code`·`redirect_uri_mismatch`·`incorrect_client_credentials`·`unverified_user_email`). `code_verifier`가 빠졌거나 맞지 않으면 400 `invalid_grant`로 온다는 보고도 있다. 그래서 서버는 상태 코드가 아니라 `error` 이름으로 가른다.
- 같은 GitHub 계정을 여러 Dearby 계정에 연결하는 것은 막지 않는다.
- 공개 여부 `PATCH /v1/social-links/github {"public": true}`는 200과 바꾼 소셜 링크를 준다. `public`이 빠지면 400, 프로필이 없으면 404 `PROFILE_NOT_FOUND`, 연결돼 있지 않으면 404 `SOCIAL_LINK_NOT_CONNECTED`다.
- 끊기 `DELETE /v1/social-links/github`는 204이고 프로필이 없으면 404 `PROFILE_NOT_FOUND`, 연결돼 있지 않으면 404 `SOCIAL_LINK_NOT_CONNECTED`다(이 `code`는 #77에서 붙였다. 그 전에는 `code`가 없었다). GitHub 쪽 앱 승인은 그대로 남는다(연결의 토큰은 서버에 없다). 저장소 가져오기에서 쥔 GitHub App 사용자 토큰이 있으면 끊을 때 바로 폐기한다(아래 "쥔 토큰"). 그 계정으로 받은 저장소 목록과 기여 수의 확인 기록도 끊을 때 지운다(프로젝트에 저장된 값은 그대로다). 사용자는 GitHub Settings > Applications > Authorized OAuth Apps에서 직접 취소할 수 있다(앱별 주소 `https://github.com/settings/connections/applications/<GITHUB_CLIENT_ID>`).
- 프로필 고치기(`PATCH /v1/profiles/me`)의 `socialLinks`로는 GitHub를 바꾸거나 지우지 못한다. 넣으면 400이다.

### GitHub OAuth 앱 만들기

GitHub OAuth 앱은 사용자가 직접 만들고 키는 `.env.local`(운영은 환경 변수)에만 둔다. GitHub App이 아니라 OAuth App이다. 근거는 GitHub 문서 [Creating an OAuth app](https://docs.github.com/en/apps/oauth-apps/building-oauth-apps/creating-an-oauth-app)이고 2026-11-09에 확인했다.

1. GitHub 오른쪽 위 프로필 사진 > Settings > 왼쪽 Developer settings > OAuth apps > New OAuth App(처음이면 Register a new application)으로 간다. 바로가기는 https://github.com/settings/applications/new 이다. 조직 소유로 만들려면 조직의 Settings > Developer settings에서 만든다.
2. 칸을 채운다.
   - Application name: 사용자가 승인 화면에서 보는 이름(예: Dearby)
   - Homepage URL: 서비스 주소
   - Application description: 선택
   - Authorization callback URL: 아래 "콜백 주소"의 값. 2026-08-14부터 앱 하나에 10개까지 넣을 수 있다(Add callback URL). 그 전에는 하나뿐이었으니 "OAuth 앱은 콜백 주소가 하나"라는 옛 글은 따르지 않는다
   - Enable Device Flow: 켜지 않는다(CLI·기기용이다)
   - Expire user access tokens: 기본으로 켜져 있다. 서버가 토큰을 저장하지 않으므로 그대로 둔다
3. Register application을 누른다.
4. 앱 설정 화면에서 Client ID를 확인하고 client secret을 새로 만든다. 두 값을 `GITHUB_CLIENT_ID`·`GITHUB_CLIENT_SECRET`에 넣는다. secret이 새어 나가면 새로 만들어 서버 값을 바꾸고 옛것을 지운다.
5. 등록한 콜백 주소를 `GITHUB_REDIRECT_URIS`에 쉼표로 똑같이 넣는다.

#### 콜백 주소

- 주소마다 wildcard matching을 끄고 정확한 주소를 등록한다. 켜면 등록한 주소의 하위 경로·서브도메인으로도 code가 돌아갈 수 있어 GitHub도 끄기를 권한다. 2026-08-03 전에 콜백 주소가 하나였던 앱은 켜져 있으니 확인한다. 꺼져 있으면 인가 요청의 `redirect_uri`가 등록한 주소와 글자 그대로 같아야 한다.
- 서버의 `GITHUB_REDIRECT_URIS`도 글자 그대로 비교한다.
- GitHub 문서는 loopback 주소(`127.0.0.1`·`::1`)의 포트가 달라도 된다고 하지만 wildcard를 끈 때도 그런지는 적지 않았다. 로컬 웹 개발 서버는 포트까지 같은 주소를 등록한다.

| 쓰는 곳 | 콜백 주소(예) |
| --- | --- |
| 운영 웹 | `https://<웹 도메인>/auth/github/callback` |
| 로컬 웹 개발 서버(3000번 포트) | `http://localhost:3000/auth/github/callback` |
| iOS·Android 앱 | `dearby://social-links/github` 같은 앱 scheme |

- 앱 scheme은 GitHub 문서에 허용한다고 적혀 있지 않다. 인가 요청 설명에 "non-HTTP redirect URI"를 가진 앱이 나오고 GitHub Desktop이 자기 scheme(`x-github-desktop-auth://oauth`)으로 code를 받는 것으로 보아 될 것으로 보지만, 실제로 등록되는지는 앱을 만들 때 확인한다.
- 앱 scheme으로 돌아온 code는 다른 앱이 가로챌 수 있지만 `codeVerifier`가 없으면 토큰으로 바꿀 수 없다(PKCE).
- iOS는 `ASWebAuthenticationSession`(callback scheme `dearby`), Android는 Custom Tab과 그 scheme의 intent filter로 돌아온다. 웹은 돌아오는 페이지(예: `/auth/github/callback`)에서 `code`·`state`를 읽는다.

로컬 `.env.local` 예: `GITHUB_REDIRECT_URIS=http://localhost:3000/auth/github/callback,dearby://social-links/github`

#### 로컬에서 손으로 확인하기

웹 앱이 없어도 확인할 수 있다. 로컬 웹 콜백 주소를 등록하고, 흐름 1번의 값으로 인가 주소를 브라우저에서 연다. 승인하면 브라우저가 `http://localhost:3000/auth/github/callback?code=…&state=…`로 간다(페이지가 없어도 주소창에 보인다). 그 code와 codeVerifier로 `POST /v1/social-links/github`를 부른다.

### 설정

| 키 | 뜻 |
| --- | --- |
| `GITHUB_CLIENT_ID`·`GITHUB_CLIENT_SECRET` | GitHub OAuth 앱의 Client ID·client secret |
| `GITHUB_REDIRECT_URIS` | 앱·웹이 보낼 수 있는 redirect URI(쉼표 구분, 글자 그대로 비교). OAuth 앱의 콜백 주소와 같은 값 |


### GitHub 저장소 목록·가져오기

2026-11-10 사용자 요청(#77): GitHub가 연결돼 있으면 저장소를 가져와 프로젝트 폼에서 골라 넣는다. "비공개나 조직 저장소도 사용자가 선택하면 가져와줘. 민감정보 제외하고." 경로는 둘이다.

| 경로 | 무엇을 주나 | 사용자가 하는 일 |
| --- | --- | --- |
| `GET /v1/social-links/github/repositories?page=` | 연결한 계정의 공개 저장소 | 없음(연결만 돼 있으면 된다) |
| `POST /v1/social-links/github/repositories {code, codeVerifier?, redirectUri}` | 사용자가 Dearby GitHub App에 내어 준 저장소(비공개·조직 저장소 포함) | GitHub App을 설치하며 저장소를 고르고 인가한다 |

응답은 같은 모양이다.

```json
{"items": [
  {"fullName": "doyun/moa-ios", "private": false, "owned": true, "fork": false, "createdAt": "2024-02-03T04:05:06Z", "pushedAt": "2026-10-30T12:00:00Z"},
  {"fullName": "some-org/team-app", "private": true, "owned": false, "fork": false, "createdAt": "2025-01-10T09:00:00Z", "pushedAt": null}
], "nextPage": null, "truncated": false}
```

| 칸 | 뜻 |
| --- | --- |
| `fullName` | `소유자/저장소`. 프로젝트 본문의 `gitHubRepositories[].fullName`에 그대로 넣는다([프로젝트 API](project.md)) |
| `private` | 비공개 저장소인지. 공개 목록(GET)에서는 늘 false다 |
| `owned` | 저장소 소유자가 연결한 계정인지(조직 저장소·남의 저장소면 false). 역할은 사용자가 고르지 않는다. 프로젝트를 저장할 때 서버가 이 값의 기록과 세기 기록으로 정한다([프로젝트 API](project.md) "저장소의 역할") |
| `fork` | 포크한 저장소인지 |
| `createdAt` | 저장소를 만든 시각(GitHub `created_at`). 포크는 포크한 시각이지 원본을 만든 시각이 아니다 |
| `pushedAt` | 마지막 push 시각(GitHub `pushed_at`). 아직 push가 없으면 null |
| `nextPage` | GET의 다음 쪽 번호. 마지막 쪽이면 null이고 POST는 늘 null이다 |
| `truncated` | POST가 상한이나 기한에 걸려 일부만 읽었으면 true(아래 "비공개·조직 저장소"). GET은 늘 false다 |

- 민감정보 제외: 서버는 GitHub 응답에서 위 여섯 칸만 읽어 준다. 설명·주제·언어·기본 브랜치·주소·별 수는 싣지 않는다. 목록은 본인에게만 준다(다른 사용자·공개용 프로필 응답에 섞이지 않는다). 저장소 이름은 서버에 글자로 저장하지 않는다. 서버는 돌려준 저장소마다 이름의 해시(서버 비밀로 만든 HMAC)와 `owned`, 확인 시각만 확인 기록으로 7일 동안 남긴다(#82, [프로젝트 API](project.md) "확인 기록"). 사용자가 고르지 않은 저장소도 해시로는 남는다. 기록은 응답으로 나가지 않고 그 사용자의 프로젝트를 저장할 때 서버만 읽는다. 사용자가 고른 것만 프로젝트 저장 본문으로 들어온다. 저장소 이름과 GitHub 토큰은 로그에 남기지 않는다(상태 코드·오류 이름·개수만). 가져오기(POST)가 받은 GitHub 토큰은 DB에 넣지 않고 서버 메모리에만 최대 10분 쥔다(아래 "쥔 토큰").
- `createdAt`·`pushedAt`은 폼이 작업 기간을 제안할 때 쓰는 근거일 뿐이고 확인된 작업 기간이 아니다. 시각은 ISO 8601이고 GitHub가 준 그대로 UTC(`Z`)다.
- 프로젝트를 저장할 때 서버는 최근 7일 안에 이 사용자에게 돌려준 목록(GET·POST 어느 쪽이든)의 `owned`와 기여 수 세기의 기록으로 저장소의 역할과 `verified`를 정한다([프로젝트 API](project.md) "저장소의 역할"). 목록에 있었다는 것만으로는 `verified`가 되지 않는다: 내 계정의 저장소면 `OWNER`, 남의 저장소·조직 저장소는 세어서 커밋이나 PR이 있어야 `CONTRIBUTOR`다. GitHub 연결을 끊으면 그 계정으로 받은 목록과 기여 수의 기록은 바로 지운다(다른 계정으로 다시 연결한 뒤 옛 계정의 숫자와 소유 여부가 섞이지 않게). 프로젝트에 저장된 값은 스스로 내려가지 않는다.
- 비공개 저장소의 이름은 프로젝트에 넣으면 프로젝트의 일부로 저장된다. 지금 프로젝트는 주인만 본다. 다른 사람에게 보이기를 붙일 때 비공개 저장소를 어떻게 보일지 정해야 한다(#77 보고의 선택지).

#### 공개 저장소: GET /v1/social-links/github/repositories?page=

- GitHub 연결은 scope 없이 인가받고 토큰을 저장하지 않는다(위 "서버가 하는 일"). 그래서 사용자 토큰 대신 연결의 OAuth 앱 client id·client secret(Basic 인증)으로 공개 정보만 읽는다. GitHub 문서: "OAuth apps can also use their client ID and client secret to fetch public data", 한도는 앱마다 시간당 5000번이고 인증 없는 요청은 IP마다 시간당 60번이다([Rate limits for the REST API](https://docs.github.com/en/rest/using-the-rest-api/rate-limits-for-the-rest-api), 2026-11-10 확인).
- 서버가 하는 일: 저장한 GitHub 사용자 id로 지금 사용자 이름을 찾고(`GET /user/{account_id}`, "takes their durable user ID instead of their login, which can change over time", [Users](https://docs.github.com/en/rest/users/users)), 그 이름으로 `GET /users/{username}/repos?type=all&sort=pushed&per_page=100&page=`를 부른다([Repositories](https://docs.github.com/en/rest/repos/repos#list-repositories-for-a-user), "Lists public repositories for the specified user"). 저장한 사용자 이름을 바로 쓰지 않는 까닭: GitHub에서 이름을 바꾸면 옛 이름을 다른 사람이 가져갈 수 있다. 요청 하나에 GitHub 호출이 두 번이다.
- `page`는 1부터이고 빼면 1이다. 한 쪽은 100개까지, 최근에 push한 순서다. `nextPage`는 다음 쪽 번호이고 마지막 쪽이면 null이다(GitHub `Link` 헤더의 `rel="next"`).
- `type=all`로 부른다. 소유하지 않은 공개 저장소(`owned: false`: 협력자로 들어간 저장소, 조직 저장소)가 어디까지 오는지는 GitHub 문서에 없어 확인하지 못했다. 저장한 GitHub 사용자 이름(`socialLinks`의 `username`)은 이 호출로 바뀌지 않는다.
- 캐시는 두지 않았다. GitHub 한도(시간당 5000번)는 요청 2500번에 해당하고, 넘으면 다음 시각까지 이 목록만 429 `GITHUB_RATE_LIMITED`다. 사용자마다의 횟수 제한은 아래 "오류".

#### 비공개·조직 저장소: POST /v1/social-links/github/repositories

GitHub App(권한: 저장소 Metadata·Issues·Pull requests 읽기. Contents는 없고 넣지 않는다)을 쓴다. Issues·Pull requests 읽기는 기여 수 세기(아래 "GitHub 기여 수", #84) 때문에 더했고 목록에는 Metadata만 쓴다. 근거(2026-11-10, docs.github.com):

- OAuth 앱으로 비공개 저장소를 보려면 `repo` scope뿐이다: "Grants full access to public and private repositories including read and write access to code, commit statuses, repository invitations, collaborators, deployment statuses, and repository webhooks"([Scopes for OAuth apps](https://docs.github.com/en/apps/oauth-apps/building-oauth-apps/scopes-for-oauth-apps)). 이름만 읽는 scope는 없다. 조직이 OAuth 앱 접근 제한을 켰으면 승인받지 않은 OAuth 앱은 조직의 비공개 자원을 읽지 못한다([About OAuth app access restrictions](https://docs.github.com/en/organizations/managing-oauth-access-to-your-organizations-data/about-oauth-app-access-restrictions)).
- GitHub App은 권한을 잘게 고르고 사용자가 저장소를 고른다: "GitHub Apps are preferred to OAuth apps because they use fine-grained permissions, give more control over which repositories the app can access, and use short-lived tokens"([Differences between GitHub Apps and OAuth apps](https://docs.github.com/en/apps/oauth-apps/building-oauth-apps/differences-between-github-apps-and-oauth-apps)). 사용자 토큰은 "can only access resources that both the user and app can access"([Generating a user access token](https://docs.github.com/en/apps/creating-github-apps/authenticating-with-a-github-app/generating-a-user-access-token-for-a-github-app)).
- 확인하지 못한 것: Metadata 읽기 권한만으로 비공개 저장소의 이름·`private`·`fork`·`created_at`·`pushed_at`·`owner`가 온다는 직접 문장과 Metadata만으로는 코드를 읽지 못한다는 직접 문장(코드는 별도 권한 "Contents"라고만 적혀 있다). 실제 GitHub App으로 확인해야 한다.

흐름:

1. 사용자가 Dearby GitHub App을 설치한다(`https://github.com/apps/<앱 이름>/installations/new`). 계정(개인·조직)을 고르고 "All repositories" 또는 "Only select repositories"로 저장소를 고른다. 조직은 소유자가 설치하고, 멤버가 고르면 소유자에게 설치 요청이 간다([Installing a GitHub App from a third party](https://docs.github.com/en/apps/using-github-apps/installing-a-github-app-from-a-third-party)). 앱에서 "Request user authorization (OAuth) during installation"을 켜 두면 설치 직후 2번으로 이어진다.
2. 앱·웹이 GitHub 연결과 같은 PKCE 흐름으로 인가 code를 받는다. 주소는 같고 `client_id`만 GitHub App의 것(`GITHUB_APP_CLIENT_ID`)이다. GitHub App은 scope를 쓰지 않는다. 이미 인가한 사용자는 화면 없이 바로 돌아온다.
3. `POST /v1/social-links/github/repositories {code, codeVerifier, redirectUri}`를 부른다. 본문은 GitHub 연결과 같은 모양이고 `redirectUri`는 `GITHUB_APP_REDIRECT_URIS` 중 하나다. 설치 화면에서 바로 돌아온 code는 `codeVerifier` 없이 보낸다(아래 "설치 화면에서 돌아온 code").
4. 서버: code를 사용자 토큰으로 바꾼다 → `GET /user`의 id가 연결한 GitHub 계정과 같은지 본다 → `GET /user/installations` → 설치마다 `GET /user/installations/{installation_id}/repositories`([Installations](https://docs.github.com/en/rest/apps/installations)) → 목록을 읽은 토큰을 서버 메모리에 쥔다(아래 "쥔 토큰". 목록을 읽지 못해 실패로 돌리면 쥐지 않고 바로 폐기한다).
5. 200과 목록. code는 한 번만 쓸 수 있어 쪽을 나누지 않고 한 번에 모두 준다(`nextPage`는 늘 null). 설치한 곳이 없으면 빈 목록이다(화면은 1번의 설치 주소로 안내한다).

- 한 요청이 오래 붙잡히지 않게 끊는다: 설치는 앞에서 20곳까지, 설치마다 저장소 500개(5쪽)까지, 모두 합쳐 1000개까지, 목록 읽기를 시작한 지 20초까지(20초가 지나면 다음 GitHub 호출을 하지 않는다. 하고 있던 호출은 끝나기를 기다리므로 응답은 호출 하나의 시간 제한만큼 더 걸릴 수 있다). 어느 하나에 걸리면 그때까지 모은 것을 200으로 주고 `truncated`를 true로 싣는다. 502로 하지 않는 까닭: code가 1회용이라 실패로 돌리면 사용자가 다시 인가해야 한다. 화면은 `truncated`면 "일부만 가져왔다"고 알리고 목록에 없는 저장소는 직접 입력하게 한다.
- 정지되거나 지워진 설치(그 설치의 저장소 호출이 403·404)는 건너뛰고 나머지를 준다. 이때는 `truncated`가 아니다. 인증 실패(401)와 GitHub 한도는 전체 실패다(502, 429).

- 토큰은 DB에 저장하지 않는다. 다시 가져오려면 2번부터 다시 한다. GitHub 쪽 설치와 승인은 사용자가 GitHub Settings > Applications에서 지운다.
- 저장소를 더 고르거나 빼는 것도 GitHub의 설치 설정에서 한다. 사용자가 GitHub App에 내어 주지 않은 저장소는 이 목록에 오지 않는다.

#### 설치 화면에서 돌아온 code

2026-11-10 사용자 결정(#84): GitHub App에 "Request user authorization (OAuth) during installation"을 켜 두었으므로, 사용자가 설치 화면(`https://github.com/apps/<앱 이름>/installations/new`)을 마치면 GitHub가 곧바로 인가를 시작하고 콜백 주소로 `code`를 돌려준다("GitHub will start the web application flow immediately after a user installs your app", "GitHub will redirect the user to the first callback URL in your app settings, and provide a `code` query parameter", [Generating a user access token for a GitHub App](https://docs.github.com/en/apps/creating-github-apps/authenticating-with-a-github-app/generating-a-user-access-token-for-a-github-app)). 이 code로 바로 가져오면 사용자가 인가를 한 번 더 거치지 않는다.

- 이 인가는 우리가 연 인가 요청(`login/oauth/authorize`)이 아니라 GitHub가 시작한다. 그래서 `code_challenge`를 실을 수 없고 PKCE가 없다. `codeVerifier`는 선택 칸이다: 없으면 서버가 토큰 교환에 `code_verifier`를 넣지 않고, 있으면 지금처럼 넣는다. 형식 검사(43~128자)는 값이 있을 때만 한다. GitHub 문서에서 `code_verifier`는 필수가 아니다("Strongly recommended", 인가 요청에 `code_challenge`를 보냈을 때만 필요하다. 같은 문서).
- `redirectUri`는 그대로 필수다. GitHub가 돌려보낸 콜백 주소(앱 설정의 첫 번째 Callback URL)를 보내고 `GITHUB_APP_REDIRECT_URIS`에 있어야 한다. 교환의 `redirect_uri`는 문서에서 선택 칸이고, 설치에서 시작한 인가의 code와 맞지 않을 때 GitHub가 어떻게 답하는지는 확인하지 못했다(거절하면 400 `GITHUB_CODE_INVALID`다).
- 나머지는 같다: 인가한 계정이 연결한 계정과 다르면 409 `GITHUB_ACCOUNT_MISMATCH`, 목록을 읽은 토큰을 쥐고, 돌려준 저장소를 기록한다.
- 위험과 막는 법: PKCE가 없으면 code를 가로챈 쪽이나 남이 자기 code를 끼워 넣는 요청(로그인 CSRF)을 `code_verifier`로 걸러 낼 수 없다.
    * 웹은 `state`로 자기가 시작한 설치인지 확인해야 한다. 설치 주소에 `state`를 실을 수 있다("you can include a `state` query parameter in the installation URL to preserve the state of the application page", 예: `https://github.com/apps/<app name>/installations/new?state=AB12t`, [Sharing your GitHub App](https://docs.github.com/en/apps/sharing-github-apps/sharing-your-github-app)). 웹은 무작위 `state`를 만들어 두고 콜백의 `state`가 같을 때만 code를 서버에 보낸다. 같지 않거나 없으면 버리고 2번의 PKCE 인가로 다시 받는다.
    * 다만 그 `state`가 설치 뒤 인가를 거친 콜백에 그대로 실려 오는지는 문서에 직접 문장이 없다(문서는 "return people back to that state after they install, authenticate, or accept updates"라고만 적는다). 실제 GitHub App으로 확인해야 하고, 실려 오지 않으면 이 경로는 쓰지 말고 지금처럼 PKCE 인가로 다시 받는다.
    * 서버는 code의 계정이 로그인한 사용자가 연결한 GitHub 계정과 다르면 409로 거절한다. 남의 GitHub 계정의 code를 끼워 넣어도 목록이 나가거나 토큰이 쥐어지지 않는다. 같은 GitHub 계정의 code를 끼워 넣는 경우는 서버가 가를 수 없다(결과는 본인 저장소 목록이다).
    * `codeVerifier`를 빼도 되는 것은 이 경로뿐이다. GitHub 연결(`POST /v1/social-links/github`)과 로그인은 그대로 PKCE가 필수다.
- 콜백에는 `installation_id`·`setup_action`도 함께 올 수 있다. 서버는 받지 않는다. `installation_id`는 꾸며 보낼 수 있는 값이라("Bad actors can hit this URL with a spoofed `installation_id`", [About the setup URL](https://docs.github.com/en/apps/creating-github-apps/registering-a-github-app/about-the-setup-url)) 서버는 늘 사용자 토큰으로 설치 목록을 다시 읽는다.

#### 쥔 토큰

2026-11-10 사용자 결정(#84): 가져오기(POST)가 받은 GitHub App 사용자 토큰을 요청 안에서 바로 폐기하지 않고, 기여 수를 셀 수 있게 잠깐 쥔다. #77에서는 요청 안에서 폐기했다. 쥔 토큰은 비공개·조직 저장소를 세게 해 주고, 공개 저장소도 서버가 나눠 쓰는 한도 대신 그 사용자 자신의 GitHub 한도로 세게 해 준다.

- 서버 메모리에만 둔다. DB와 로그에 넣지 않는다. 사용자마다 하나다.
- 쥐는 시간은 가져온 때부터 최대 10분이다. 그동안 기여 수 세기가 여러 번 쓴다. 비공개 저장소를 하나 센 뒤 더 골라도 다시 인가받지 않게 하려는 것이다(세고 나서 폐기하지 않는다). 세기 요청은 시작할 때 한 번만 쥔 토큰을 찾고 기한도 그때 한 번만 본다. 그때 기한 안이면 그 요청이 끝날 때까지 쓰므로(요청 하나는 20초 남짓까지) 10분을 조금 넘겨 쓰일 수 있고, 그 사이 폐기되면 남은 호출은 앱 자격으로 되돌아간다. 10분이 지난 토큰은 새 요청에 쓰지 않고, 10초마다 도는 점검이 GitHub에 폐기를 요청한다(`DELETE /applications/{client_id}/token`, [OAuth authorizations](https://docs.github.com/en/rest/apps/oauth-applications). 승인은 지우지 않아 다음 인가는 바로 된다).
- 그 전에 폐기하는 때: 같은 사용자가 새로 가져왔을 때(옛 것), GitHub 연결을 끊을 때(`DELETE /v1/social-links/github`), 탈퇴할 때(`DELETE /v1/users/me`), 연결한 GitHub 계정이 달라졌을 때(아래), 서버가 정상으로 내려갈 때.
- 가져오기가 GitHub에서 목록을 읽는 사이 연결을 끊었거나 다른 계정으로 바꿨으면, 가져오기는 방금 쥔 토큰을 폐기하고 404 `SOCIAL_LINK_NOT_CONNECTED`로 끝난다(목록도 기록도 주지 않는다). 끊은 뒤에 토큰이 남지 않게 하려는 것이다.
- 서버가 내려갈 때는 쥔 토큰의 폐기 요청을 동시에 보내고 모두 합쳐 5초까지만 기다린다. 그 안에 끝나지 못한 것은 포기하고 만료(8시간)에 맡긴다. 종료를 그 이상 붙잡지 않는다.
- 쥔 토큰은 가져온 때 연결돼 있던 GitHub 계정의 것으로만 쓴다. 쥔 토큰의 계정이 지금 연결한 계정과 다르면 세기가 쓰지 않고 폐기한다(연결을 끊을 때 이미 폐기하므로 안전망이다).
- 폐기 요청이 실패해도 다시 시도하지 않는다(상태 코드만 로그에 남는다). 서버가 죽어서 내려가면 폐기하지 못한다. 어느 쪽이든 GitHub App 사용자 토큰은 8시간 뒤 만료된다.
- 서버를 다시 띄우면 쥔 토큰은 없다. 인스턴스가 여럿이면 가져오기를 받은 인스턴스만 쥐고 있어 다른 인스턴스로 간 세기는 토큰이 없는 것으로 본다(지금은 하나다).
- 이 토큰으로 서버가 하는 일은 기여자 목록과 이슈·PR 검색의 개수 읽기뿐이다. 앱에 Contents 권한이 없어 코드는 읽지 못한다. Issues·Pull requests 읽기 권한으로 이슈·PR의 내용도 읽을 수 있지만 서버는 `total_count`만 읽고 본문은 읽지도 남기지도 않는다.

#### GitHub 기여 수: POST /v1/social-links/github/contributions

2026-11-10 사용자 결정(#84): 프로젝트의 GitHub 저장소마다 내가 한 커밋 수·이슈 수·PR 수를 서버가 GitHub에서 받아 돌려주고 기록한다. 저장소 전체의 수가 아니라 연결한 GitHub 계정의 수다. 프로젝트를 저장하면 기록한 숫자가 저장소에 붙는다([프로젝트 API](project.md) "기여 수"). 클라이언트가 숫자를 보내는 경로는 없다.

```json
{"fullNames": ["doyun/moa-ios", "some-org/team-app", "doyun/typo"]}
```

```json
{"items": [
  {"fullName": "doyun/moa-ios", "commitCount": 214, "issueCount": 12, "pullRequestCount": 31, "importRequired": false},
  {"fullName": "some-org/team-app", "commitCount": 40, "issueCount": null, "pullRequestCount": 7, "importRequired": false},
  {"fullName": "doyun/typo", "commitCount": null, "issueCount": null, "pullRequestCount": null, "importRequired": true}
]}
```

| 칸 | 뜻 |
| --- | --- |
| `fullNames` | 셀 저장소의 `소유자/저장소`. 1개부터 10개(프로젝트 하나의 저장소 상한)까지, 모양은 프로젝트 본문의 `fullName`과 같다. 같은 저장소를 두 번 넣으면(대소문자 무시) 한 번만 센다 |
| `items[].fullName` | 보낸 그대로(보낸 순서) |
| `items[].commitCount` | 그 저장소의 기여자 목록에서 연결한 계정의 커밋 수. 목록에 없으면 0, 빈 저장소도 0. 얻지 못하면 null |
| `items[].issueCount`·`pullRequestCount` | 그 저장소에서 연결한 계정이 작성한 이슈 수·PR 수(열린 것과 닫힌 것 모두). 얻지 못하면 null |
| `items[].importRequired` | 쥔 토큰으로도(없으면 건너뛴다) OAuth 앱 자격으로도 보이지 않는 저장소면 true이고 숫자 셋은 null이다. 가져오기(`POST …/repositories`)를 하고 10분 안에 세면 된다(그 10분 동안은 여러 번 셀 수 있다). 없는 저장소, GitHub App에 내어 주지 않은 저장소, 넘겼거나 이름을 바꾼 저장소의 옛 이름도 true로 온다(서버는 비공개와 없음을 가를 수 없다). 다만 쥔 토큰이 한도나 403으로 막혀 앱 자격으로 넘어간 저장소는 앱 자격에 보이지 않아도 false다(비공개 저장소일 수 있어 다시 가져오라고 하지 않는다). 이때는 커밋 수만 null이고, 이슈·PR 수는 쥔 토큰의 검색으로 올 수 있다 |

- `importRequired`는 보낸 저장소의 순서에 따라 달라질 수 있다: 앞 저장소에서 쥔 토큰이 한도나 403으로 막히면 뒤 저장소는 그 토큰으로 부르지 않으므로, 뒤에 있는 비공개 저장소는 false에 커밋 수 null로 온다(막히지 않았다면 세어졌을 저장소다. 잠시 뒤 다시 세면 된다).
- 서버는 세기에서 리디렉션을 따라가지 않는다. 넘겼거나 이름을 바꾼 저장소의 옛 이름(GitHub가 301로 새 주소에 잇는다)은 없는 저장소로 본다. 새 이름으로 넣어야 한다([프로젝트 API](project.md) "저장소의 역할"의 한계).
- 숫자를 얻지 못한 칸은 null이고 전체는 200이다. null이 되는 때: 그 저장소를 볼 수 없다(`importRequired`), GitHub가 그 호출에 실패나 한도로 답했다, 기여자 목록이 3쪽(300명) 안에 끝나지 않았다, 검색 응답의 `incomplete_results`가 true였다(GitHub가 시간 안에 다 세지 못해 `total_count`가 실제보다 작을 수 있다), 서버 전체 예산이 다 찼다(아래), 저장소를 세기 시작한 지 20초가 지났다(1번의 사용자 조회에 걸린 시간은 이 20초에 들지 않고 따로다. 그래서 응답은 사용자 조회 시간과 하고 있던 호출 하나의 시간 제한만큼 더 걸릴 수 있다). 한 요청에서 한 자격이 한도에 걸리거나 403을 받은 종류(기여자 목록, 검색)는 그 요청의 남은 저장소에서 그 자격으로 더 부르지 않는다(403은 한도 헤더가 없어도 그렇다. 권한이 모자라거나 GitHub가 막은 것이라 다시 불러도 같다). 앱 자격이 그렇게 막히면 그 칸은 null이다.
- 숫자를 하나라도 얻은 저장소는 서버가 (사용자, 저장소 이름의 해시, 센 시각, 숫자 셋, 그 저장소의 소유 계정이 연결한 계정인지)로 7일 동안 기록한다. 소유 계정인지는 저장소가 보였고 `fullName`의 소유자 부분이 연결한 계정의 지금 이름과 같은지로 정하고(응답에는 싣지 않는다), 프로젝트를 저장할 때 역할을 정하는 데 쓴다([프로젝트 API](project.md) "저장소의 역할"). 다시 세면 얻은 칸만 새 숫자로 바꾸고 센 시각을 새로 한다. 얻지 못한 칸(null)은 앞서 기록한 숫자를 덮지 않는다(응답에는 그 칸이 null로 나가지만 기록에는 앞의 숫자가 남아 저장할 때 붙는다). 다만 앞선 기록이 7일을 지났으면(아직 지워지지 않았을 뿐이다) 그 숫자는 버리고 얻지 못한 칸을 null로 둔다. 옛 숫자의 수명이 새 시각으로 늘어나지 않게 하려는 것이다. 셋 다 얻지 못한 저장소는 기록을 건드리지 않는다(앞서 센 기록과 시각이 그대로 남는다). 기록하지 못해도(DB 오류) 숫자는 200으로 돌려주고, 그때는 저장해도 붙지 않는다.
- 서버가 하는 일(저장소마다 차례로, 동시에 부르지 않는다):
    1. 저장한 GitHub 사용자 id로 지금 사용자 이름을 찾는다(`GET /user/{account_id}`, 공개 목록과 같다. 요청마다 한 번).
    2. 커밋 수: `GET /repos/{owner}/{repo}/contributors?per_page=100&page=`를 넘기며 `id`가 연결한 계정인 항목의 `contributions`를 읽는다([Repositories](https://docs.github.com/en/rest/repos/repos#list-repository-contributors): "sorts them by the number of commits per contributor in descending order"). 3쪽(300명)까지 본다. 커밋이 많은 순서라 그 안에 없으면 수를 모르는 것으로 둔다(null). 요청 하나가 앱 자격의 한도를 너무 많이 쓰지 않게 하려는 것이다(GitHub가 계정으로 이어 주는 것은 앞 500개 작성자 이메일까지다). 권한은 Metadata 읽기다([Permissions required for GitHub Apps](https://docs.github.com/en/rest/authentication/permissions-required-for-github-apps) "Repository permissions for Metadata"). Contents 권한이 필요한 커밋 목록(`GET /repos/{owner}/{repo}/commits`)은 쓰지 않는다.
    3. 이슈 수·PR 수: `GET /search/issues?q=repo:{소유자/저장소} author:{사용자 이름} is:issue&per_page=1`과 `is:pull-request`를 따로 불러 `total_count`만 읽는다([Search](https://docs.github.com/en/rest/search/search#search-issues-and-pull-requests)). 따로 부르는 까닭: GitHub App 사용자 토큰은 "Requests that don't include the is:issue or is:pull-request qualifier will receive an HTTP 422 Unprocessable Entity response", "you can't retrieve a combination of issues and pull requests in a single query". 볼 수 없는 저장소를 `repo:`에 넣으면 422 "Validation Failed"가 와서 null이 된다.
- 인증 순서(2026-11-10 사용자 결정: 서버가 나눠 쓰는 한도 대신 되도록 그 사용자 자신의 GitHub 한도를 쓴다):
    * 쥔 토큰이 있으면(같은 계정, 기한 안) 공개 저장소를 포함한 모든 저장소의 2번과 3번을 그 토큰으로 먼저 부른다.
    * 그 토큰으로 얻을 수 없으면 그 저장소(그 칸)만 공개 목록(GET)과 같은 OAuth 앱 자격(client id·client secret의 Basic 인증)으로 다시 부른다. 얻을 수 없는 때: 보이지 않는다(404·422), 인증이 거절됐다(401·403), 그 사용자의 한도에 걸렸다. 5xx와 시간 초과는 다시 부르지 않고 null이다.
    * 쥔 토큰이 없으면 앱 자격으로만 센다. GitHub App을 설치하지 않아도 공개 저장소는 센다.
    * 앱 자격으로도 기여자 목록이 404면 `importRequired`다.
    * 응답은 어느 자격으로 셌는지 알리지 않는다. 서버 로그에 요청마다 사용자 토큰으로 센 저장소 수, 앱 자격으로 센 저장소 수, 앱 자격으로 되돌아간 횟수만 남는다(되돌아가기로 이어진 404·422·403 응답 하나하나는 debug다).
    * GitHub App 사용자 토큰으로 앱을 설치하지 않은 공개 저장소를 읽을 수 있는지는 실제 GitHub에서 확인하기 전이다. 안 되면 앱 자격으로 되돌아가므로 결과는 같고, 그 저장소마다 호출이 한 번(검색은 두 번) 더 든다.
- 한계는 [프로젝트 API](project.md) "기여 수"에 있다: 기본 브랜치의 커밋만, 이메일이 GitHub 계정에 연결되지 않은 커밋은 빠짐, 센 시점의 값.

GitHub 한도(2026-11-10, docs.github.com)와 서버가 막는 것:

- 검색: "For authenticated requests, you can make up to 30 requests per minute for all search endpoints except for the Search code endpoint", 인증 없는 요청은 분당 10번([Search](https://docs.github.com/en/rest/search/search#rate-limit)). 기여자 목록과 사용자 조회는 일반 한도다: OAuth 앱 자격은 앱마다 시간당 5000번, GitHub App 사용자 토큰은 그 사용자의 한도([Rate limits for the REST API](https://docs.github.com/en/rest/using-the-rest-api/rate-limits-for-the-rest-api)).
- 요청 하나의 GitHub 호출은 사용자 조회 1번(앱 자격), 저장소마다 기여자 목록 1~3번과 검색 2번이다(사용자 토큰으로 얻지 못해 앱 자격으로 되돌아가면 그만큼 더). 앱 자격으로만 세면 저장소 10개에 일반 호출이 31번까지, 검색이 20번이다.
- OAuth 앱 자격의 한도는 이 서버의 모든 사용자가 나눠 쓴다. 그래서 세기가 앱 자격으로 보내는 호출에 서버 전체 예산을 둔다. 검색은 최근 1분에 30번, 일반 호출(사용자 조회와 기여자 목록)은 최근 1시간에 1500번이다(시간당 5000번의 30%. 나머지는 공개 저장소 목록이 쓴다). 넘는 칸은 GitHub를 부르지 않고 null로 두고, 사용자 조회에서 넘으면 429 `GITHUB_RATE_LIMITED`다. 화면은 잠시 뒤 다시 세게 한다. 서버 메모리에 세므로 인스턴스가 여럿이면 인스턴스마다 따로 센다. 사용자 토큰으로 보내는 호출은 이 예산에 세지 않는다.
- 쥔 토큰의 호출은 그 사용자의 한도(검색은 분당 30번)다. 서버는 따로 세지 않는다. 1분 안에 저장소를 여럿 거듭 세어 넘으면 GitHub가 한도로 답하고, 그 요청의 남은 검색은 앱 자격(위 예산 안)으로 간다.
- 사용자마다의 횟수 제한: 세기는 한 사용자가 10분에 5번까지다(429 `GITHUB_CONTRIBUTIONS_RATE_LIMITED`). 요청 하나가 GitHub를 많이 불러 저장소 목록·가져오기(10분에 30번)와 따로, 더 적게 센다. 연결·프로필 확인을 지난 호출을 성공·실패 가리지 않고 세고, 서버 메모리에 센다.
- 확인하지 못한 것(실제 GitHub를 부르지 않았다. 가짜 서버로만 확인): OAuth 앱 자격(Basic)의 검색이 "인증한 요청"(분당 30번)으로 세어지는지, 검색에 필요한 GitHub App 권한(문서는 "have access to the repositories in your search queries"라고만 적고 권한 표에 `GET /search/issues`가 없다. 비공개 저장소의 이슈·PR 검색에 Issues·Pull requests 읽기가 쓰인다고 보고 권한을 더했다), GitHub App 사용자 토큰으로 앱을 설치하지 않은 공개 저장소를 읽을 수 있는지(안 되면 앱 자격으로 되돌아간다), 기여자 목록이 기본 브랜치 기준이라는 문장. 권한이 모자라 검색이 실패하면 그 칸만 null이다.

| 상태·`code` | 언제 | 화면 |
| --- | --- | --- |
| 400 | `fullNames`가 없거나 비었거나 10개를 넘음, 모양이 틀린 이름(`detail`에 `fullNames[0]`) | |
| 404 `PROFILE_NOT_FOUND`·`SOCIAL_LINK_NOT_CONNECTED` | 프로필이 없다, GitHub가 연결돼 있지 않다 | 연결하고 세기 |
| 404 `GITHUB_ACCOUNT_NOT_FOUND` | 연결한 GitHub 계정이 없어졌다(사용자 조회가 404) | 다시 연결 |
| 429 `GITHUB_CONTRIBUTIONS_RATE_LIMITED` | 한 사용자가 세기를 10분에 5번 넘게 불렀다(목록·가져오기와 따로 센다). GitHub를 부르지 않는다. `detail`은 "GitHub 기여 수를 너무 자주 세었습니다. 잠시 뒤 다시 시도해 주세요" | 잠시 뒤 다시 |
| 429 `GITHUB_RATE_LIMITED` | 사용자 조회가 GitHub 한도나 서버의 앱 자격 예산에 걸렸다(저장소마다의 한도는 그 칸만 null이다) | 잠시 뒤 다시 |
| 502 | 사용자 조회에서 GitHub가 응답하지 않거나 그 밖의 오류 | 잠시 뒤 다시 |
| 503 `PROVIDER_DISABLED` | GitHub 연결 설정이 비어 있다(GitHub App 설정만 비어 있으면 세기는 되고 비공개 저장소가 `importRequired`다) | 버튼을 숨긴다 |

#### 오류

저장소 목록(GET)·가져오기(POST)의 오류다.

| 상태·`code` | 언제 | 화면 |
| --- | --- | --- |
| 400 | GET의 `page`가 1보다 작거나 숫자가 아님, POST 본문 형식이 틀림(`codeVerifier`는 없어도 되고 있으면 43~128자), `redirectUri`가 허용 목록에 없음 | |
| 400 `GITHUB_CODE_INVALID` | POST: GitHub가 code를 거절(`bad_verification_code`·`redirect_uri_mismatch`·`invalid_grant`) | 인가를 다시 받는다 |
| 404 `PROFILE_NOT_FOUND` | 프로필이 없다 | |
| 404 `SOCIAL_LINK_NOT_CONNECTED` | GitHub가 연결돼 있지 않다. POST: 목록을 읽는 사이 연결을 끊었거나 다른 계정으로 바꿨다 | 연결하고 가져오기 |
| 404 `GITHUB_ACCOUNT_NOT_FOUND` | GET: 연결한 GitHub 계정이 없어졌다(GitHub 404) | 다시 연결 |
| 409 `GITHUB_ACCOUNT_MISMATCH` | POST: 인가한 GitHub 계정이 연결한 계정과 다르다 | 연결한 계정으로 다시 인가 |
| 429 `GITHUB_REPOSITORIES_RATE_LIMITED` | 한 사용자가 GET·POST를 합쳐 10분에 30번 넘게 불렀다(기여 수 세기는 따로 센다). GitHub를 부르지 않는다 | 잠시 뒤 다시 |
| 429 `GITHUB_RATE_LIMITED` | GitHub 호출 한도(GitHub 403·429이고 `x-ratelimit-remaining`이 0이거나 `retry-after`가 있다) | 잠시 뒤 다시 |
| 502 | GitHub가 응답하지 않음, 5xx, client secret이 틀린 설정 오류 | 잠시 뒤 다시 |
| 503 `PROVIDER_DISABLED` | GET: GitHub 연결 설정이 비어 있다. POST: GitHub App 설정(`GITHUB_APP_CLIENT_ID`·`GITHUB_APP_CLIENT_SECRET`·`GITHUB_APP_REDIRECT_URIS`)이 비어 있다 | 그 버튼을 숨긴다 |

- 사용자마다의 횟수 제한(10분에 30번, 목록·가져오기 합쳐)은 한 사용자의 반복 호출이 앱 전체의 GitHub 한도를 태우지 않게 하려는 것이다. 서버 메모리에 세고 연결·프로필 확인을 지난 호출을 성공·실패 가리지 않고 센다. 서버를 다시 띄우면 비워지고 인스턴스가 여럿이면 인스턴스마다 따로 센다.

#### GitHub App 만들기

GitHub 연결의 OAuth 앱과 따로 만든다(GitHub Settings > Developer settings > GitHub Apps > New GitHub App).

1. 이름(설치 주소 `github.com/apps/<이름>`에 쓰인다), Homepage URL.
2. Callback URL: 앱·웹이 인가에 쓰는 주소(`GITHUB_APP_REDIRECT_URIS`와 같은 값).
3. "Request user authorization (OAuth) during installation" 켜기. Webhook은 끈다(Active 해제).
4. Permissions: Repository permissions의 Metadata·Issues·Pull requests를 Read-only로. 다른 권한은 고르지 않는다(Contents를 고르지 않아야 코드를 읽지 못한다). Issues·Pull requests는 기여 수 세기(#84)에 쓴다. 권한을 더하면 이미 설치한 사용자·조직은 GitHub에서 새 권한을 승인해야 그 설치에 적용된다.
5. Where can this GitHub App be installed: Any account(다른 사용자와 조직이 설치할 수 있어야 한다).
6. 만든 뒤 Client ID와 새로 만든 Client secret을 서버 환경의 `GITHUB_APP_CLIENT_ID`·`GITHUB_APP_CLIENT_SECRET`에 넣는다. 앱·웹은 Client ID와 앱 이름을 빌드 설정으로 가진다.

## 핸들

핸들은 프로필 주소에 쓰인다: API `/v1/profiles/{핸들}`, 웹 페이지 `/users/{핸들}`(조직 웹 페이지 `/organizations/{id}`와 나뉘어 서로 겹치지 않는다). 만들 때와 바꿀 때 같은 규칙을 쓴다.

- 형식: 영문 소문자 `a`~`z`, 숫자, 마침표 `.`, 밑줄 `_`로 3~20자. 마침표는 처음과 끝에 두거나 이어 쓸 수 없다. 예: `doyun`, `jihoo.p`, `harin_j`.
- 대소문자를 가리지 않는다. 서버가 소문자로 바꿔 확인하고 저장한다(`Doyun`을 보내면 `doyun`).
- 핸들 값에는 `@`를 넣지 않는다(2026-11-09 사용자 결정). 화면에서 사람을 인용하거나 태그할 때만 앞에 `@`를 붙여 보인다. 요청 본문과 주소에는 `@` 없이 쓰고, `@doyun`은 형식 오류(`HANDLE_INVALID`)다.
- 예약어는 쓸 수 없다(아래 목록).
- 다른 사람이 지금 쓰는 핸들은 쓸 수 없다.
- 명함·교환·QR 주소는 핸들이 아니라 고유 id라 핸들을 바꿔도 깨지지 않는다(시안 노트).

| 상태 | code | 언제 |
| --- | --- | --- |
| 400 | `GITHUB_CODE_INVALID` | 저장소 가져오기: GitHub가 인가 code를 거절 |
| 400 | `HANDLE_INVALID` | 형식이 틀림(빈 값·null 포함) |
| 400 | `HANDLE_RESERVED` | 예약어 |
| 409 | `HANDLE_TAKEN` | 사용 중 |

### 예약어

목록은 `HandleRules.RESERVED` 한 곳에 있고 아래와 같다. 완전히 같은 핸들만 막는다(`dearby`는 막지만 `dearby_kr`은 막지 않는다).

| 묶음 | 예약어 |
| --- | --- |
| 운영자·공식 계정으로 보일 이름 | `dearby` `wid` `official` `staff` `admin` `administrator` `root` `system` `operator` `moderator` `support` `help` |
| 값이 비었을 때 화면에 찍히는 글자와 헷갈릴 이름 | `null` `undefined` |
| API에서 핸들 자리에 오는 다른 경로 조각 | `me` `handle` |

- `me`·`handle`: 문자 그대로의 경로(`/v1/profiles/me`, `/v1/profiles/handle/{handle}`)가 먼저 맞아 겹치지는 않지만 실제 핸들과 헷갈리지 않게 막는다. `me`는 3자보다 짧아 형식 검사에서 먼저 걸린다(`HANDLE_INVALID`).
- 웹 주소가 `/users/{핸들}`로 나뉘어(2026-11-09 사용자 결정) 웹 최상위 경로와 겹칠까 봐 넣었던 이름(`settings` `login` `api` `home` `favicon.ico` 등)은 2026-11-09에 목록에서 뺐다(fixabley/dearby-server#17). 그 이름들은 이제 핸들로 쓸 수 있다.
- 예약어를 늘려도 이미 그 핸들을 쓰는 사람은 그대로 두고 새로 정할 때만 막는다.

### 사용 가능 확인: GET /v1/profiles/handle/{handle}

만들기 화면과 핸들 바꾸기 시트(㉗-c2)가 입력하는 동안 부른다. 입력한 핸들을 경로 조각으로 인코딩해 넣는다(`/v1/profiles/handle/jihoo.p`).

```json
{"available": true, "reason": null}
```

```json
{"available": false, "reason": "HANDLE_TAKEN"}
```

- `reason`은 `HANDLE_INVALID`·`HANDLE_RESERVED`·`HANDLE_TAKEN` 중 하나로, 저장할 때 오류 응답의 `code`와 같은 값이다. 앱은 쓸 수 있으면 초록 체크, 아니면 `reason`에 맞는 빨강 안내를 보인다.
- 내 지금 핸들은 `available: true`다.
- 프로필이 없어도 부를 수 있다.
- 빈 입력은 이 경로에 닿지 않아 404다. `/`·`%`·`;`가 든 입력도 `{available, reason}` 대신 400·404가 온다. 앱은 형식(위 규칙)을 먼저 확인해 틀리면 부르지 않고 형식 오류로 보인다. `@`·공백·한글이 든 입력은 인코딩해 보내면 `HANDLE_INVALID`로 온다.
- 확인한 뒤 저장하기 전에 다른 사람이 가져가면 저장이 409 `HANDLE_TAKEN`이다.

### 핸들 바꾸기: PATCH /v1/profiles/me의 handle

- 지금 핸들과 같으면(대소문자만 다른 경우 포함) 핸들은 그대로다.
- 바꾸면 옛 핸들은 바로 풀린다(2026-11-09 사용자 결정, 옛 핸들 기록은 두지 않는다): 누구나 그 핸들로 만들거나 바꿀 수 있고, 옛 핸들로 찾으면 404다. 웹의 옛 핸들 주소도 이어 주지 않는다.
- 바꾸는 횟수에는 제한이 없다.

## 다른 사람 프로필: GET /v1/profiles/{handle}

공개용 프로필(위 "공개용 프로필", #33)을 준다.

```json
{"handle": "harin_j", "name": "정하린", "job": null, "bio": null, "socialLinks": [{"type": "github", "username": "harin", "url": null}], "links": [{"url": "https://harin.design", "title": "포트폴리오"}], "contacts": [{"type": "instagram", "value": "harin.design", "externalId": null, "verified": null}, {"type": "discord", "value": "harin", "externalId": "80351110224678912", "verified": null}], "imageUrl": null, "employmentStatus": "EMPLOYED", "currentJobs": [{"organization": {"id": "1c2d…", "name": "토스", "logoUrl": null, "brandColor": null, "initial": "토", "ancestors": [], "verified": false}, "job": {"id": "a4b1…", "name": "프로덕트 디자인", "ancestors": [{"id": "a4b0…", "name": "디자인"}]}, "rank": null}], "desiredJobs": [], "jobSeeking": false}
```

- 핸들·이름·사진(`imageUrl`, 없으면 null)은 늘 싣는다. 직업·소개는 주인이 공개로 켰을 때만 싣고 아니면 지금 상태 · 소개는 null, 현직업 · 희망 직무는 빈 배열, `jobSeeking`은 `false`다(비어 있는 것과 구분하지 않는다). `job`은 늘 null이다.
- `socialLinks`·`links`·`contacts`는 공개로 켠 항목만 싣는다(늘 배열, 순서는 내 프로필과 같다). 항목에 `public`은 싣지 않는다. 연락처의 `externalId`(디스코드 사용자 id)는 디스코드를 공개로 켰을 때만 그 항목과 함께 실린다(위 "디스코드"). 연락처의 `verified`는 내 프로필과 같다(이메일·전화만 true·false, #163·#164).
- 공개로 켠 이메일·전화번호는 비로그인에게도 보인다. 웹 페이지(`/users/{핸들}`)는 검색 색인에서 뺀다(noindex, fixabley/dearby-web#24, 2026-11-09 사용자 결정). 로그인 없이 이 API나 페이지를 직접 여는 수집은 막지 않는다.
- 가입일과 실명(`realName`)은 싣지 않는다. 그 밖의 항목은 명함으로 건넨다([명함 API](card.md)).
- 로그인한 사람이 이 프로필의 주인에게서 받은(거두지 않은) 명함이 있으면 같은 칸에 그 명함의 항목을 합치고 뒤에 `realName`·`participatingActivities`·`pastActivities`·`projects`를 더한 응답을 준다([명함 건네기 API](card-exchange.md) "명함을 받은 사람이 보는 프로필", V52). 그 밖의 사람(토큰 없는 요청, 명함을 받지 않은 사람, 거둔 뒤, 본인)의 응답은 위 모양 그대로이고 바뀌지 않았다. 응답이 토큰에 따라 달라 `Vary: Authorization`이 붙는다.
- 대소문자를 가리지 않는다. 응답의 `handle`은 늘 그 사람의 지금 핸들(소문자)이다.
- 404 `PROFILE_NOT_FOUND`: 그 핸들의 프로필이 없을 때다. 프로필을 만들지 않은 사용자는 핸들이 없으니 찾을 수 없다. 탈퇴한 사용자, 바꾸기 전의 옛 핸들도 404다.
- 토큰 없이 부를 수 있다(2026-11-09 사용자 결정, fixabley/dearby-server#18). 비로그인이어도 서로 명함을 교환하지 않은 상태에서 보는 이 공개용 프로필이 나온다. 잘못됐거나 만료된 Bearer를 붙이면 401이다([로그인 API](auth.md) "인증과 인가"와 같다).

## 저장

`V4__profile.sql`이 만들고 `V7__profile_cleanup.sql`이 옛 핸들 기록(`handle_history`)과 소개 링크(`bio_link`)를 지우고 `profile_links`를 만들었다. `V9__profile_social_link_username.sql`은 `profile_social_links`를 사용자 이름 모양으로 다시 만들었다(그 전의 GITHUB·INSTAGRAM 주소 행은 옮길 수 없어 지워졌다). `V10__profile_visibility.sql`은 공개 여부 칸을 더했다. `V12__profile_contacts.sql`은 연락처(`profile_contacts`)를 만들었고 `V21__profile_contact_line_whatsapp.sql`은 종류 check에 `LINE`·`WHATSAPP`을 더했다(#89). `V14__soft_delete.sql`은 `profiles.deleted_at`을 더했다(#22). `V15__profile_social_link_threads.sql`·`V16__profile_social_link_tiktok_facebook_x.sql`은 소셜 링크 종류 check에 `THREADS`(#57), `TIKTOK`(#61)·`FACEBOOK`(#63)·`X`(#64)를 더했다. `V24__upload_attach.sql`은 `profiles.image_key`를 더했다(#130, 기존 프로필은 null). `V29__contact_verification.sql`은 `profile_contacts.is_verified`(기존 행 false, EMAIL·PHONE 행만 true일 수 있다)와 연락처 인증 기록(`contact_verifications`, [휴대폰 인증 API](phone-verification.md) "저장")을 더했다(#163·#164). `V28__job_normalization.sql`은 `profiles.employment_status`, 현직업(`profile_current_jobs`) · 희망 직무(`profile_desired_jobs`) · 조직별 직업(`organization_jobs`)을 만들고 `profiles.job`을 비웠다(#139). `V42__rank_english_company_profile.sql`은 `profile_current_jobs.rank_category_id`를 더했다(#227, 기존 행은 null). `V46__profile_job_seeking.sql`은 `profiles.job_seeking`을 더했다(#233, 기존 행은 `false`, 번호가 V46인 까닭은 버전 44를 Kotlin 마이그레이션 `OrganizationRegionFill`이 쓰기 때문이다). `V50__profile_real_name.sql`은 `profiles.real_name`을 더했다(기존 행은 null, 위 "닉네임과 실명"). 프로필 표들은 profile이 쓴다. 명함 표(`profile_cards` · `profile_card_items`, V51)는 card가 쓰고 [명함 API](card.md) "저장"에 있다. 조직별 직업은 현직업을 저장할 때 profile의 저장소가 만들고, 미확인 조직 합치기 때도 조직 도메인의 포트 `OrganizationJobTransfer`를 profile의 저장소가 구현해 옮긴다(조직은 profile을 모른다). 디스코드 연락처의 사용자 이름은 user의 `user_identities.username`(`V11__identity_username.sql`)을 읽기만 하고 끊은 연결은 읽지 않는다. 탈퇴했는지는 `users.deleted_at`을 읽기만 한다.

| 테이블 | 내용 |
| --- | --- |
| `profiles` | 사용자마다 하나(`user_id` 기본 키, `users` 참조). `handle`은 소문자로 저장하고 unique라 대소문자를 가리지 않는 중복 금지가 된다. `name`(닉네임)·`real_name`(실명, 없으면 null, V50)·`bio`, `employment_status`(지금 상태), `job_seeking`(구직 중, 기본 `false`, #233), `job`(V28이 비운 옛 자유 글, 쓰지 않는다), `job_public`·`bio_public`, `created_at`·`updated_at`, `image_key`(사진의 공개 키, 없으면 null), `deleted_at`(탈퇴 30일 뒤 내용을 파기한 시각. 그때 `name`·`real_name`·`job`·`employment_status`·`bio`·`image_key`는 비우고 `job_seeking`과 공개 여부는 끈다. 저장소의 사진 파일도 같은 하루 작업이 지운다) |
| `organization_jobs` | 조직별 직업: 조직 × 직무 분류의 짝(`id`, `organization_id`, `job_category_id`, 분류 없음은 null). `(organization_id, job_category_id)`는 `nulls not distinct` 유일이라 분류 없음끼리도 하나다. 현직업을 저장할 때 없으면 만든다(`on conflict do nothing`). 고른 사람이 없어진 짝은 남아 있다가 조직 · 분류를 지울 때 cascade로 함께 지워진다 |
| `profile_current_jobs` | `(user_id, position)` 기본 키. `position`은 고른 순서(0부터), `organization_job_id`(no action이라 고른 사람이 있는 조직 · 분류는 지울 수 없다), `rank_category_id`(고른 직급 분류, 없으면 null, no action이라 고른 사람이 있는 직급은 지울 수 없다, V42), `(user_id, organization_job_id)` 유일. 고칠 때 지우고 다시 넣는다. 쓰기 전에 옛 · 새 현직업의 조직 행들을 id 순으로 `for share`로 읽어 합치기(두 조직 행을 id 순으로 `for update`)와 차례를 정한다(그 사이 합쳐져 조직이 없으면 400) |
| `profile_desired_jobs` | `(user_id, position)` 기본 키, `job_category_id`(no action), `(user_id, job_category_id)` 유일. 고칠 때 지우고 다시 넣는다 |
| `profile_social_links` | `(user_id, type)` 기본 키. `type`은 `GITHUB`·`LINKEDIN`·`BEHANCE`·`PINTEREST`·`THREADS`·`TIKTOK`·`FACEBOOK`·`X`·`NOTION`, `username`(100자까지, Notion은 null), `url`(Notion 페이지 주소 500자까지, 다른 종류는 null), `external_id`(연결 종류의 그 서비스 계정 id: GitHub 사용자 id, 입력 종류는 null), `is_public`. 고칠 때 소셜 링크 행을 지우고 다시 넣는다(GITHUB 행은 연결·공개 여부·끊기만 바꾼다) |
| `profile_links` | `(user_id, position)` 기본 키. `position`은 넣은 순서(0부터), `url`, `title`(없으면 null), `is_public`. 고칠 때 지우고 다시 넣는다 |
| `profile_contacts` | `(user_id, type)` 기본 키. `type`은 `EMAIL`·`PHONE`·`INSTAGRAM`·`DISCORD`·`LINE`·`WHATSAPP`, `value`(254자까지, DISCORD는 null), `external_id`(DISCORD 행만: 공개 여부를 정할 때의 디스코드 사용자 id), `is_public`, `is_verified`(EMAIL·PHONE 행만 true일 수 있다, #163·#164). 고칠 때 지우고 다시 넣는다(같은 값의 이메일·전화는 인증 여부를 이어 넣는다). DISCORD 행은 공개 여부만 두고 지금 연결된 디스코드 계정의 id와 같을 때만 따른다. `user_identities`를 참조하지 않아 연결 해제가 이 행을 지우지 않는다 |

- 탈퇴하면(`DELETE /v1/users/me`) 프로필은 지우지 않고 감춘다(#22, [로그인 API](auth.md) "탈퇴"): 공개 프로필·핸들로 하는 신고는 404이고 행은 핸들을 쥔다(다른 사람의 만들기·바꾸기는 409 `HANDLE_TAKEN`, 사용 가능 확인은 `HANDLE_TAKEN`). 탈퇴는 되돌릴 수 없어 다시 보이지 않는다(#71).
- 탈퇴 30일 뒤 하루 한 번 작업이 내용(이름·실명·지금 상태·구직 중·소개·공개 여부, 소셜 링크·링크·연락처·현직업·희망 직무 행)을 지우고 `deleted_at`을 찍는다. 명함도 같은 날 지운다([명함 API](card.md) "저장"). 행은 핸들을 쥔 채 남고, 탈퇴 2년 뒤 계정 행과 함께 지워지면(on delete cascade) 핸들이 풀린다. 옛 핸들 기록 대신 이 행이 탈퇴한 계정의 핸들을 막는다.
- 같은 핸들을 동시에 만들거나 바꾸면 unique 충돌로 하나만 성공하고 나머지는 409 `HANDLE_TAKEN`이다.

## 오류

| 상태 | code | 언제 |
| --- | --- | --- |
| 400 | | 읽을 수 없는 본문(모르는 `employmentStatus`, 불리언이 아닌 `jobSeeking` 포함), 항목 규칙 위반(`detail`에 어느 칸이 왜 틀렸는지, 고치기에서 `name`에 null 포함, 30자를 넘거나 줄바꿈이 든 `realName` 포함), 현직업: 조직 id와 이름을 함께 보내거나 둘 다 뺌 · 없는 조직 · 없는 직무 분류 · 없는 직급 분류 · 같은 현직업(조직 · 직무) 두 번 · 6개 이상 · 무직인데 현직업이 있음 · 조직 이름이 비었거나 100자를 넘음, 희망 직무: 없는 분류 · 정리한 뒤 6개 이상, 모르는 소셜 링크 종류, 같은 종류의 소셜 링크가 둘 이상, `socialLinks`에 github, 사용자 이름이 비었거나 그 서비스 형식에 맞지 않음, Notion 페이지 주소가 비었거나 형식(https, 호스트, `@`, 500자)에 맞지 않음, GitHub 연결·저장소 가져오기의 허용하지 않은 `redirectUri`, 저장소 목록의 틀린 `page`, 모르는 연락처 종류, 같은 종류의 연락처가 둘 이상, `contacts`에 discord, 연락처 값이 비었거나 형식에 맞지 않음(WhatsApp 번호가 0으로 시작하는 것 포함), 연락처 공개 여부의 `public`이 빠짐 |
| 400 | `HANDLE_INVALID` | 핸들 형식이 틀림(고치기에서 `handle`에 null 포함) |
| 400 | `EMAIL_CHANGE_REQUIRES_VERIFICATION` | 고치기에서 이메일을 다른 주소로 바꾸거나 없던 이메일을 넣음. [이메일 인증 API](email-verification.md)로 바꾼다 |
| 400 | `PHONE_CHANGE_REQUIRES_VERIFICATION` | 고치기에서 전화를 다른 번호로 바꾸거나 없던 번호를 넣음. [휴대폰 인증 API](phone-verification.md)로 바꾼다 |
| 400 | `UPLOAD_NOT_FOUND` | 사진: 올린 파일이 없음(올리지 않음, 다른 사람·다른 용도의 업로드, 이미 붙인 업로드, 지워짐). 새로 올린다 |
| 400 | `UPLOAD_MISMATCH` | 사진: 올린 파일의 종류·크기·앞부분이 맞지 않음. 새로 올린다 |
| 400 | `HANDLE_RESERVED` | 예약어 |
| 401 | | access token 없음·잘못됨·만료(다른 사람 프로필은 잘못되거나 만료된 Bearer만), 지워진 계정으로 만들기, GitHub 연결의 인가 code가 틀림·만료 |
| 403 | | 역할(USER)이 없는 토큰(다른 사람 프로필은 빼고) |
| 404 | `PROFILE_NOT_FOUND` | 내 프로필을 아직 만들지 않음, 그 핸들의 프로필이 없음, 프로필 없이 GitHub 연결·공개 여부·끊기, 프로필 없이 디스코드 연락처 공개 여부 |
| 404 | `SOCIAL_LINK_NOT_CONNECTED` | 끊거나 공개 여부를 바꾸거나 저장소를 불러오려는 GitHub가 연결돼 있지 않음 |
| 404 | `GITHUB_ACCOUNT_NOT_FOUND` | 저장소 목록: 연결한 GitHub 계정이 없어짐 |
| 404 | | 공개 여부를 바꾸려는 디스코드가 연결돼 있지 않거나 사용자 이름을 아직 받지 못함 |
| 405 | | `PUT /v1/profiles/me`처럼 없는 메서드 |
| 409 | `PROFILE_ALREADY_EXISTS` | 프로필이 이미 있는데 만들기 |
| 409 | `HANDLE_TAKEN` | 다른 사람이 쓰는 핸들 |
| 409 | `SOCIAL_LINK_ALREADY_CONNECTED` | 다른 GitHub 계정이 이미 연결돼 있음(먼저 끊는다) |
| 409 | `GITHUB_ACCOUNT_MISMATCH` | 저장소 가져오기: 인가한 GitHub 계정이 연결한 계정과 다름 |
| 429 | `GITHUB_REPOSITORIES_RATE_LIMITED` | 저장소 목록·가져오기를 한 사용자가 10분에 30번 넘게 부름 |
| 429 | `GITHUB_CONTRIBUTIONS_RATE_LIMITED` | 기여 수 세기를 한 사용자가 10분에 5번 넘게 부름 |
| 429 | `GITHUB_RATE_LIMITED` | 저장소 목록·가져오기: GitHub 호출 한도 |
| 502 | | GitHub(토큰 교환·사용자 조회·저장소 목록)가 응답하지 않거나 예상하지 못한 오류, 사진을 붙이다 저장소 호출 실패(같은 `imageUploadId`로 다시 보내도 된다) |
| 503 | `PROVIDER_DISABLED` | GitHub 연결 설정이 비어 있음, 저장소 가져오기는 GitHub App 설정이 비어 있음 |
| 503 | `STORAGE_DISABLED` | `imageUploadId`를 보냈는데 이 서버에 파일 저장소 설정이 없음(보내지 않으면 사진 없이 그대로 된다) |
