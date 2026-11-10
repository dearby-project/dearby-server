# 업로드 API

2026-11-09 사용자 결정: 파일은 미리 서명한 주소(presigned URL)로 클라이언트가 저장소에 바로 올린다. 서버는 파일 내용을 중계하지 않는다. 저장소는 AWS S3이고 개발과 운영은 버킷을 나눈다(같은 날 사용자 결정 "S3적용하자 그냥", 개발에도 로컬 저장소를 띄우지 않는다). 서버는 S3 호환 저장소면 설정만 바꿔 끼울 수 있다. 이미지·파일을 받는 곳에 모두 이 방식을 쓴다.

업로드는 다른 도메인과 따로 둔 도메인이다(`domain/upload`, `application/upload`, adaptor의 저장소 구현·컨트롤러). 파일을 받는 도메인(조직 로고 등)이 upload를 한 방향으로 부르고 upload는 그 도메인들을 모른다.

1단계(fixabley/dearby-server#37)는 공통 기반이다: 올릴 주소 받기, 저장소 구현, 붙일 때 확인하는 서버 기능. 실제 칸(조직 로고, 관련 앱 아이콘 등)에 붙이는 일은 2단계다.

## 흐름

1. 클라이언트가 `POST /v1/uploads`로 용도·종류·크기를 보내고 업로드 id와 PUT 주소, 보낼 헤더를 받는다.
2. 그 주소로 파일을 그대로 PUT한다. 서버를 거치지 않는다.
3. 파일을 받는 API(2단계, 예: 조직 고치기)에 업로드 id를 보낸다. 그 도메인의 서버 코드가 `UploadService.attach`로 파일을 확인해 붙이고 돌려받은 키나 주소를 저장한다.

붙이지 않은 파일은 저장소의 수명 규칙이 지운다. 서버는 업로드 기록을 DB에 두지 않는다(아래 "키").

1단계에는 3번의 API가 아직 없다. 웹은 1·2번을 먼저 만들 수 있지만 올린 파일은 어디에도 붙지 않고 하루쯤 뒤 지워진다. 끝까지 이어지는 것은 2단계가 합쳐진 뒤다.

## 공통

* 기본 경로·JSON 이름·오류 본문은 [로그인 API](auth.md) "공통"과 같다.
* 주소 받기는 로그인 사용자(USER)만 한다. 토큰이 없으면 401이고 `WWW-Authenticate: Bearer` 헤더가 붙는다.
* 본문은 인가보다 먼저 읽으므로 읽을 수 없는 본문(빠진 칸, 모르는 `purpose`)은 토큰이 없어도 400이다.
* 저장소 설정이 없는 환경에서는 503 `STORAGE_DISABLED`다. 서버는 그대로 뜬다.

## 엔드포인트

| 메서드·경로 | 인가 | 요청 | 성공 응답 |
| --- | --- | --- | --- |
| POST /v1/uploads | USER | `{purpose, contentType, size}` | 201 `{id, method, url, headers, expiresAt}` |

## 올릴 주소 받기: POST /v1/uploads

```json
{"purpose": "ORGANIZATION_LOGO", "contentType": "image/png", "size": 48213}
```

* `purpose`: 아래 "용도"의 이름. 대문자 이름 그대로 쓴다.
* `contentType`: 아래 "종류"의 MIME 이름. 그 용도가 받지 않는 종류면 400 `UPLOAD_TYPE_NOT_ALLOWED`다.
* `size`: 올릴 파일의 바이트 수. 0 이하면 400, 그 용도의 최대보다 크면 400 `UPLOAD_TOO_LARGE`다.

성공하면 201을 준다.

```json
{"id": "22e233da-3c61-487e-93d6-ae7a85d61f62", "method": "PUT", "url": "https://dearby-uploads-dev.s3.ap-northeast-2.amazonaws.com/tmp/organization-logos/…?X-Amz-Algorithm=AWS4-HMAC-SHA256&…", "headers": {"content-type": "image/png"}, "expiresAt": "2026-11-09T04:09:32.996483Z"}
```

| 칸 | 뜻 |
| --- | --- |
| `id` | 업로드 id. 파일을 받는 API에 보낸다 |
| `method` | 늘 `PUT` |
| `url` | 올릴 주소. 키는 서버가 정한다 |
| `headers` | PUT에 그대로 붙일 헤더(지금은 `content-type` 하나). `Host`·`Content-Length`는 HTTP 클라이언트가 채우므로 싣지 않는다 |
| `expiresAt` | 주소가 끝나는 시각(기본 5분 뒤). 지나면 저장소가 403으로 거절한다 |

## 파일 올리기: PUT {url}

* 본문은 파일 바이트 그대로다(multipart가 아니다). 길이는 신청한 `size`와 같아야 하고 `headers`를 그대로 붙인다.
* 종류(`Content-Type`)와 크기(`Content-Length`)는 서명에 들어 있다. 다른 값으로 보내면 저장소가 서명이 맞지 않는다며 거절한다(403, 크기가 어긋나면 400일 수도 있다. 실제 S3로는 확인하지 못했다).
* 성공은 200이고 본문이 비어 있다. 읽을 값은 없다. 파일을 받는 API에 보내는 것은 `POST /v1/uploads`가 준 `id`다.
* 주소가 살아 있는 동안 같은 주소로 다시 올리면 덮어쓴다. 붙이기 전에 바뀐 파일은 붙이기가 알아채 거절한다(아래 "붙이기"). 붙인 뒤라도 주소가 살아 있는 동안은 같은 사용자가 다시 올릴 수 있고, 같은 업로드 id를 한 번 더 붙이면 공개 파일을 덮어쓴다(그래서 파일을 받는 도메인은 업로드 id를 한 번만 받는다).
* 이 PUT은 저장소(S3)로 가는 요청이다. `Authorization` 헤더와 쿠키를 붙이지 않는다. `headers`에 없는 헤더도 붙이지 않는다(`x-amz-` 헤더는 서명에 없으면 저장소가 거절하고, `Cache-Control`·`Content-Disposition` 같은 헤더는 파일 정보로 저장될 수 있다). `Content-Length`는 브라우저와 HTTP 클라이언트가 본문에서 채운다.

```sh
curl -X PUT -H 'content-type: image/png' --data-binary @logo.png "$url"
```

## 클라이언트 구현 순서

웹은 아래 순서로 만든다. 앱도 같다. 다만 앱은 본문을 길이를 아는 데이터(바이트 배열, 파일)로 보낸다. `Content-Length`가 서명에 들어 있어 길이를 모르는 스트림 본문(chunked)은 저장소가 거절한다.

1. 파일을 고르면 `contentType`(`file.type`)과 `size`(`file.size`)를 잰다. 종류가 png·jpeg·webp가 아니면(HEIC 포함, `file.type`이 빈 문자열인 경우도) 서버에 묻지 말고 JPEG 등으로 바꾸거나 막는다. 크기는 아래 "용도"의 최대보다 크면 미리 줄이거나 막는다. 프로그램 커버·로고는 이미지 크기(가로·세로)를 클라이언트가 재서 따로 보낸다(서버는 이미지를 열지 않는다).
2. `POST /v1/uploads`를 부른다(오류는 아래 "오류"). 이 서버는 CORS 헤더를 주지 않으므로(`OPTIONS`에 `Access-Control-Allow-Origin`이 없다) 브라우저가 직접 부르지 못한다. 웹은 자기 서버 쪽(토큰을 쥔 BFF)에서 부르고, 받은 `id`·`url`·`headers`·`expiresAt`만 브라우저에 넘긴다.
3. 브라우저가 `PUT {url}`로 파일을 올린다.
4. 200이면 파일을 받는 API(2단계)에 `id`를 보낸다. 올린 뒤 하루 안에 보낸다(수명 규칙이 1~2일 뒤 지운다).
5. 파일 하나에 업로드 id 하나다. 파일을 바꾸면 처음부터 다시 받는다. 붙인 `id`는 다시 보내지 않는다(받는 쪽이 한 번만 받는다).

```js
// 브라우저 쪽. ticket은 BFF가 POST /v1/uploads로 받아 넘긴 값
const response = await fetch(ticket.url, {
  method: ticket.method, // 늘 PUT
  headers: ticket.headers, // {"content-type": "image/png"} 그대로
  body: file, // File 또는 Blob. 길이는 신청한 size와 같다
  credentials: 'omit',
})
if (!response.ok) {
  // 아래 "올리기 실패"를 본다
}
```

진행률이 필요하면 `fetch` 대신 `XMLHttpRequest`의 `upload.onprogress`를 쓴다. 헤더와 본문 규칙은 같다.

### 올리기 실패

PUT은 서버가 아니라 S3의 응답이다. 본문은 JSON이 아니라 XML이다.

| 결과 | 뜻 | 할 일 |
| --- | --- | --- |
| 403 | 주소가 만료됐다(`expiresAt` 이후에 시작함), 신청과 다른 종류·크기로 보냈다, 서명에 없는 헤더를 보냈다 | 새 `POST /v1/uploads`부터 다시 한다 |
| 상태 없이 네트워크 오류(`TypeError: Failed to fetch`) | 연결이 끊겼거나, 저장소의 CORS가 이 웹 출처를 허용하지 않는다(콘솔에 CORS 오류가 찍힌다) | 연결 문제면 다시 시도. CORS면 서버 담당에게 버킷 CORS에 이 출처를 더해 달라고 한다 |
| 5xx | 저장소의 일시 오류 | 주소가 살아 있으면 같은 주소로 다시, 아니면 새 주소 |

## 오류

`POST /v1/uploads`의 오류다. 붙이기의 오류는 "붙이기"의 표에 있다.

| 상태 | code | 언제 |
| --- | --- | --- |
| 400 | | 읽을 수 없는 본문(칸 빠짐, 모르는 `purpose`, `size`가 숫자가 아님), `size`가 0 이하 |
| 400 | `UPLOAD_TYPE_NOT_ALLOWED` | 그 용도가 받지 않는 종류(`detail`에 허용 종류). 파일을 바꾸거나 변환한다 |
| 400 | `UPLOAD_TOO_LARGE` | 그 용도의 최대보다 큼(`detail`에 최대 MB). 줄여서 다시 한다 |
| 401 | | 토큰이 없거나 잘못됐거나 만료됨. 토큰을 refresh한 뒤 다시 한다 |
| 403 | | USER 역할이 없는 토큰 |
| 503 | `STORAGE_DISABLED` | 이 서버에 저장소 설정이 없음. 올리기 기능을 막고 "지금은 올릴 수 없습니다"를 보인다. 앱의 `PROVIDER_DISABLED`와 같은 취급이지만 코드는 다르다 |

## CORS

* 저장소(S3 버킷)의 CORS가 정한다. 이 서버의 설정이 아니다. 버킷의 CORS 규칙에 브라우저의 출처(스킴·호스트·포트까지 글자 그대로, 예: 개발 `http://localhost:3000`)가 `AllowedOrigins`에 있고, `AllowedMethods`에 `PUT`, `AllowedHeaders`에 `content-type`이 있어야 한다. 값은 [README](../../README.md) "파일 저장소(AWS S3)" 4번에 있다.
* 브라우저는 PUT 전에 `OPTIONS` 사전 요청을 보낸다. S3가 버킷 규칙으로 답하며 서명이 필요 없다.
* 개발·운영 버킷이 나뉘어 있어 개발 버킷에는 개발 출처만 있다. 웹 개발 서버 포트나 미리보기 주소가 다르면 그 출처를 버킷 CORS에 더해야 한다.
* 앱(iOS·Android)은 브라우저가 아니어서 CORS와 관계없다.

## 용도

메인 시안에서 이미지를 받는 칸이다. 모두 누구나 보는 이미지라 붙이면 공개 접두어로 옮긴다.

| `purpose` | 칸(시안) | 종류 | 최대 |
| --- | --- | --- | --- |
| `PROFILE_IMAGE` | 프로필 사진(㉗-b 사진 바꾸기) | png·jpeg·webp | 5MB |
| `PROGRAM_COVER` | 프로그램 커버(공식 프로그램, ㉙-b2 직접 개설의 커버 추가) | png·jpeg·webp | 5MB |
| `PROGRAM_LOGO` | 프로그램 로고 | png·jpeg·webp | 2MB |
| `ORGANIZATION_LOGO` | 조직 로고(⑦) | png·jpeg·webp | 2MB |
| `APP_ICON` | 프로젝트 관련 앱 아이콘(㉙-u9 Google Play 앱의 아이콘 바꾸기) | png·jpeg·webp | 2MB |

MB는 1024×1024바이트다. 서버는 이미지를 줄이거나 다시 인코딩하지 않으므로 클라이언트가 보이는 크기에 맞춰 줄여 올린다.

관리자만 보는 증빙 파일(시안 ㉙-f 단계 증빙 "이미지·PDF 5MB까지", ㉙-u9 프로젝트 참여 증빙)은 아직 용도에 없다. 누구나 읽는 공개 접두어에 둘 수 없어 비공개 접두어와 읽기용 서명 주소가 필요하므로 그 도메인을 만들 때 더한다.

## 종류

| `contentType` | 확장자 | 파일 앞부분(시그니처) |
| --- | --- | --- |
| `image/png` | png | `89 50 4E 47 0D 0A 1A 0A` |
| `image/jpeg` | jpg | `FF D8 FF` |
| `image/webp` | webp | `RIFF`, 길이 4바이트, `WEBP` |

SVG는 스크립트를 담을 수 있어 받지 않는다. iPhone 사진의 기본 형식인 HEIC도 받지 않으니 앱이 JPEG로 바꿔 올린다.

## 붙이기(서버 기능, 2단계에서 씀)

파일을 받는 도메인의 서비스가 `UploadService.attach(userId, uploadId, purpose)`를 부른다. HTTP 경로는 없다.

1. 그 사용자·용도·업로드 id로 임시 키를 다시 만든다. 다른 사람이 받은 id나 다른 용도로 받은 id면 그런 파일이 없다.
2. 저장소의 파일이 있는지, 실제 종류(`Content-Type`)가 그 용도에 허용되는지, 크기가 1바이트 이상 최대 이하인지, 파일 앞부분이 그 종류의 시그니처인지 본다. 시그니처는 앞 12바이트의 형식만 보므로 이미지 전체가 온전한지는 확인하지 않는다. 종류·크기는 서명에 넣었지만 저장소가 서명한 헤더를 지키는지에 기대지 않고 여기서 다시 본다.
3. 앞부분을 읽는 것도 공개 키로 복사하는 것도 1번에서 확인한 판(eTag)일 때만 한다. 확인하는 사이에 같은 주소로 다른 파일을 올려 바꿔치기하지 못하게 하려는 것이다. 복사는 올릴 때 사용자가 붙였을 수 있는 다른 헤더(`Cache-Control`·`Content-Disposition` 등)를 가져가지 않고 종류만 확인한 값으로 새로 정한다. 그런 다음 임시 파일을 지운다.
4. 공개 키와 누구나 읽는 주소를 돌려준다.

| 실패 | 응답 | 임시 파일 |
| --- | --- | --- |
| 파일이 없다(올리지 않음, 다른 사람·다른 용도의 id, 이미 붙임, 수명 규칙으로 지워짐) | 400 `UPLOAD_NOT_FOUND` | 없음 |
| 종류·크기·시그니처가 맞지 않거나 확인하는 사이에 바뀌었다 | 400 `UPLOAD_MISMATCH` | 지운다 |
| 저장소 호출 실패(확인·복사 중) | 502 | 그대로 |

붙인 뒤 임시 파일 지우기가 실패해도 붙이기는 성공이다(남은 임시 파일은 수명 규칙이 지운다). 붙인 직후에는 임시 파일이 없어 다시 붙을 파일이 없지만, 올릴 때 받은 주소가 살아 있는 동안(기본 5분) 같은 사용자가 다시 올리면 임시 파일이 다시 생기고 같은 업로드 id의 두 번째 붙이기가 공개 파일(키가 업로드 id로 정해진다)을 덮어쓴다. 그래서 파일을 받는 도메인은 한 업로드 id를 한 번만 붙인다. 파일을 받는 도메인은 attach를 저장 직전에 부른다. 그 뒤 자원 저장이 실패하면 공개 파일 하나가 어디에도 쓰이지 않고 남는다.

## 저장소

### 키

| 접두어 | 키 | 읽기 | 정리 |
| --- | --- | --- | --- |
| `tmp/` | `tmp/{용도 경로}/{사용자 id}/{업로드 id}` | 서명 주소로 올리기만 한다 | 수명 규칙: 만든 지 1일 뒤 지운다 |
| `public/` | `public/{용도 경로}/{업로드 id}.{확장자}` | 누구나(익명 GET) | 지우지 않는다(바뀐 파일 정리는 2단계) |

용도 경로는 `profile-images`·`program-covers`·`program-logos`·`organization-logos`·`app-icons`다. 키는 서버가 만들어 사용자가 경로를 고르지 못한다. 공개 키에는 사용자 id를 넣지 않는다.

업로드 기록을 DB에 두지 않는 이유: 임시 키에 용도·사용자·업로드 id가 들어 있어 붙일 때 그 셋으로 주인과 용도를 가릴 수 있고, 붙지 않은 파일은 수명 규칙이 지우므로 지울 행이 생기지 않는다. 사용자별 업로드 횟수 제한처럼 기록이 필요해지면 그때 테이블을 둔다.

S3 수명 규칙은 날짜 단위이고 자정(UTC)에 맞춰 돌므로 실제로는 1~2일 뒤에 지워진다.

### 공개 읽기

공개 이미지는 공개 접두어(`public/`)를 익명으로 읽게 하고 `dearby.storage.public-base-url` 뒤에 키를 붙인 주소로 보여 준다. 로고·커버·프로필 사진은 원래 누구나 보는 이미지이고, 주소가 바뀌지 않아야 앱·웹·CDN이 캐시하고 그대로 저장할 수 있기 때문이다. 읽기용 서명 주소는 볼 때마다 서버가 서명해야 하고 몇 분 뒤 끝나 캐시와 공유 페이지에 맞지 않으므로 비공개 파일(증빙 등)에만 쓴다. 운영에서는 공개 주소를 CDN이나 사용자 도메인으로 바꾼다.

### 버킷 준비

버킷마다 아래를 설정하고 서버에는 그 버킷에만 닿는 IAM 키를 준다. 콘솔에서 하는 순서와 정책 JSON은 [README](../../README.md) "파일 저장소(AWS S3)"에 있다.

* 공개 읽기: `public/*`의 GetObject만 누구에게나 허용하는 버킷 정책
* 수명 규칙: `tmp/` 접두어를 1일 뒤 지우고, 올리다 만 멀티파트 업로드도 1일 뒤 지운다(지금은 멀티파트를 쓰지 않는다)
* CORS: 웹 출처의 PUT과 `content-type` 헤더를 허용한다

## 설정

`application.yaml` `dearby.storage`, 환경 변수 `STORAGE_*`. 버킷·키·공개 주소 가운데 하나라도 비면 업로드만 503이다.

| 환경 변수 | 뜻 |
| --- | --- |
| `STORAGE_ENDPOINT` | S3 API 주소. 비우면 AWS S3 기본 주소. 서명한 업로드 주소의 호스트가 되므로 클라이언트가 닿는 주소여야 한다 |
| `STORAGE_REGION` | 지역(기본 서울 `ap-northeast-2`, R2는 `auto`) |
| `STORAGE_BUCKET` | 버킷 |
| `STORAGE_ACCESS_KEY`·`STORAGE_SECRET_KEY` | 접근 키 |
| `STORAGE_PATH_STYLE` | 주소에 버킷을 경로로 넣는다. AWS S3는 `false`, 경로 방식만 받는 S3 호환 저장소만 `true` |
| `STORAGE_PUBLIC_BASE_URL` | 공개 접두어를 읽는 주소(버킷까지). 이 뒤에 키를 붙인다 |
| `STORAGE_UPLOAD_URL_TTL` | 업로드 주소 수명(기본 `5m`) |
