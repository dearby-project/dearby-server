# 프로젝트 API

2026-11-09 결정: 프로젝트는 user·profile과 별개 도메인이다. 주인 사용자(user)만 참조하고 profile과는 서로 참조하지 않는다. 1단계(fixabley/dearby-server#10)는 내 프로젝트만 다룬다. 다른 사람에게 보이기는 명함 도메인이 생긴 뒤에 붙인다.

* 프로젝트는 이름, 작업 기간(시작 연·월은 필수, 끝 연·월이 없으면 진행 중), 관련 앱 여러 개, GitHub 저장소 여러 개로 이루어진다.
* 관련 앱은 링크로만 넣는다. 아이콘은 사용자가 올린 파일로 바꿀 수 있다(아래 "아이콘 바꾸기", #130). App Store 주소는 Apple의 공개 조회로 이름·아이콘·개발자를 채우고, 찾지 못한 앱(출시 전·다른 나라 전용)은 사용자가 넣은 이름으로 둔다. Play Console(#39)과 App Store Connect(#80)의 내 앱은 목록으로 불러와 골라 넣을 수 있다. 서버는 돌려준 목록을 7일 동안 기록해 두고(키의 해시만), 저장할 때 그 목록에 있던 앱에만 `appSource`를 콘솔 값으로 붙인다(아래 "확인 기록", #82).
* GitHub 저장소는 `소유자/저장소`를 사용자가 골라 넣는다. 내 역할(소유자·기여자)은 사용자가 고르지 않고 서버가 GitHub에서 받은 기록으로 정한다(아래 "저장소의 역할", 2026-11-10 사용자 결정). GitHub를 연결했으면 저장소 목록에서 고를 수 있다(공개 저장소는 `GET`, 비공개·조직 저장소는 `POST /v1/social-links/github/repositories`, [프로필 API](profile.md) "GitHub 저장소 목록·가져오기", #77). 목록의 `createdAt`·`pushedAt`은 폼이 작업 기간을 제안할 때의 근거일 뿐이고 서버는 계산하지 않는다. 서버가 역할을 확인한 저장소는 `verified`가 true다. 서버가 GitHub에서 센 내 커밋 수·이슈 수·PR 수가 있으면 저장할 때 저장소에 붙는다(아래 "기여 수", #84).

## 공통

* 기본 경로·JSON 이름·오류 본문은 [로그인 API](auth.md) "공통"과 같다.
* 모든 경로는 로그인 사용자용이다(`@RolesAllowed(UserRole.Name.USER)`). 토큰이 없으면 401이다.
* 프로젝트 하나(`/v1/projects/{projectId}`)의 인가(2026-11-09 사용자 결정): 남의 프로젝트는 주인이 허용했을 때만 볼 수 있다. 허용은 폼에 입력, 조건에 입력, 받은 명함에 포함됨 같은 경우이고 나중에 붙인다. 고치기·지우기는 주인만 한다.
    * 허용을 만드는 기능이 아직 없어 지금은 보기·고치기·지우기 모두 주인만 된다. 없는 프로젝트는 404, 있지만 다룰 수 없으면 403이다.
    * 누가 다룰 수 있는지는 `ProjectService` 한 곳에서 정한다. 허용을 붙일 때 보기만 그곳에서 넓힌다.
* 연·월은 `"2025-03"` 모양이다(ISO 8601 연·월).
* 열거 값은 대문자 이름 그대로 쓴다(`IOS`, `APP_STORE`, `OWNER` 등).

## 엔드포인트

| 메서드·경로 | 요청 | 성공 응답 |
| --- | --- | --- |
| GET /v1/projects/me | 없음 | 200 `{items: [프로젝트]}` |
| POST /v1/projects | 프로젝트 본문 | 201 프로젝트(이미 20개면 409 `PROJECT_LIMIT_REACHED`) |
| GET /v1/projects/{projectId} | 없음 | 200 프로젝트 |
| PUT /v1/projects/{projectId} | 프로젝트 본문 | 200 프로젝트 |
| DELETE /v1/projects/{projectId} | 없음 | 204 |
| GET /v1/related-apps/preview?url= | 없음 | 200 관련 앱 |
| POST /v1/related-apps/google-play | `{code, redirectUri?}` | 200 `{items: [{packageName, name, url}]}` |
| POST /v1/related-apps/app-store-connect | `{token}` | 200 `{items: [{appId, bundleId, name, url}], truncated}` |

* 내 목록은 `/v1/projects/me`이고 서버가 토큰의 사용자로 찾는다. 만들기의 주인도 토큰의 사용자다. 문자 그대로의 `/me`가 `/{projectId}`보다 먼저 맞는다(`PUT`·`DELETE /v1/projects/me`는 `me`를 프로젝트 id로 읽어 400이다).
* 목록은 만든 순서다. 새 프로젝트는 맨 뒤에 붙는다. 순서를 바꾸는 경로는 아직 없다.
* 한 사용자의 프로젝트는 20개까지다(2026-11-10 사용자 결정, #27). 지우지 않은 프로젝트가 이미 20개면 만들기는 409 `PROJECT_LIMIT_REACHED`("프로젝트는 20개까지 만들 수 있습니다")이고, 하나 지우면 다시 만들 수 있다. 보기·고치기·지우기는 상한과 관계없고, 이미 20개를 넘은 사용자도 만들기만 막힌다. 같은 사용자가 동시에 만들어도 서버가 차례로 세어 20개를 넘지 않는다. 상한은 본문 검사와 App Store 조회를 마치고 저장할 때 센다. 이미 20개여도 본문이 틀리면 400, App Store 조회가 실패하면 502가 먼저다.
* 고치기는 폼 하나를 통째로 저장한다. 본문에서 빠진 관련 앱·저장소는 지워진다.
* 지우면 목록·보기·고치기에서 빠지고(404) 30일 뒤 딸린 관련 앱·저장소와 함께 파기한다(#22, [로그인 API](auth.md) "보관과 파기"). 이미 지운 프로젝트를 다시 지우면 404다. 되살리는 경로는 없다.
* `projectId`가 UUID 모양이 아니면 400이다.

## 프로젝트

```json
{
  "id": "6f1c…",
  "name": "모아 가계부",
  "from": "2025-03",
  "to": null,
  "relatedApps": [
    {"appLinkType": "APP_STORE", "appPlatform": "IOS", "url": "https://apps.apple.com/kr/app/id362057947", "name": "카카오톡 KakaoTalk", "iconUrl": "https://is1-ssl.mzstatic.com/…/512x512bb.jpg", "developer": "Kakao Corp.", "released": true, "appSource": "LINK"},
    {"appLinkType": "GOOGLE_PLAY", "appPlatform": "ANDROID", "url": "https://play.google.com/store/apps/details?id=com.example.moa", "name": "모아 가계부", "iconUrl": null, "developer": null, "released": null, "appSource": "PLAY_CONSOLE"},
    {"appLinkType": "WEB", "appPlatform": "WEB", "url": "https://moa.app", "name": "moa.app", "iconUrl": null, "developer": null, "released": null, "appSource": "LINK"}
  ],
  "gitHubRepositories": [
    {"fullName": "doyun/moa-ios", "repositoryRole": "OWNER", "verified": true, "commitCount": 214, "issueCount": 12, "pullRequestCount": 31, "countedAt": "2026-11-10T14:40:07.010846+09:00"},
    {"fullName": "some-org/team-app", "repositoryRole": "CONTRIBUTOR", "verified": true, "commitCount": 40, "issueCount": 2, "pullRequestCount": 7, "countedAt": "2026-11-10T14:40:07.010846+09:00"},
    {"fullName": "doyun/moa-android", "repositoryRole": null, "verified": false, "commitCount": null, "issueCount": null, "pullRequestCount": null, "countedAt": null}
  ]
}
```

| 칸 | 뜻 |
| --- | --- |
| `from`·`to` | 작업 기간의 시작·끝 연·월. `to`가 null이면 진행 중 |
| `relatedApps` | 관련 앱(넣은 순서). 아래 "관련 앱" |
| `relatedApps[].appLinkType` | 링크 종류: `APP_STORE`·`GOOGLE_PLAY`·`WEB`. 화면의 App Store·Google Play·서비스 |
| `relatedApps[].appPlatform` | 플랫폼: `IOS`·`ANDROID`·`WEB`. 링크 종류가 정한다 |
| `relatedApps[].url` | 저장하는 모양으로 바꾼 주소 |
| `relatedApps[].iconUrl` | 아이콘 주소: 사용자가 올린 아이콘의 공개 주소, 아니면 App Store가 준 아이콘의 원격 주소, 둘 다 없으면 null(화면은 첫 글자). 아래 "아이콘 바꾸기" |
| `relatedApps[].released` | App Store에서 조회되면 true(출시). Google Play·웹과 App Store에서 찾지 못한 앱은 알 수 없어 null |
| `relatedApps[].appSource` | 어떻게 넣었는지: `LINK`(직접 입력)·`PLAY_CONSOLE`(Play Console에서 불러옴)·`APP_STORE_CONNECT`(App Store Connect에서 불러옴). 서버가 정한다(아래 "확인 기록") |
| `gitHubRepositories` | GitHub 저장소(넣은 순서) |
| `gitHubRepositories[].repositoryRole` | 내 역할: `OWNER`(소유자)·`CONTRIBUTOR`(기여자), 서버가 정하지 못했으면 null. 서버가 정한다(아래 "저장소의 역할") |
| `gitHubRepositories[].verified` | 서버가 그 역할을 GitHub 기록으로 확인했으면 true. 역할이 null이면 false. 서버가 정한다(아래 "저장소의 역할") |
| `gitHubRepositories[].commitCount`·`issueCount`·`pullRequestCount` | 그 저장소에서 주인이 연결한 GitHub 계정이 한 커밋 수, 작성한 이슈 수, 작성한 PR 수(저장소 전체의 수가 아니다). 세지 않았거나 얻지 못한 칸은 null. 서버가 정한다(아래 "기여 수") |
| `gitHubRepositories[].countedAt` | 그 숫자를 GitHub에서 센 시각. 숫자가 없으면 null |

### 만들기·고치기 본문

```json
{
  "name": "모아 가계부",
  "from": "2025-03",
  "to": null,
  "relatedApps": [
    {"url": "https://apps.apple.com/kr/app/%EC%B9%B4%EC%B9%B4%EC%98%A4%ED%86%A1-kakaotalk/id362057947"},
    {"url": "https://play.google.com/store/apps/details?id=com.example.moa&hl=ko", "name": "모아 가계부"},
    {"url": "moa.app", "name": "moa.app", "iconUploadId": "22e233da-3c61-487e-93d6-ae7a85d61f62"}
  ],
  "gitHubRepositories": [{"fullName": "doyun/moa-ios"}]
}
```

* `name`: 필수, 100자까지. 앞뒤 공백은 지운다.
* `from`: 필수. `to`: 없거나 null이면 진행 중이고, 있으면 `from`과 같거나 뒤여야 한다(같은 달은 된다).
* `relatedApps`: 10개까지. `url`은 1000자까지이고, `name`은 200자까지다.
    * `name`은 Google Play·웹과 App Store에서 찾지 못한 앱에 필수다. App Store에서 찾은 앱은 공개 조회한 이름을 쓰므로 `name`을 보지 않는다.
    * App Store 앱에도 이름을 함께 보내 두면 찾지 못했을 때 그 이름으로 저장한다.
    * `iconUploadId`: 빼면 아이콘을 그대로, `null`이면 지우고, 업로드 id면 그 아이콘으로 바꾼다(아래 "아이콘 바꾸기").
* `gitHubRepositories`: 10개까지. 아래 "GitHub 저장소".
* `relatedApps`·`gitHubRepositories`를 빼면 빈 목록이다. 가장 작은 본문은 `{"name": "…", "from": "2025-03"}`이다.
* 받은 프로젝트를 고쳐 그대로 보내도 된다. 본문이 모르는 칸(`id`, 관련 앱의 `appLinkType`·`iconUrl`·`released`·`appSource`, 저장소의 `repositoryRole`·`verified`·`commitCount`·`issueCount`·`pullRequestCount`·`countedAt` 등)은 무시한다. `appSource`와 저장소의 역할·`verified`·기여 수는 무엇을 보내도 서버가 기록으로 다시 정한다.

## 관련 앱

### 링크 종류

주소의 호스트로 종류를 정하고, 종류가 플랫폼과 처리를 정한다. 종류마다 처리 구현이 하나씩 있다(`AppLinkResolver`).

| 종류 | 받는 주소 | 플랫폼 | 저장하는 주소 | 이름·아이콘·개발자 | `released` |
| --- | --- | --- | --- | --- | --- |
| `APP_STORE` | `apps.apple.com`·`itunes.apple.com`의 `/{나라}/app/{이름}/id{번호}`(나라·이름은 없어도 된다) | `IOS` | `https://apps.apple.com/{나라}/app/id{번호}`(나라가 없으면 `/app/id{번호}`) | 공개 조회로 채운다. 찾지 못하면 사용자가 넣은 이름만 | 찾으면 true, 못 찾으면 null |
| `GOOGLE_PLAY` | `play.google.com/store/apps/details?id={패키지}` | `ANDROID` | `https://play.google.com/store/apps/details?id={패키지}`(다른 쿼리는 버린다) | 사용자가 넣은 이름만 | null |
| `WEB` | 위 두 호스트가 아닌 주소 | `WEB` | 받은 주소 그대로 | 사용자가 넣은 이름만 | null |

* https 주소만 받는다. 앞에 `https://`가 없으면 붙여 읽는다(`moa.app` → `https://moa.app`). http 주소, 주소로 읽을 수 없는 값, 사용자 정보가 든 주소(`https://apps.apple.com@다른.호스트/…`)는 400이다.
* App Store 주소에 앱 번호가 없거나 Google Play 주소에 패키지 이름이 없으면 400이다.
* 한 프로젝트에 같은 앱(저장하는 주소가 같은 앱)은 한 번만 넣는다. 두 번이면 400이다.
* Google Play는 공개 메타데이터를 읽는 방법을 아직 확인하지 않아 링크와 이름만 둔다.

### App Store 공개 조회

* Apple의 공개 조회 `https://itunes.apple.com/lookup?id={번호}&country={나라}`를 인증 없이 부른다.
* 나라는 주소의 스토어프런트(`/kr/`)이고 없으면 `kr`이다. 나라를 넘기지 않으면 미국 스토어 기준이라 한국에만 낸 앱을 찾지 못한다.
* `trackName`을 이름으로, `artworkUrl512`(512px, 없으면 `artworkUrl100`)을 아이콘으로, `artistName`을 개발자로 쓴다. 아이콘은 원격 주소를 그대로 둔다(서버에 복사해 두지 않는다). 사용자가 아이콘을 올리면 그것이 먼저다(위 "아이콘 바꾸기").
    * 아이콘 크기는 2026-11-09 사용자 결정(#26)으로 100px에서 512px로 바꿨다. 저장한 앱은 다시 조회하지 않으므로 그 전에 저장한 앱의 아이콘은 100px 그대로다.
* 공개 조회는 출시된 앱만 찾으므로 찾으면 출시다. iOS 앱(`kind`가 `software`)만 찾고 Mac 앱(`mac-software`)은 찾지 못한 것으로 본다.
* 찾지 못한 앱(출시 전·다른 나라 전용)도 사용자가 이름을 넣으면 저장한다(2026-11-09 사용자 결정, #26). 이름은 사용자가 넣은 값이고 `iconUrl`·`developer`·`released`는 null이다. 이름이 없으면 400이다. 미리 보기는 200이고 Google Play·웹처럼 종류와 주소만 준다.
* Apple이 2xx가 아닌 응답(속도 제한 등)을 주거나 응답하지 않으면 502다. 연결 5초·읽기 10초에서 끊는다(`spring.http.clients`). 이때는 찾지 못한 것으로 보지 않아 저장하지 않는다.
* 고치기에서 이미 저장한 주소의 App Store 앱은 다시 조회하지 않는다. 새로 넣은 주소만 조회한다. 스토어에서 내려간 앱이나 Apple 장애가 다른 칸을 고치는 일을 막지 않게 하려는 것이다.
    * 공개 조회로 채운 앱은 저장한 이름·아이콘·개발자를 그대로 쓴다. 대신 저장한 뒤 스토어에서 바뀐 이름·아이콘은 반영되지 않는다.
    * 찾지 못해 이름만 넣은 앱은 Google Play·웹처럼 보낸 이름을 쓰고(이름이 없으면 400), 그 뒤 출시돼도 공개 정보가 채워지지 않는다. 채우려면 그 앱을 빼고 저장한 뒤 다시 넣는다.

### 아이콘 바꾸기

2026-11-10(#130): 시안 ㉙-u9의 "아이콘 바꾸기(직접 올림)". Google Play 앱은 공식 아이콘을 받을 길이 없어 첫 글자로 보이는데, 사용자가 아이콘을 올려 바꾼다. 웹·App Store 앱도 같은 칸으로 바꿀 수 있다.

* 파일은 [업로드 API](uploads.md)로 `purpose` `APP_ICON`(png·jpeg·webp, 2MB까지)으로 올리고 관련 앱 본문의 `iconUploadId`로 보낸다. 그 프로젝트의 주인이 올린 업로드만 붙는다(남의 프로젝트는 붙이기 전에 403).
* `iconUploadId` 칸의 뜻:

| 보낸 값 | 이미 저장한 앱(같은 저장 주소) | 새로 넣는 앱 |
| --- | --- | --- |
| 칸을 빼면 | 저장한 아이콘 그대로(올린 아이콘, App Store 아이콘, 없음) | App Store에서 찾은 앱은 그 아이콘, 나머지는 없음 |
| `null` | 아이콘을 지운다 | 아이콘 없이 넣는다 |
| 업로드 id | 올린 아이콘으로 바꾼다 | 올린 아이콘으로 넣는다 |

* 올린 아이콘이 App Store 공개 조회의 아이콘보다 먼저다. App Store 앱에 올리면 이름·개발자·출시는 공개 조회 값 그대로이고 아이콘만 바뀐다.
* 응답의 `iconUrl`은 본문에서 읽지 않는다(아무 주소나 넣을 수 없다). 받은 프로젝트를 그대로 되돌려 보내면 `iconUploadId`가 없으므로 모든 아이콘이 그대로다.
* 지운 아이콘을 App Store 아이콘으로 되돌리려면 저장을 두 번 한다: 그 앱을 빼고 저장한 뒤, 다시 넣어 저장한다(다시 넣으면 새 앱이라 공개 조회를 한다). 한 번의 고치기 안에서는 같은 주소의 앱이 저장한 앱으로 보여 되돌아가지 않는다.
* 앱 주소의 모양이 바뀌면(App Store 주소의 나라 `/kr/` 유무 등) 다른 앱으로 보아 아이콘을 이어받지 않는다(이름·확인 값과 같다).
* 같은 요청의 두 앱에 같은 업로드 id를 넣으면 400이다. 한 업로드 id는 한 번만 붙는다.
* 아이콘은 `project_related_apps.icon_url`에 공개 주소 전체로 저장한다(App Store 아이콘과 같은 칸, 까닭은 [업로드 API](uploads.md) "키와 주소 가운데 무엇을 저장하나"). 바꾸거나 지운 옛 아이콘의 파일은 저장 직후, 지운 프로젝트의 아이콘 파일은 지운 지 30일 뒤 파기 때 저장소에서 지운다([업로드 API](uploads.md) "공개 파일 지우기").
* 이 기능 전에는 Google Play·웹·찾지 못한 App Store 앱의 아이콘이 고칠 때마다 null로 다시 정해졌다. 지금은 저장한 아이콘을 이어받는다. 그 전에 저장한 그런 앱은 모두 null이라 바뀌는 것은 없다.

### 미리 보기: GET /v1/related-apps/preview?url=

폼의 앱 추가에서 저장하기 전에 링크를 읽어 본다. 저장하지 않는 조회라 GET이고, 프로젝트를 읽거나 쓰지 않아 `/v1/projects` 밖의 `/v1/related-apps`에 둔다. 응답은 프로젝트의 관련 앱과 같은 칸에 `firstReleasedAt`이 더 온다.

* `firstReleasedAt`: App Store에 처음 출시한 시각(ISO 8601, 예: `"2010-03-18T03:17:28Z"`). Apple 공개 조회의 `releaseDate`다(지금 버전의 출시일 `currentVersionReleaseDate`와 다른 칸이다. 2026-11-10 실제 응답으로 확인). App Store에서 찾지 못한 앱과 Google Play·웹은 null이다. Google Play는 Play Console 목록(`apps:search`)에도 날짜가 없다.
    * 폼이 작업 기간을 제안할 때 쓰는 근거일 뿐이고 확인된 작업 기간이 아니다. 저장하지 않으며 프로젝트 응답의 `relatedApps`에는 없다.

* 링크는 쿼리 값으로 인코딩해 `url`에 넣는다(예: `?url=https%3A%2F%2Fmoa.app`, 자바스크립트라면 `encodeURIComponent`). 인코딩하지 않으면 Google Play 주소의 `&hl=ko` 같은 뒷부분이 다른 쿼리로 읽혀 `url`이 잘린다.
* App Store: 찾으면 공개 조회한 이름·아이콘·개발자와 `released: true`를 준다. 찾지 못하면 200이고 Google Play·웹처럼 `name`·`iconUrl`·`developer`·`released`가 null이다. `appLinkType`이 `APP_STORE`인데 `name`이 null이면 찾지 못한 것이다. 조회가 실패하면 502다.
* Google Play·웹: 종류·플랫폼·저장하는 주소만 주고 `name`·`iconUrl`·`developer`·`released`는 null이다.
* `name`이 null이면 앱은 이름을 받아 저장 본문에 넣는다.
* 주소가 틀리면 400이다(만들기와 같은 규칙). `url`이 없거나 비었거나 1000자를 넘어도 400이다.

### Play Console에서 불러오기: POST /v1/related-apps/google-play

2026-11-10 사용자 결정(#39): 폼의 앱 추가에서 Play Console의 내 앱을 구글 OAuth 2.0 사용자 동의로 불러와 골라 넣는다. 서버는 구글 토큰을 저장하지 않고 이 요청에만 쓴다.

```json
{"code": "4/0Ab…", "redirectUri": "https://dearby.wid.io.kr"}
```

```json
{"items": [
  {"packageName": "com.example.moa", "name": "모아 가계부", "url": "https://play.google.com/store/apps/details?id=com.example.moa"},
  {"packageName": "com.example.draft", "name": null, "url": "https://play.google.com/store/apps/details?id=com.example.draft"}
]}
```

* 클라이언트는 범위 `https://www.googleapis.com/auth/playdeveloperreporting`로 구글 인가 code를 받아 보낸다. OAuth 클라이언트는 `GOOGLE_PLAY_CLIENT_ID`의 웹 애플리케이션 클라이언트다.
    * 웹: Google Identity Services의 code 방식 팝업(`google.accounts.oauth2.initCodeClient`, `ux_mode: "popup"`). `redirectUri`에는 팝업을 연 페이지의 origin(`https://dearby.wid.io.kr`, 끝 `/` 없음)을 보낸다. 구글 문서: "When you use popup mode, the redirect_uri value you use in Step 5 and later is the origin of the calling page"([Use Code Model](https://developers.google.com/identity/oauth2/web/guides/use-code-model)). 서버는 그 값이 `GOOGLE_PLAY_REDIRECT_URIS`에 글자 그대로 있는지 본다(없으면 구글을 부르지 않고 400).
        * 2026-11-10 다시 확인: 참조 문서도 같다("When `ux_mode: 'popup'` is used this parameter is ignored and `redirect_uri` defaults to the origin of the page that calls `initCodeClient`", [JS 참조](https://developers.google.com/identity/oauth2/web/reference/js-reference)). 옛 라이브러리에서 쓰던 `postmessage`라는 값은 구글의 지금 문서(위 두 페이지, [옮기기 안내](https://developers.google.com/identity/oauth2/web/guides/migration-to-gis), [옛 서버 흐름](https://developers.google.com/identity/sign-in/web/server-side-flow))에 없다. 실제 구글로 교환해 보지는 못했다. origin으로 교환이 거절되면 서버를 고치지 않고 `GOOGLE_PLAY_REDIRECT_URIS`에 `postmessage`를 더해 웹이 그 값을 `redirectUri`로 보내면 된다(서버는 받은 값을 그대로 구글에 넘긴다).
    * iOS: Info.plist의 `GIDServerClientID`에 웹 클라이언트 id를 두고 `addScopes`로 범위를 더한 결과의 `serverAuthCode`를 보낸다([iOS 서버 접근](https://developers.google.com/identity/sign-in/ios/offline-access)). Android: `AuthorizationRequest`에 범위와 `requestOfflineAccess(웹 클라이언트 id)`를 넣어 받은 `serverAuthCode`를 보낸다. 앱은 `redirectUri`를 보내지 않고 서버는 빈 `redirect_uri`로 바꾼다(위 iOS 안내의 예제: "If you don't have a web version of your app, you can specify an empty string").
* 서버는 code를 `https://oauth2.googleapis.com/token`에서 client secret으로 access token으로 바꾸고, Play Developer Reporting API `GET https://playdeveloperreporting.googleapis.com/v1beta1/apps:search`("Searches for Apps accessible by the user", [참조](https://developers.google.com/play/developer/reporting/reference/rest/v1beta1/apps/search))를 `pageSize=1000`으로 끝 쪽(`nextPageToken`이 없을 때)까지 읽는다. 5쪽(5000개)에서 끊는다.
* code를 받는 까닭(2026-11-10): access token을 받으면 그 토큰이 우리 OAuth 클라이언트의 동의에서 나왔는지 서버가 확인해야 하는데, 구글의 `tokeninfo`는 ID 토큰용으로만 문서에 있고 "not suitable for use in production code"라고 적혀 있다([OpenID Connect 참조](https://developers.google.com/identity/openid-connect/reference), [서버 인증](https://developers.google.com/identity/sign-in/web/backend-auth)). code는 발급받은 클라이언트의 secret으로만 바뀌므로 따로 확인할 것이 없다. 이 사실이 콘솔 값(`appSource: "PLAY_CONSOLE"`)을 붙이는 근거다.
* code는 한 번만 쓸 수 있어 쪽을 나누지 않고 한 번에 모두 준다. 다시 불러오려면 인가를 다시 받는다. code를 주소에 싣지 않으려고 조회지만 POST다.
* `items`는 구글이 준 순서다. `name`은 Play Console에 적힌 최신 제목(`displayName`, 200자까지)이고 비어 있으면 null이다. `url`은 저장하는 모양의 스토어 주소다. 아이콘·출시 여부는 이 API에 없다. 패키지 이름이 스토어 주소 규칙에 맞지 않는 앱은 뺀다. 접근할 수 있는 앱이 없으면 빈 목록이다.
* 고른 앱은 `url`과 `name`을 만들기·고치기 본문의 `relatedApps`에 그대로 넣는다(`name`이 null이면 폼이 이름을 받는다). 서버는 돌려주는 앱의 `packageName`을 확인 기록으로 남기고, 저장할 때 그 기록과 맞는 Google Play 앱을 `appSource: "PLAY_CONSOLE"`로 저장한다(아래 "확인 기록"). 본문에 표시를 따로 보낼 필요가 없고 보내도 읽지 않는다.
* 구글 code·토큰·응답 본문은 로그에 남기지 않는다(상태 코드와 구글 오류 이름만).

| 상태·`code` | 언제 | 화면 |
| --- | --- | --- |
| 400 | `code`가 없거나 512자를 넘음, `redirectUri`가 허용 목록에 없음 | |
| 400 `GOOGLE_PLAY_CODE_INVALID` | 구글이 code를 거절(400 `invalid_grant`: 틀렸거나 만료됐거나 이미 썼다, `redirectUri`가 인가 요청과 다르다. 400 `invalid_request`: 값이 틀린 요청) | 인가를 다시 받는다 |
| 400 `GOOGLE_PLAY_SCOPE_MISSING` | 사용자가 동의 화면에서 Play Console 권한을 끄고 허용 | 권한을 허용해 달라고 알리고 인가를 다시 받는다 |
| 403 `GOOGLE_PLAY_ACCESS_DENIED` | 그 구글 계정에 Play Console 접근 권한이 없다(구글 403) | 다른 구글 계정으로 다시 |
| 429 `GOOGLE_PLAY_RATE_LIMITED` | 한 사용자가 10분에 10번 넘게 불렀다(아래), 구글 호출 한도(구글 429) | 잠시 뒤 다시 |
| 502 | 구글이 응답하지 않거나 그 밖의 오류(우리 설정 오류 포함: client secret이 틀림, 구글 클라우드 프로젝트에서 API가 꺼져 있음) | 잠시 뒤 다시 |
| 503 `PROVIDER_DISABLED` | `GOOGLE_PLAY_CLIENT_ID`·`GOOGLE_PLAY_CLIENT_SECRET`이 비어 있다 | 버튼을 숨긴다 |

* 토큰 교환 오류는 구글의 오류 표([OpenID Connect 참조](https://developers.google.com/identity/openid-connect/reference) 토큰 엔드포인트)를 따른다. `redirect_uri`가 인가 요청과 다르면 `invalid_grant` 400이다("does not match the Redirection URI used in the authorization request"). `redirect_uri_mismatch`는 표에 인가 단계 오류로만 있지만 교환에서 400으로 와도 `GOOGLE_PLAY_CODE_INVALID`로 받는다. 설정 오류(`invalid_client` 401, `unauthorized_client`·`unsupported_grant_type`·`invalid_scope` 400)와 Workspace 관리자 정책(`admin_policy_enforced` 400, `org_internal` 403)은 502다.
* 횟수 제한: 호출마다 우리 OAuth 클라이언트로 구글 토큰 엔드포인트를 치므로 한 사용자가 10분에 10번까지 부를 수 있다(성공·실패를 가리지 않고 센다. 형식이 틀린 본문은 세지 않는다). 넘으면 구글을 부르지 않고 429다. 서버 메모리에 세므로 서버를 다시 띄우면 비워지고 인스턴스가 여럿이면 인스턴스마다 따로 센다.
* 구글 403 본문의 오류 이름(`error.details[].reason`)으로 가른다: `SERVICE_DISABLED`는 502, `ACCESS_TOKEN_SCOPE_INSUFFICIENT`는 `GOOGLE_PLAY_SCOPE_MISSING`, 그 밖은 `GOOGLE_PLAY_ACCESS_DENIED`. 이 본문 모양과, Play Console 계정이 없는 사용자에게 구글이 403을 주는지 빈 목록을 주는지는 Reporting API 문서에 없어 실제 구글로 확인하지 못했다(가짜 서버로만 확인).
* 구글 쪽 설정: 구글 클라우드 프로젝트에서 Google Play Developer Reporting API를 켠다("Enable the Google Play Developer Reporting API for your Google Cloud project", [시작하기](https://developers.google.com/play/developer/reporting/overview)). 동의 화면에 위 범위를 더한다. 웹 클라이언트의 승인된 자바스크립트 원본에 웹 origin을 둔다.

### App Store Connect에서 불러오기: POST /v1/related-apps/app-store-connect

폼의 앱 추가에서 App Store Connect의 내 앱을 불러와 골라 넣는다(#80). 사용자의 브라우저·기기가 App Store Connect API 키(.p8)로 JWT를 서명해 보내고, 서버는 그 JWT로 Apple을 한 번 부른다. 키는 서버에 오지 않는다. 서버는 JWT를 저장하지 않고 이 요청에만 쓴다.

```json
{"token": "eyJhbGciOiJFUzI1NiIsImtpZCI6IjJYOVI0SFhGMzQiLCJ0eXAiOiJKV1QifQ.…"}
```

```json
{"items": [
  {"appId": "6451234567", "bundleId": "com.example.moa", "name": "모아 가계부", "url": "https://apps.apple.com/app/id6451234567"},
  {"appId": "6459999999", "bundleId": "com.example.draft", "name": null, "url": "https://apps.apple.com/app/id6459999999"}
], "truncated": false}
```

* 클라이언트가 만드는 JWT(Apple "Generating Tokens for API Requests"의 모양). 서버는 서명을 확인하지 못하므로(공개 키가 없다) Apple에 보내기 전에 머리와 본문만 풀어 아래를 확인하고, 하나라도 어기면 Apple을 부르지 않고 400 `APP_STORE_CONNECT_TOKEN_INVALID`로 거절한다. 서명이 맞는지는 Apple이 본다.
    * 머리: `alg`가 `ES256`, `kid`(키 ID)가 있다.
    * `aud`가 `appstoreconnect-v1` 하나다.
    * 팀 키는 `iss`(발급자 ID)가 있고 `sub`가 없다. 개별 키는 `iss` 없이 `sub`가 `"user"`다. 둘 중 하나의 모양이어야 한다.
    * `exp`가 서버 시각으로 아직 지나지 않았고 5분 안이다. 기기 시계가 서버보다 빠르면 딱 5분으로 만든 JWT가 거절되므로 3분쯤으로 만든다.
    * `scope`가 있고 모든 항목이 `GET /v1/apps`로 시작한다. 범위를 좁히지 않은 JWT(그 키로 할 수 있는 모든 요청이 되는 JWT)는 받지 않는다: 서버가 받은 JWT로 할 수 있는 일이 앱 목록 조회뿐이게 하려는 것이다.
* `scope`에는 서버가 Apple에 보내는 요청 줄을 글자 그대로 넣는다(`AppStoreConnectClient.APPS_REQUEST`).

    ```
    GET /v1/apps?limit=200&fields[apps]=name,bundleId
    ```

    * 서버는 `GET https://api.appstoreconnect.apple.com/v1/apps?limit=200&fields[apps]=name,bundleId`를 `Authorization: Bearer {token}`으로 한 번만 부른다. 대괄호를 `%5B`·`%5D`로 바꾸지 않고 위 글자 그대로 보낸다(가짜 서버가 받은 요청 줄로 확인).
    * 실제 Apple이 이 `scope`와 요청을 맞는 것으로 보는지는 확인하지 못했다(가짜 서버로만 확인). 맞지 않으면 Apple이 401을 주어 `APP_STORE_CONNECT_TOKEN_REJECTED`가 된다.
* 다음 쪽은 따라가지 않는다(`scope`가 위 요청 줄 하나만 허용한다). 첫 쪽 200개만 주고, Apple 응답에 `links.next`가 있으면 `truncated`가 true다.
* `items`는 Apple이 준 순서다. `appId`는 앱 번호(Apple ID), `name`은 App Store Connect에 적힌 이름(200자까지)이고 비어 있으면 null이다. `bundleId`가 없으면 null이다. `url`은 저장하는 모양의 스토어 주소 `https://apps.apple.com/app/id{appId}`다(나라 없음). 앱 번호가 숫자가 아닌 항목은 뺀다. 볼 수 있는 앱이 없으면 빈 목록이다.
* 고른 앱은 `url`과 `name`을 만들기·고치기 본문의 `relatedApps`에 그대로 넣는다(`name`이 null이면 폼이 이름을 받는다). 저장할 때는 다른 App Store 주소와 똑같이 공개 조회를 한다: 출시된 앱은 공개 조회한 이름·아이콘으로, 출시 전이라 조회되지 않는 앱은 함께 보낸 이름으로 저장된다(위 "App Store 공개 조회"). 서버는 돌려주는 앱의 `appId`를 확인 기록으로 남기고, 저장할 때 주소의 앱 번호가 그 기록과 맞는 App Store 앱을 `appSource: "APP_STORE_CONNECT"`로 저장한다(아래 "확인 기록"). 나라가 붙은 주소(`/kr/app/id…`)도 같은 앱이다.
* JWT는 저장하지 않고(남기는 것은 앱 번호뿐이다) 로그에도 남기지 않는다(상태 코드와 Apple 오류 이름, 거절한 까닭의 이름만). 요청 본문 타입의 `toString`에도 실리지 않게 했다.

| 상태·`code` | 언제 | 화면 |
| --- | --- | --- |
| 400 | `token`이 없거나 4096자를 넘음 | |
| 400 `APP_STORE_CONNECT_TOKEN_INVALID` | JWT가 위 조건을 어김(`detail`에 어긴 조건). Apple을 부르지 않는다 | JWT를 다시 만든다(조건이 맞지 않으면 클라이언트 오류) |
| 422 `APP_STORE_CONNECT_TOKEN_REJECTED` | Apple이 JWT를 받지 않음(Apple 401·403: 서명이 틀림, 키 ID·발급자 ID가 틀림, 키가 폐기됨, 키에 앱을 볼 권한이 없음) | 키 ID·발급자 ID·키 파일을 다시 넣게 한다 |
| 429 `APP_STORE_CONNECT_RATE_LIMITED` | 한 사용자가 10분에 10번 넘게 불렀다(아래), Apple 호출 한도(Apple 429) | 잠시 뒤 다시 |
| 502 | Apple이 응답하지 않거나(연결 5초·읽기 10초) 그 밖의 오류 | 잠시 뒤 다시 |

* 횟수 제한: Play Console 불러오기와 같은 방식으로 한 사용자가 10분에 10번까지 부를 수 있다(성공·실패를 가리지 않고 세고, `APP_STORE_CONNECT_TOKEN_INVALID`로 거절한 요청도 센다. `token`이 없거나 너무 긴 본문은 세지 않는다). Play Console 불러오기와는 따로 센다. 넘으면 Apple을 부르지 않고 429다. 서버 메모리에 세므로 서버를 다시 띄우면 비워지고 인스턴스가 여럿이면 인스턴스마다 따로 센다.
* 우리 쪽 설정이나 비밀 값은 없어 꺼진 상태(503)가 없다. Apple 주소만 `dearby.app-store-connect.api-base-url`(환경 변수 `DEARBY_APP_STORE_CONNECT_API_BASE_URL`)로 바꿀 수 있고, 로컬에서 가짜 서버로 확인할 때만 쓴다.

## GitHub 저장소

* `fullName`은 `소유자/저장소`다. 소유자는 영문·숫자로 시작하고 영문·숫자·`_`·`-`로 39자까지, 저장소는 영문·숫자·`.`·`_`·`-`로 100자까지다(`.`과 `..`은 안 된다). 틀리면 400이고 `detail`에 칸 이름(`gitHubRepositories[0].fullName`)이 붙는다.
* `repositoryRole`은 요청에서 받지 않는다. 보내도 읽지 않고, 모르는 값이어도 400이 아니다(2026-11-10 전에는 필수였고 사용자가 고른 값이었다). 응답의 `repositoryRole`은 서버가 정한 값이고 null일 수 있다(아래 "저장소의 역할").
* 한 프로젝트에 같은 저장소는 한 번만 넣는다. 대소문자를 무시하고 비교한다(`Doyun/Moa`와 `doyun/moa`는 같다).
* `verified`는 응답에만 있다. 서버가 역할을 확인한 저장소면 true다(아래 "저장소의 역할").
* `commitCount`·`issueCount`·`pullRequestCount`·`countedAt`도 응답에만 있다. 서버가 GitHub에서 센 기록이 있으면 붙고 없으면 null이다(아래 "기여 수"). `verified`와 따로 정한다.

## 확인 기록

2026-11-10(#82): 목록에서 골라 넣은 항목이 정말 그 목록에 있었는지를 서버가 안다. 클라이언트가 보낸 표시나 출처는 믿지 않는다.

* 서버가 바깥에서 목록을 받아 돌려주는 세 곳에서(기여 수 세기는 아래 "기여 수"), 돌려주는 항목마다 (사용자, 출처, 항목 키의 해시, 확인 시각)을 남긴다. 같은 항목을 다시 받으면 시각(GitHub는 `owned`도)만 새로 한다. 이름·번들 ID 같은 다른 칸은 남기지 않는다.
* 항목 키는 글자 그대로 남기지 않는다. 서버에는 HMAC-SHA256(서버 비밀, `사용자 id|출처|키`)의 hex 64자만 있다. 사용자가 고르지 않은 비공개 저장소 이름과 앱 목록이 DB에 글자로 남지 않게 하려는 것이다.
    * 서버 비밀은 새 환경 변수가 아니라 access token 서명 키(`JWT_KEY_PATH`)에서 용도 문자열로 갈라 쓴다(`HmacItemKeyHasher`). 서명 키를 바꾸면 그 전 기록은 맞지 않게 되고, 목록을 다시 받으면 된다.
* 기록은 7일만 둔다(`Retention.VERIFIED_ITEM`). 목록을 받은 뒤 프로젝트를 저장할 때까지만 필요해서다. 저장할 때 7일 안의 기록만 인정하고, 7일이 지난 기록은 하루 한 번 작업이 지운다. 사용자가 지우는 경로는 없다.

| 출처 | 남기는 곳 | 항목 키 | 붙는 값 |
| --- | --- | --- | --- |
| `PLAY_CONSOLE` | `POST /v1/related-apps/google-play` | `packageName`의 해시 | 관련 앱의 `appSource: "PLAY_CONSOLE"` |
| `APP_STORE_CONNECT` | `POST /v1/related-apps/app-store-connect` | `appId`(앱 번호)의 해시 | 관련 앱의 `appSource: "APP_STORE_CONNECT"` |
| `GITHUB` | `GET`·`POST /v1/social-links/github/repositories` | 소문자로 바꾼 `fullName`의 해시, 그리고 그 목록의 `owned` | 저장소의 역할 `OWNER`(아래 "저장소의 역할") |
| `GITHUB_CONTRIBUTION` | `POST /v1/social-links/github/contributions` | 소문자로 바꾼 `fullName`의 해시, `owned`, 숫자 셋 | 저장소의 역할과 기여 수(아래 "저장소의 역할"·"기여 수") |

* 만들기·고치기에서 서버가 본문의 항목마다 그 사용자의 7일 안 기록을 찾아 값을 정한다.
    * Google Play 앱: 주소의 패키지 이름이 `PLAY_CONSOLE` 기록에 있으면 `PLAY_CONSOLE`, 없으면 `LINK`. 패키지 이름은 대소문자를 가린다.
    * App Store 앱: 주소의 앱 번호가 `APP_STORE_CONNECT` 기록에 있으면 `APP_STORE_CONNECT`, 없으면 `LINK`. 나라는 보지 않는다.
    * 웹 주소는 늘 `LINK`다.
    * GitHub 저장소: 역할과 `verified`를 `GITHUB`(목록)와 `GITHUB_CONTRIBUTION`(세기) 기록으로 정한다(아래 "저장소의 역할").
* 목록은 받았는데 기록을 남기지 못하면(DB 오류) 목록은 그대로 200으로 돌려준다(1회용 인가 code가 이미 쓰였기 때문이다). 그때 받은 항목은 저장해도 `LINK`·false이고, 목록을 다시 받으면 붙는다. 서버 로그에는 건수와 예외 종류만 남는다. 사용자 행이 없는 토큰은 401이다.
* 기록은 사용자마다 따로다. 다른 사용자가 받은 목록의 항목은 내 프로젝트에서 확인 값이 되지 않는다.
* 목록을 받고 7일 안에 저장해야 값이 붙는다. 7일이 지났으면 목록을 다시 받는다. 직접 입력으로 저장한 뒤에 목록을 받았다면 7일 안에 그 프로젝트를 다시 저장(고치기)할 때 붙는다. 저장해 둔 다른 프로젝트는 스스로 바뀌지 않는다.
* 고치기(관련 앱): 이미 확인 값으로 저장한 앱이 본문에 그대로 있으면(같은 주소) 기록이 지워진 뒤에도 값을 그대로 둔다. 본문에서 빼면 지워지고, 다시 넣으면 기록으로 다시 정한다. 저장소는 아래 "저장소의 역할"의 고치기 규칙을 따른다.
* 프로젝트에 저장된 확인 값은 스스로 내려가지 않는다(시점 증명). 기록이 지워져도, 그 뒤 접근 권한을 잃어도 그대로다. 탈퇴한 계정의 기록도 7일 안에 지워진다([로그인 API](auth.md) "보관과 파기").
* 미리 보기(`GET /v1/related-apps/preview`)의 `appSource`는 늘 `LINK`다(기록을 보지 않는다).

### 증명 범위

확인 값이 말하는 것은 "그 시점에 그 계정·키로 그 항목에 접근할 수 있었다"까지다. 그 앱·저장소를 만든 사람이라는 증명이 아니다.

* `PLAY_CONSOLE`: 사용자가 인가한 구글 계정이 Play Console에서 그 앱에 접근할 수 있었다. 남의 개발자 계정에 초대받은 사람(마케팅·QA 권한 등)의 앱도 같은 값이다.
* `APP_STORE_CONNECT`: 사용자가 보낸 JWT를 Apple이 받아들였고 그 키가 그 앱을 볼 수 있었다. 서버는 서명을 확인하지 못하고 Apple이 확인한다. 팀 키를 건네받은 사람도 같은 값이다.
* `GITHUB`: 공개 목록(GET)은 연결한 GitHub 계정의 공개 저장소 목록에 있었다는 것, 가져오기(POST)는 연결한 계정과 Dearby GitHub App이 함께 접근할 수 있었다는 것이다. 포크도 포함된다. `OWNER`는 저장소의 소유 계정이 연결한 계정이었다는 것까지다(조직 저장소는 관리자여도 `OWNER`가 아니다). `CONTRIBUTOR`는 그 계정으로 이어진 커밋이나 그 계정이 작성한 PR이 하나라도 있었다는 것까지다(PR이 병합됐는지, 기여의 크기는 보지 않는다).
* 확인 값은 주소(패키지 이름·앱 번호)와 저장소 이름에 묶이고 앱 이름에는 묶이지 않는다. Google Play 앱과 공개 조회되지 않는 App Store 앱의 `name`은 사용자가 넣은 값 그대로다(콘솔 목록의 이름과 같은지 보지 않는다).
* 저장소의 `verified`는 "서버가 그 역할을 GitHub 기록으로 확인했다"이다. 목록에 있었다는 것만으로는 true가 되지 않는다.
* 지금도 접근할 수 있는지는 말하지 않는다. 권한을 잃거나 GitHub 연결을 끊거나 다른 GitHub 계정으로 다시 연결해도 저장한 값은 남는다. GitHub 연결을 끊으면 그 계정으로 받은 저장소 목록과 기여 수의 기록(`GITHUB`·`GITHUB_CONTRIBUTION`)은 바로 지운다(다른 계정으로 다시 연결한 뒤 옛 계정의 값이 섞이지 않게). 앱 콘솔의 기록은 받은 지 7일까지 새 저장에 쓰인다.
* 사용자가 직접 입력한 주소·이름이 그 뒤에 받은 목록과 맞아도 값이 붙는다. 목록 화면에서 골랐는지는 서버가 알 수 없고 알 필요도 없다(목록에 있었다는 사실은 같다).

## 저장소의 역할

2026-11-10 사용자 결정(#84): 저장소에서 내 역할(소유자·기여자)은 사용자가 고르지 않는다. 프로젝트를 만들거나 고칠 때 서버가 그 사용자의 7일 안 기록으로 정한다. 본문의 `repositoryRole`은 읽지 않는다.

| 역할 | 언제 |
| --- | --- |
| `OWNER` | 저장소의 소유 계정이 그 사용자가 연결한 GitHub 계정이다. 근거는 목록 기록(`GITHUB`)의 `owned`, 또는 세기 기록(`GITHUB_CONTRIBUTION`)의 `owned`(세기에서 그 저장소가 보였고 `fullName`의 소유자 부분이 연결한 계정의 지금 이름과 같다, 대소문자 무시) |
| `CONTRIBUTOR` | 소유자가 아니고 세기 기록의 `commitCount`나 `pullRequestCount`가 1 이상이다 |
| null(역할 없음) | 소유자가 아니고 세기 기록의 `commitCount`와 `pullRequestCount`가 둘 다 숫자 0이다(이슈만 있는 경우 포함). 새로 넣는 저장소는 기록으로 알 수 없을 때도 null이다 |

* `verified`는 "서버가 역할을 확인했다"이다. 위 규칙으로 역할이 정해진 저장소만 true다. 목록에는 있었지만 기여가 없어 역할이 null인 저장소는 false다(#82의 "목록에 있었다"에서 뜻을 바꿨다).
* 조직 저장소는 조직이 소유자라 `OWNER`가 되지 않는다. 조직의 관리자인지는 보지 않는다. 커밋이나 PR이 있으면 `CONTRIBUTOR`다.
* 세기 기록이 없으면 기여했는지 알 수 없다. 그때는 목록 기록에서 소유자였으면 `OWNER`(`verified` true)이고, 아니면 새로 넣는 저장소는 역할이 null이다. 그래서 남의 저장소나 조직 저장소는 세어야(`POST /v1/social-links/github/contributions`) 역할이 붙는다.
* 직접 입력한 공개 저장소도 세면 판정된다: 내 계정의 저장소면 `OWNER`, 남의 저장소에 커밋이나 PR이 있으면 `CONTRIBUTOR`.
* 고치기: 본문에 그대로 있는 저장소(같은 이름)는
    * 7일 안의 기록으로 `OWNER`나 `CONTRIBUTOR`가 정해지면 그 역할로 바꾼다(`verified` true).
    * 세기 기록의 커밋 수와 PR 수가 둘 다 숫자 0이면 역할을 null로 내린다(`verified` false). "세어 보니 없다"일 때만 내린다.
    * 그 밖은 모르는 것이라 저장된 역할과 `verified`를 그대로 둔다: 세기 기록이 없다, 커밋 수나 PR 수를 얻지 못했다(null). 숫자를 얻지 못한 세기가 확인된 역할을 내리지 않는다. 목록 기록만으로도(소유자가 아니면) 저장된 값을 바꾸지 않는다: 기여했는지를 목록은 말해 주지 않는다.
* 옛 데이터: 이 결정 전에 저장한 프로젝트에는 사용자가 고른 역할이 남아 있다. 그때의 `verified`는 "목록에 있었다"는 뜻이었으므로 V20이 이미 저장된 저장소의 `verified`를 모두 false로 내렸다(역할 값은 그대로 둔다). 기록 없이 고치면 그대로 유지되고, 다시 세고(또는 목록을 받고) 고치면 위 규칙으로 붙는다. 그래서 역할이 있는데 `verified`가 false인 저장소는 사용자가 고른 옛 값이다.
* 역할은 저장한 때의 값이다(시점 값). 그 뒤 저장소를 넘기거나 계정 이름을 바꿔도 스스로 바뀌지 않는다.
* 한계: 넘겼거나(transfer) 이름을 바꾼 저장소는 새 이름으로 넣어야 한다. GitHub는 옛 주소를 새 주소로 넘겨 주지만(301) 서버의 세기는 그것을 따라가지 않고 옛 이름을 없는 저장소로 본다(숫자 null, 기록 없음, `importRequired`). 따라가면 옛 이름으로 지금은 남의 것인 저장소를 세고 소유자로 잘못 판정할 수 있어서다.
* 한계: 세기 기록의 `owned`는 이름 비교다. GitHub 계정 이름과 같은 이름의 조직은 있을 수 없어 조직 저장소가 `OWNER`가 되지는 않는다(GitHub에서 사용자와 조직은 이름 공간을 함께 쓴다. 이 문장은 docs.github.com에서 확인하지 않았다).

## 기여 수

2026-11-10 사용자 결정(#84): 프로젝트의 GitHub 저장소마다 주인이 한 커밋 수·이슈 수·PR 수를 둔다. 저장소 전체의 수가 아니라 주인이 연결한 GitHub 계정의 수다. 클라이언트가 보낸 숫자는 받지 않는다.

* 숫자는 `POST /v1/social-links/github/contributions`가 GitHub에서 받아 돌려주면서 서버에 기록한다([프로필 API](profile.md) "GitHub 기여 수"). 기록은 확인 기록과 같은 방식이다: `verified_items`에 (사용자, 출처 `GITHUB_CONTRIBUTION`, 소문자로 바꾼 `fullName`의 해시, 센 시각)과 숫자 셋을 두고 7일 뒤 지운다. 저장소 목록의 기록(`GITHUB`)과 출처를 나눴다. 세기 기록에는 그 저장소의 소유 계정이 연결한 계정이었는지(`owned`)도 남겨 역할을 정할 때 쓴다(직접 입력한 공개 저장소도 판정된다).
* 만들기·고치기에서 서버가 본문의 저장소마다 그 사용자의 7일 안 기록을 찾아(대소문자 무시) 숫자 셋과 `countedAt`(센 시각)을 붙인다. 기록이 없으면 null이다. 다른 사용자가 센 기록은 쓰이지 않는다.
* 숫자는 역할·`verified`와 따로 저장된다. 다만 센 기록이 역할을 정하는 근거다(아래 "저장소의 역할"): 이슈만 있고 커밋과 PR이 0이면 숫자는 있어도 역할은 null이고 `verified`는 false다.
* 고치기: 본문에 그대로 있는 저장소(같은 이름)는 새 기록이 없으면 저장한 숫자와 `countedAt`을 그대로 둔다. 7일 안에 다시 센 기록이 있으면 기록에 숫자가 있는 칸만 그 숫자로 바꾸고 `countedAt`을 기록의 센 시각으로 바꾼다. null은 이전 숫자를 덮지 않는다: 기록에 없는 칸은 저장한 숫자를 그대로 둔다. 기록도 같은 규칙이라(다시 셀 때 얻지 못한 칸은 앞서 기록한 숫자가 남는다. 다만 앞선 기록이 7일을 지났으면 그 숫자는 버리고 null로 둔다. 프로젝트에 이미 저장된 숫자는 기록의 나이와 관계없이 유지한다) 세 칸이 서로 다른 때에 센 숫자일 수 있고, `countedAt`은 그 가운데 가장 늦게 숫자가 들어온 시각이다. 세 칸을 모두 얻지 못한 세기는 기록도 저장한 숫자도 `countedAt`도 바꾸지 않는다. 본문에서 빼면 지워지고, 다시 넣으면 기록으로 다시 정한다.
* 세고 7일 안에 저장해야 붙는다. 저장해 둔 다른 프로젝트는 스스로 바뀌지 않는다. 숫자를 새로 하려면 다시 세고 그 프로젝트를 다시 저장한다.
* V20 전에 저장한 저장소와 세지 않은 저장소는 넷 다 null이다.
* `countedAt`은 다른 시각 칸처럼 서버 시간대의 offset이 붙은 ISO 8601이다.

숫자가 말하는 것과 한계:

* 시점 값이다. 센 시각의 숫자이고 그 뒤 GitHub에서 늘거나 줄어도 스스로 바뀌지 않는다. GitHub의 기여자 목록 자체도 몇 시간 전 값일 수 있다("This endpoint may return information that is a few hours old", [Repositories](https://docs.github.com/en/rest/repos/repos#list-repository-contributors)).
* 커밋 수는 GitHub 기여자 목록(`GET /repos/{owner}/{repo}/contributors`)의 값이다. 기본 브랜치에 들어간 커밋만 세고, 다른 브랜치에만 있는 커밋은 빠진다(GitHub 화면의 Contributors와 같은 기준으로 보이지만 이 문장은 위 문서에 없어 실제 GitHub로 확인하지 못했다).
* GitHub는 커밋을 작성자 이메일로 계정에 잇는다("GitHub identifies contributors by author email address"). 커밋의 이메일이 그 GitHub 계정에 연결돼 있지 않으면 그 커밋은 빠진다. 서버는 기여자 목록을 커밋이 많은 순서로 앞 300명까지만 보고 그 안에 없으면 수를 모르는 것으로 둔다(null). 저장소의 작성자 이메일이 500개를 넘으면 GitHub가 앞 500개만 계정으로 이어 준다("only the first 500 author email addresses in the repository link to GitHub users").
* 이슈 수·PR 수는 그 계정이 작성자인 것의 개수다(열린 것과 닫힌 것 모두). 댓글·리뷰·병합한 수가 아니다. PR이 병합됐는지도 보지 않는다.
* 연결한 GitHub 계정 기준이다. GitHub 연결을 끊으면 센 기록은 바로 지워지고 프로젝트에 저장한 숫자는 남는다. 다른 계정으로 다시 연결해 세면 새 계정의 숫자만 기록된다.
* 0은 "세어 보니 없다"이고 null은 "세지 않았거나 얻지 못했다"이다.

## 오류

| 상태 | 언제 |
| --- | --- |
| 400 | Play Console 불러오기의 `GOOGLE_PLAY_CODE_INVALID`·`GOOGLE_PLAY_SCOPE_MISSING`(위 "Play Console에서 불러오기"), App Store Connect 불러오기의 `APP_STORE_CONNECT_TOKEN_INVALID`(위 "App Store Connect에서 불러오기") |
| 400 | 읽을 수 없는 본문(틀린 연·월, 모르는 열거 값, UUID가 아닌 `iconUploadId`), 형식이 틀린 칸(`detail`에 칸 이름), 끝이 시작보다 앞선 기간, 틀린 관련 앱 주소, 이름이 없는 Google Play·웹 앱과 App Store에서 찾지 못한 앱, 같은 앱·저장소를 두 번 넣음, 두 앱에 같은 `iconUploadId`, UUID가 아닌 `projectId` |
| 400 | `UPLOAD_NOT_FOUND`·`UPLOAD_MISMATCH`: 아이콘 업로드를 붙이지 못함([업로드 API](uploads.md) "붙이기 실패") |
| 401 | access token 없음·잘못됨·만료, 지워진 계정으로 만들기 |
| 403 | 역할(USER)이 없는 토큰, 다른 사용자의 프로젝트 보기·고치기·지우기, `GOOGLE_PLAY_ACCESS_DENIED` |
| 404 | 없는 프로젝트 |
| 409 | `PROJECT_LIMIT_REACHED`: 지우지 않은 프로젝트가 이미 20개인데 만들기 |
| 422 | `APP_STORE_CONNECT_TOKEN_REJECTED`: Apple이 JWT를 받지 않음 |
| 429 | `GOOGLE_PLAY_RATE_LIMITED`, `APP_STORE_CONNECT_RATE_LIMITED` |
| 502 | App Store 공개 조회가 2xx가 아닌 응답을 주거나 응답하지 않음, Play Console 불러오기에서 구글 실패, App Store Connect 불러오기에서 Apple 실패, 아이콘을 붙이다 저장소 호출 실패(같은 `iconUploadId`로 다시 보내도 된다) |
| 503 | `PROVIDER_DISABLED`: Play Console 불러오기 설정이 비어 있음 |
| 503 | `STORAGE_DISABLED`: `iconUploadId`를 보냈는데 이 서버에 파일 저장소 설정이 없음 |

## 저장

`V5__project.sql`이 만들고 `V14__soft_delete.sql`이 `deleted_at`을 더했다. `V19__verified_items.sql`이 확인 기록 표와 `app_source`의 콘솔 값, 저장소의 `verified`를 더했다(그 전에 저장한 앱은 `LINK`, 저장소는 false 그대로다). `V20__github_contributions.sql`이 확인 기록 표와 저장소에 기여 수 칸을 더하고(그 전에 저장한 저장소는 null 그대로다) 저장소의 역할을 null일 수 있게 했다. 이름은 snake_case로 쓴다.

* `projects`: 주인(`user_id`, 사용자를 지우면 함께 지워진다), 이름, 작업 기간(`period_from`·`period_to`, 그달 1일의 date), 목록 순서(`position`), 만든·고친 시각, 지운 시각(`deleted_at`).
* 탈퇴한 계정의 프로젝트는 그대로 두고(탈퇴하면 로그인 연결이 끊겨 그 계정으로 로그인하지 못한다) 탈퇴 30일 뒤 하루 한 번 작업이 지운다.
* `project_related_apps`: 프로젝트 안 순서(`position`)가 키다. 링크 종류·플랫폼·주소·이름·아이콘 주소·개발자·출시·넣은 방법(`app_source`).
* `project_github_repositories`: 프로젝트 안 순서(`position`)가 키다. `full_name`·`repository_role`(V20부터 null일 수 있다)·`verified`, 기여 수 `commit_count`·`issue_count`·`pull_request_count`와 센 시각 `counted_at`(넷 다 null일 수 있다).
* `verified_items`: 확인 기록. (`user_id`, `verified_source`, `item_key`)가 키다. `verified_source`는 `PLAY_CONSOLE`·`APP_STORE_CONNECT`·`GITHUB`·`GITHUB_CONTRIBUTION`, `item_key`는 키의 해시(hex 64자)이고 평문은 없다, `owned`(`GITHUB`와 `GITHUB_CONTRIBUTION`, 앱은 null), `commit_count`·`issue_count`·`pull_request_count`(`GITHUB_CONTRIBUTION`만, 얻지 못한 칸과 나머지 출처는 null), `verified_at`(`GITHUB_CONTRIBUTION`은 센 시각). 확인 시각에서 7일 뒤 지우고 사용자를 지우면 함께 지워진다. 프로젝트와는 이어져 있지 않다(프로젝트를 지워도 기록은 남는다).
* 배포 메모: V19 뒤에 콘솔 값이 저장된 상태에서 앱만 V19 전 버전으로 되돌리면 그 버전이 `PLAY_CONSOLE`·`APP_STORE_CONNECT`를 읽지 못해 그 프로젝트의 조회가 실패한다. 되돌리기 전에 값을 `LINK`로 돌린다(확인 값은 사라지고, 다시 올린 뒤 목록을 받아 저장하면 붙는다. `verified` 칸과 `verified_items` 표는 옛 버전이 읽지 않아 그대로 둬도 된다).

    ```sql
    update project_related_apps set app_source = 'LINK' where app_source <> 'LINK';
    ```

* V20 뒤에 역할이 null인 저장소가 저장된 상태에서 앱만 V20 전 버전으로 되돌리면 그 버전이 null 역할을 읽지 못해 그 프로젝트의 조회가 실패한다. 되돌리기 전에 `update project_github_repositories set repository_role = 'CONTRIBUTOR' where repository_role is null;`처럼 값을 채운다. 옛 버전은 새 칸과 `GITHUB_CONTRIBUTION` 행을 읽지 않고, 옛 버전으로 프로젝트를 고치면 저장소 행을 다시 넣으면서 그 프로젝트의 기여 수가 null이 된다.

* 고치기는 프로젝트 행을 잠근 뒤 관련 앱·저장소를 지우고 다시 넣는다. 아이콘 업로드가 있으면 그 저장을 먼저 해 보고 되돌린 뒤(상한·지워진 프로젝트를 미리 안다) 트랜잭션 밖에서 붙이고 다시 저장한다([업로드 API](uploads.md) "붙이기"). App Store 조회와 확인 기록 찾기는 그 앞에서 한 번만 한다. 그래서 관련 앱·저장소에는 따로 id가 없고 API에도 내지 않는다.

## 2단계로 미룬 것

* App Store Connect로 불러온 앱의 출시·미출시 확인(#39), 첫 쪽(200개) 뒤의 앱 읽기. 불러온 앱이라는 값은 위 "확인 기록"으로 붙는다(#82)
* 확인 값을 다시 확인하기(지금도 접근할 수 있는지), 작성자 증명. 지금 값은 시점 증명이다(위 "증명 범위")
* 저장한 기여 수 스스로 새로 하기, 기본 브랜치 밖의 커밋·리뷰·댓글 세기. 지금 숫자는 센 시점의 값이다(위 "기여 수")
* 저장한 App Store 정보 새로고침(이름만 넣어 저장한 앱이 나중에 출시된 경우 포함)
* App Store 아이콘의 서버 저장(지금은 원격 주소). 직접 올리는 아이콘 바꾸기는 #130에서 했다
* Google Play 공개 정보 읽기
* 조직 저장소의 관리자 권한 보기(지금 조직 저장소는 `OWNER`가 되지 않는다), 저장할 때 GitHub에 다시 물어 확인하기. 지금 역할은 7일 안의 목록·세기 기록으로 정한다(위 "저장소의 역할")
* 다른 사람에게 보이기는 명함으로 한다: 명함에 담은 프로젝트만 그 명함을 받은 사람에게 이 문서의 프로젝트 모양으로 보인다([명함 건네기 API](card-exchange.md) "받은 사람에게 보이는 것", V52). `GET /v1/projects/{projectId}`는 여전히 주인만 된다
