# 업로드 API

2026-11-09 사용자 결정: 파일은 미리 서명한 주소(presigned URL)로 클라이언트가 저장소에 바로 올린다. 서버는 파일 내용을 중계하지 않는다. 저장소는 S3 호환이면 무엇이든 설정만 바꿔 끼운다(개발은 compose의 MinIO, 운영은 따로 정한다). 이미지·파일을 받는 곳에 모두 이 방식을 쓴다.

업로드는 다른 도메인과 따로 둔 도메인이다(`domain/upload`, `application/upload`, adaptor의 저장소 구현·컨트롤러). 파일을 받는 도메인(조직 로고 등)이 upload를 한 방향으로 부르고 upload는 그 도메인들을 모른다.

1단계(fixabley/dearby-server#37)는 공통 기반이다: 올릴 주소 받기, 저장소 구현, 붙일 때 확인하는 서버 기능. 실제 칸(조직 로고, 관련 앱 아이콘 등)에 붙이는 일은 2단계다.

## 흐름

1. 클라이언트가 `POST /v1/uploads`로 용도·종류·크기를 보내고 업로드 id와 PUT 주소, 보낼 헤더를 받는다.
2. 그 주소로 파일을 그대로 PUT한다. 서버를 거치지 않는다.
3. 파일을 받는 API(2단계, 예: 조직 고치기)에 업로드 id를 보낸다. 그 도메인의 서버 코드가 `UploadService.attach`로 파일을 확인해 붙이고 돌려받은 키나 주소를 저장한다.

붙이지 않은 파일은 저장소의 수명 규칙이 지운다. 서버는 업로드 기록을 DB에 두지 않는다(아래 "키").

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
{"id": "22e233da-3c61-487e-93d6-ae7a85d61f62", "method": "PUT", "url": "http://127.0.0.1:9102/dearby-uploads/tmp/organization-logos/…?X-Amz-Algorithm=AWS4-HMAC-SHA256&…", "headers": {"content-type": "image/png"}, "expiresAt": "2026-11-09T04:09:32.996483Z"}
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
* 종류(`Content-Type`)와 크기(`Content-Length`)는 서명에 들어 있다. 다른 값으로 보내면 저장소가 서명이 맞지 않는다며 403으로 거절한다.
* 주소가 살아 있는 동안 같은 주소로 다시 올리면 덮어쓴다. 붙인 뒤에 다시 올린 파일은 붙지 않고 수명 규칙으로 지워진다.
* 웹은 저장소의 CORS 설정이 그 출처를 허용해야 한다(아래 "저장소").

```sh
curl -X PUT -H 'content-type: image/png' --data-binary @logo.png "$url"
```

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
2. 저장소의 파일이 있는지, 실제 종류(`Content-Type`)가 그 용도에 허용되는지, 크기가 1바이트 이상 최대 이하인지, 파일 앞부분이 그 종류의 시그니처인지 본다. 종류·크기는 서명에 넣었지만 저장소가 서명한 헤더를 지키는지에 기대지 않고 여기서 다시 본다.
3. 확인한 판(eTag)일 때만 공개 키로 복사하고 임시 파일을 지운다. 확인하는 사이에 같은 주소로 다른 파일을 올려 바꿔치기하지 못하게 하려는 것이다.
4. 공개 키와 누구나 읽는 주소, 크기를 돌려준다.

| 실패 | 응답 | 임시 파일 |
| --- | --- | --- |
| 파일이 없다(올리지 않음, 다른 사람·다른 용도의 id, 이미 붙임, 수명 규칙으로 지워짐) | 400 `UPLOAD_NOT_FOUND` | 없음 |
| 종류·크기·시그니처가 맞지 않거나 확인하는 사이에 바뀌었다 | 400 `UPLOAD_MISMATCH` | 지운다 |
| 저장소 호출 실패 | 502 | 그대로 |

붙인 업로드는 임시 파일이 없어 다시 붙일 수 없다. 파일을 받는 도메인은 attach를 저장 직전에 부른다. 그 뒤 자원 저장이 실패하면 공개 파일 하나가 어디에도 쓰이지 않고 남는다.

## 저장소

### 키

| 접두어 | 키 | 읽기 | 정리 |
| --- | --- | --- | --- |
| `tmp/` | `tmp/{용도 경로}/{사용자 id}/{업로드 id}` | 서명 주소로 올리기만 한다 | 수명 규칙: 만든 지 1일 뒤 지운다 |
| `public/` | `public/{용도 경로}/{업로드 id}.{확장자}` | 누구나(익명 GET) | 지우지 않는다(바뀐 파일 정리는 2단계) |

용도 경로는 `profile-images`·`program-covers`·`program-logos`·`organization-logos`·`app-icons`다. 키는 서버가 만들어 사용자가 경로를 고르지 못한다. 공개 키에는 사용자 id를 넣지 않는다.

업로드 기록을 DB에 두지 않는 이유: 임시 키에 용도·사용자·업로드 id가 들어 있어 붙일 때 그 셋으로 주인과 용도를 가릴 수 있고, 붙지 않은 파일은 수명 규칙이 지우므로 지울 행이 생기지 않는다. 사용자별 업로드 횟수 제한처럼 기록이 필요해지면 그때 테이블을 둔다.

S3 수명 규칙은 날짜 단위이고 자정(UTC)에 맞춰 돌므로 실제로는 1~2일 뒤에 지워진다. MinIO도 주기적으로 훑어 지운다.

### 공개 읽기

공개 이미지는 공개 접두어(`public/`)를 익명으로 읽게 하고 `dearby.storage.public-base-url` 뒤에 키를 붙인 주소로 보여 준다. 로고·커버·프로필 사진은 원래 누구나 보는 이미지이고, 주소가 바뀌지 않아야 앱·웹·CDN이 캐시하고 그대로 저장할 수 있기 때문이다. 읽기용 서명 주소는 볼 때마다 서버가 서명해야 하고 몇 분 뒤 끝나 캐시와 공유 페이지에 맞지 않으므로 비공개 파일(증빙 등)에만 쓴다. 운영에서는 공개 주소를 CDN이나 사용자 도메인으로 바꾼다.

### 버킷 준비

버킷 하나에 세 가지를 설정한다. 개발은 compose가 한 번에 준비한다([README](../../README.md) "로컬 실행").

* 공개 읽기: `public/*`의 GetObject를 누구에게나 허용하는 버킷 정책
* 수명 규칙: `tmp/` 접두어를 1일 뒤 지운다. 다 올리지 못한 멀티파트 업로드도 함께 정리하면 좋다(지금은 멀티파트를 쓰지 않는다)
* CORS: 웹 출처의 PUT과 `content-type` 헤더를 허용한다

S3·R2의 CORS 예(버킷 설정):

```json
[{"AllowedOrigins": ["https://dearby.example"], "AllowedMethods": ["PUT"], "AllowedHeaders": ["content-type"], "MaxAgeSeconds": 3000}]
```

MinIO는 버킷별 CORS 대신 서버 환경 변수 `MINIO_API_CORS_ALLOW_ORIGIN`으로 출처를 정한다.

## 설정

`application.yaml` `dearby.storage`, 환경 변수 `STORAGE_*`. 버킷·키·공개 주소 가운데 하나라도 비면 업로드만 503이다.

| 환경 변수 | 뜻 |
| --- | --- |
| `STORAGE_ENDPOINT` | S3 API 주소. 비우면 AWS S3 기본 주소. 서명한 업로드 주소의 호스트가 되므로 클라이언트가 닿는 주소여야 한다 |
| `STORAGE_REGION` | 지역(기본 `us-east-1`, R2는 `auto`) |
| `STORAGE_BUCKET` | 버킷 |
| `STORAGE_ACCESS_KEY`·`STORAGE_SECRET_KEY` | 접근 키 |
| `STORAGE_PATH_STYLE` | 주소에 버킷을 경로로 넣는다(MinIO `true`, S3·R2 `false`) |
| `STORAGE_PUBLIC_BASE_URL` | 공개 접두어를 읽는 주소(버킷까지). 이 뒤에 키를 붙인다 |
| `STORAGE_UPLOAD_URL_TTL` | 업로드 주소 수명(기본 `5m`) |
