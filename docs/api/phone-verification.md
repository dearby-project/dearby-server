# 휴대폰 인증 API

2026-11-11 사용자 요청(fixabley/dearby-server#164): 프로필 전화(연락처)를 새 번호로 바꿀 때 그 번호를 인증한다. 문자 발송과 코드 확인은 Firebase 전화 인증이 하고, 앱·웹은 인증을 마친 뒤 받은 Firebase ID 토큰을 이 서버에 보낸다. 서버는 토큰을 확인하고 토큰에 든 번호로 프로필 전화를 바꾼다.

* 공통 규칙(경로 `/v1`, JSON camelCase, 오류 본문 ProblemDetail과 `code`, Bearer 인증)은 [로그인 API](auth.md) "공통"과 같다.
* 연락처의 형식·공개 여부는 [프로필 API](profile.md) "연락처"에 있다. 이 문서는 전화를 바꾸는 길만 다룬다. 이메일은 [이메일 인증 API](email-verification.md)다.
* 웹·iOS·Android 모두 이 API 하나를 쓴다(2026-11-11 사용자 결정). 웹은 Firebase 웹 SDK와 reCAPTCHA로 문자를 받는다. 화면은 웹을 먼저 만든다(fixabley/dearby-web#160).
* 설정이 없으면 이 API만 503 `PHONE_VERIFICATION_DISABLED`이고 서버는 그대로 뜬다(아래 "설정"). 비밀 키는 필요 없다.

## 흐름

1. 앱·웹이 Firebase SDK로 번호를 넣고 문자로 받은 코드를 확인한다(Firebase 전화 로그인). Dearby 로그인과는 따로이고 Firebase 쪽 로그인 상태는 쓰지 않는다.
2. Firebase SDK에서 ID 토큰을 받아(`getIdToken()`) 곧바로 `POST /v1/profiles/me/phone-verifications`에 보낸다. 문자 인증을 마친 뒤 5분 안이어야 한다.
3. 서버가 토큰을 확인하면 프로필 전화가 토큰의 번호로 바뀌고 `verified: true`가 된다. 새 번호는 기존 전화의 공개 여부와 관계없이 비공개로 시작하고, 사용자가 고치기로 켠다(이메일과 같은 2026-11-11 결정).

## 엔드포인트

| 메서드·경로 | 인가 | 요청 | 성공 응답 |
| --- | --- | --- | --- |
| POST /v1/profiles/me/phone-verifications | USER | `{idToken}` | 200 MyProfile([프로필 API](profile.md)와 같은 모양) |

```json
{"idToken": "eyJhbGciOiJSUzI1NiIsImtpZCI6…"}
```

* 번호는 토큰의 `phone_number`만 믿는다. 본문의 다른 칸(번호 등)은 보지 않는다.
* 응답의 전화 연락처: `{"type": "phone", "value": "+821012345678", "externalId": null, "public": false, "verified": true}`.

## 토큰 확인

Firebase 문서 "서드파티 JWT 라이브러리로 ID 토큰 확인"의 항목과 이 서비스의 규칙을 본다. 하나라도 맞지 않으면 400 `PHONE_TOKEN_INVALID`다.

| 무엇 | 조건 |
| --- | --- |
| 서명 | RS256. 머리의 `kid`로 Google securetoken 공개 키를 고른다 |
| `exp` | 지나지 않음(60초 여유) |
| `iat` | 있고 미래가 아님(60초 여유) |
| `aud` | `FIREBASE_PROJECT_ID` |
| `iss` | `https://securetoken.google.com/{FIREBASE_PROJECT_ID}` |
| `sub` | 비지 않음 |
| `auth_time` | 있고 미래가 아니며(60초 여유) 지금부터 5분 이내. 문자 인증을 마친 시각이라 토큰을 새로 고쳐도 바뀌지 않는다 |
| `firebase.sign_in_provider` | `phone` |
| `phone_number` | 비지 않음. 그리고 `+82`로 시작(아니면 400 `PHONE_NUMBER_NOT_SUPPORTED`) |

* 공개 키는 `https://www.googleapis.com/service_accounts/v1/jwk/securetoken@system.gserviceaccount.com`(JWK 꼴)에서 받는다. Firebase 문서가 적는 `https://www.googleapis.com/robot/v1/metadata/x509/securetoken@system.gserviceaccount.com`(x509 꼴)과 같은 키를 담는 주소로 알려져 있으나, 이 작업에서는 바깥 주소를 부르지 않아 실제로 같은지 확인하지 못했다. 운영에서 처음 인증할 때 확인한다.
* 공개 키 캐시: Firebase 문서는 응답의 `Cache-Control` `max-age`로 다시 받을 때를 정하라고 한다. 여기서는 Spring·Nimbus 기본(5분 동안 두고, 모르는 `kid`가 오면 다시 받기)을 쓴다. 구글·애플 로그인과 같은 방식이다. max-age(보통 몇 시간)보다 자주 받으므로 낡은 키를 쓰는 일은 없고, 공개 키를 직접 받아 두는 코드를 따로 두지 않으려는 것이다.
* 공개 키를 받지 못하면 502다(잠시 뒤 다시).
* 401이 아니라 400을 쓴다: 로그인한 사용자의 요청이라 401이면 클라이언트가 Dearby 세션이 끝난 것으로 읽는다.

## 규칙

### 같은 토큰 다시 쓰기

* 쓴 토큰은 원문 대신 SHA-256 해시(hex)를 `phone_verifications.token_hash`(유일)에 둔다. Firebase ID 토큰에는 `jti`가 없어 토큰 전체를 고유값으로 쓴다(서명이 들어 있어 같은 해시면 같은 토큰이다). 토큰은 맞춰 볼 수 없는 값이라 HMAC을 쓰지 않는다.
* 서버를 다시 띄워도 남게 DB에 두고 하루 뒤 지운다. 토큰 수명(1시간)과 `auth_time` 5분보다 길다.
* 이미 쓴 토큰은 400 `PHONE_TOKEN_ALREADY_USED`다.

### 횟수 제한

* 사용자마다 하루(24시간)에 5번(이메일 인증과 같다, 2026-11-11 사용자 결정). 넘으면 429 `PHONE_VERIFICATION_RATE_LIMITED`이고 가장 이른 인증이 하루를 넘길 때까지 남은 초를 `Retry-After` 헤더와 본문의 `retryAfterSeconds`로 준다.
* 인증에 성공한 것만 센다(`phone_verifications`의 만든 시각). 틀린 토큰은 이 서버에 비용이 없고 문자 발송 제한은 Firebase가 한다. 시도를 세면 잘못 만든 화면 하나로 본인이 하루 동안 막힌다.
* 문자 발송 비용(Firebase 요금)은 이 서버가 막지 못한다. Firebase 콘솔의 SMS 지역 정책(한국만)과 예산 알림으로 막는다(이슈 #164 댓글).

### 동시 요청

* 기록 쓰기를 DB 잠금 하나(`pg_advisory_xact_lock`)로 한 줄로 세운다. 잠근 뒤 프로필을 읽어 "이미 인증"을 보고, 다시 쓰기·횟수를 본 뒤 기록과 프로필을 한 트랜잭션에 쓴다. 다른 토큰 둘이 함께 와도 하나만 반영되고 공개 여부가 비공개로 되돌아가지 않는다.
* 잠금 순서는 잠금 → 프로필 행이다. 프로필 고치기는 프로필 행만 잠가 서로 기다리다 멈추지 않는다. 인증이 먼저 끝나면 옛 번호를 보낸 고치기는 400 `PHONE_CHANGE_REQUIRES_VERIFICATION`이다.

### 로그

* 오류 응답의 로그에는 사용자 id와 거부 이유(클레임 이름)만 남긴다. 토큰과 번호는 남기지 않는다.

### 한계

* 토큰은 Dearby 계정에 묶이지 않는다. 남의 Firebase 전화 인증 토큰을 5분 안에 얻으면 그 번호를 자기 프로필에 인증됨으로 넣을 수 있다. 재사용 막기와 5분 기준으로 줄일 뿐 없애지는 못한다.
* 같은 번호를 여러 프로필이 인증됨으로 가질 수 있다(이메일과 같다. 막으면 "이 번호는 이미 쓰고 있음"이 드러난다).

## 프로필과의 관계

* 연락처 응답의 전화 항목에 `verified`(boolean)가 있다(이 작업 전에는 null이었다). 공개 프로필에도 실린다. 요청 본문의 `verified`는 보지 않는다.
* 고치기(`PATCH /v1/profiles/me`)의 `contacts`에서 전화를 다른 번호로 바꾸거나 없던 번호를 넣으면 400 `PHONE_CHANGE_REQUIRES_VERIFICATION`이다. 같은 값(글자 그대로)은 인증 여부가 그대로 남고, 공개 여부 바꾸기와 지우기는 된다. 같은 번호라도 표기가 다르면(`+821012345678`과 `010-1234-5678`) 다른 값이다.
* 만들기(`POST /v1/profiles`)는 전화를 받고 인증 안 됨으로 저장한다(이메일과 같다).
* V30 전에 넣은 전화는 지우지 않고 인증 안 됨으로 둔다.
* 저장 형식: 인증한 번호는 Firebase가 준 국제 형식(E.164, `+821012345678`) 그대로 둔다. 지금 전화 형식(숫자 7~15개, 앞의 `+`)에 맞고, `tel:` 주소로 그대로 쓰이며, 국내 표기(`010-1234-5678`)로 바꾸려면 번호 길이마다 하이픈 규칙이 필요해서다. 표에는 직접 넣은 옛 번호(국내 표기 등, 인증 안 됨)와 인증한 번호(E.164)가 섞인다. 화면이 보일 때 국내 표기로 바꾼다.

## 화면이 할 일

웹 화면은 fixabley/dearby-web#160, 앱 화면은 뒤 이슈다. 만들 때 할 일:

* 전화 칸에 새 번호를 넣으면 고치기 대신 Firebase 전화 인증을 시작한다. 한국 번호만 받게 하고(+82) Firebase에는 국제 형식으로 넘긴다.
* 문자 코드 확인이 끝나면 곧바로 ID 토큰을 받아 이 API에 보낸다. 성공하면 응답의 MyProfile로 화면을 바꾼다.
* `PHONE_TOKEN_INVALID`·`PHONE_TOKEN_ALREADY_USED`: 문자 인증을 처음부터 다시 한다. `PHONE_NUMBER_NOT_SUPPORTED`: "한국 휴대폰 번호만 인증할 수 있습니다". 409 `PHONE_ALREADY_VERIFIED`: 문자를 보내기 전에 지금 번호와 같고 인증됐는지 먼저 보아 막는다. 429: `retryAfterSeconds` 동안 막는다.
* 전화 연락처를 보일 때 `+82`로 시작하면 국내 표기로 바꿔 보인다. 고치기에서는 받은 값을 그대로 보낸다.
* `verified`가 false인 전화는 "인증 안 됨"으로 보이고 인증 버튼을 둔다.
* 이 API가 끝나면 Firebase SDK에서 로그아웃한다(Firebase 쪽 로그인 상태를 쓰지 않는다).
* 503 `PHONE_VERIFICATION_DISABLED`면 전화 바꾸기를 막고 "지금은 전화번호를 바꿀 수 없습니다"를 보인다.

## 오류

| 상태 | code | 언제 |
| --- | --- | --- |
| 400 | | 읽을 수 없는 본문, `idToken`이 비었음 |
| 400 | `PHONE_TOKEN_INVALID` | 토큰 확인 실패(위 "토큰 확인"의 어느 하나) |
| 400 | `PHONE_TOKEN_ALREADY_USED` | 이미 쓴 토큰 |
| 400 | `PHONE_NUMBER_NOT_SUPPORTED` | 토큰의 번호가 `+82`가 아님 |
| 400 | `PHONE_CHANGE_REQUIRES_VERIFICATION` | 프로필 고치기에서 전화를 다른 번호로 바꾸거나 없던 번호를 넣음([프로필 API](profile.md)) |
| 401 | | Dearby 토큰 없음·잘못됨·만료 |
| 403 | | 역할(USER)이 없는 토큰 |
| 404 | `PROFILE_NOT_FOUND` | 프로필이 없음(탈퇴한 계정도) |
| 409 | `PHONE_ALREADY_VERIFIED` | 지금 전화와 같은 번호이고 이미 인증됨 |
| 429 | `PHONE_VERIFICATION_RATE_LIMITED` | 하루 5번을 넘음. `Retry-After`·`retryAfterSeconds`에 남은 초 |
| 502 | | Firebase 공개 키를 받지 못함. 잠시 뒤 다시 |
| 503 | `PHONE_VERIFICATION_DISABLED` | `FIREBASE_PROJECT_ID`가 없음 |

## 저장

`V30__phone_verification.sql`이 만든다.

| 테이블·칸 | 내용 |
| --- | --- |
| `profile_contacts.is_verified` | check를 넓혀 `EMAIL`·`PHONE` 행이 true일 수 있다. 기존 전화 행은 false |
| `phone_verifications` | 인증 한 번: `id`, `user_id`(계정 행이 지워지면 함께 지워진다), `token_hash`(SHA-256 hex, 유일), `created_at`. 번호와 토큰 원문은 두지 않는다 |

* 만든 지 하루가 지난 기록은 하루 한 번 작업이 지운다(탈퇴 여부와 관계없다, [로그인 API](auth.md) "보관과 파기"). 하루 횟수를 이 표로 세므로 하루보다 짧게 둘 수 없다.
* 옛 서버로 되돌리기: V29까지의 코드는 인증된 전화 행을 읽으면 500이다(연락처 규칙이 이메일만 인증됨을 받는다). 되돌리기 전에 `update profile_contacts set is_verified = false where type = 'PHONE';`을 먼저 돌린다. 되돌린 동안 고친 프로필은 다시 인증하면 된다.

## 설정

| 키 | 뜻 |
| --- | --- |
| `FIREBASE_PROJECT_ID` | Firebase 프로젝트 id(콘솔의 프로젝트 설정 → 일반). 운영은 `project-3e1f2cfd-5522-47fa-b8d`(2026-11-11 사용자가 알려 줌). 비밀이 아니다(클라이언트 설정에도 들어간다). 비면 503 |
| `FIREBASE_LOCAL_JWK_SET_URI` | 로컬(local 프로필)에서만 읽는다. 아래 "로컬에서 확인하기" |

운영은 `.env.production`에 `FIREBASE_PROJECT_ID` 한 줄을 넣는다(사용자가 직접). `compose.prod.yaml`이 `env_file: .env.production`으로 파일의 값을 모두 서버 컨테이너에 넘기므로 compose는 따로 고치지 않는다. 로컬 확인에는 이 값을 쓰지 않고 시험용 id(`dearby-test` 등)를 쓴다. Firebase 콘솔에서 할 일(요금제, 전화 로그인 켜기, SMS 지역 정책 한국만, 예산 알림, 승인된 도메인, 앱 설정)은 이슈 #164 댓글에 있다.

### 로컬에서 확인하기

실제 Firebase에 접근하지 않고 시험 키로 토큰을 직접 서명해 확인한다.

1. RSA 키를 만들고(`openssl genrsa -out key.pem 2048`) 그 공개 키를 JWKS(`{"keys":[{"kty":"RSA","alg":"RS256","use":"sig","kid":"test-kid","n":…,"e":"AQAB"}]}`)로 이 컴퓨터에서 띄운다(`python3 -m http.server 5595 --bind 127.0.0.1`).
2. `FIREBASE_PROJECT_ID=dearby-test FIREBASE_LOCAL_JWK_SET_URI=http://127.0.0.1:5595/jwks.json ./gradlew bootRun`. 기동할 때 경고 한 줄로 시험 키 모드임을 알린다.
3. 위 "토큰 확인"의 클레임(`iss`는 `https://securetoken.google.com/dearby-test`, `aud`는 `dearby-test`)으로 RS256 토큰을 만들어 보낸다.

* 시험 키 주소는 local 프로필이면서 이 컴퓨터의 주소(`localhost`·`127.0.0.1`·`[::1]`)일 때만 쓴다. 다른 프로필에서 값이 있거나 바깥 주소면 서버가 뜨지 않는다(설정 실수를 숨기지 않는다). 값은 `application-local.yaml`에만 있고 운영 설정에는 없다. 운영은 local 프로필을 켜지 않는다(`bootRun`만 local을 넣는다).

## 정할 것

* Firebase에 남는 사용자: Firebase 전화 인증을 거친 번호는 Firebase Authentication 사용자 목록에 남는다. 서버가 인증 뒤 그 사용자를 지우려면 서비스 계정 키가 필요하다(이슈 #164 댓글, 추천은 지우기). 정해질 때까지 Firebase에 번호와 uid가 남는다. 개인정보 처리 위탁 문구에도 반영할지 함께 정한다.
* 만들기와 고치기의 차이: 이메일과 같다(만들기는 인증 없이 받는다).
