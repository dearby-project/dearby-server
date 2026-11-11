# 이메일 인증 API

2026-11-11 사용자 요청(fixabley/dearby-server#163): 프로필 이메일(연락처)을 새 주소로 바꿀 때 그 주소를 인증한다. 같은 날 사용자 결정으로 구글 SMTP 코드·링크 방식(PR #165) 대신 Firebase 이메일 링크 로그인을 쓴다: 메일 발송과 링크 확인은 Firebase가 하고, 앱·웹은 인증을 마친 뒤 받은 Firebase ID 토큰을 이 서버에 보낸다. 서버는 토큰을 확인하고 토큰에 든 주소로 프로필 이메일을 바꾼다. 인증 전에는 기존 이메일이 그대로 남는다.

* 공통 규칙(경로 `/v1`, JSON camelCase, 오류 본문 ProblemDetail과 `code`, Bearer 인증)은 [로그인 API](auth.md) "공통"과 같다.
* 연락처의 형식·공개 여부는 [프로필 API](profile.md) "연락처"에 있다. 이 문서는 이메일을 바꾸는 길만 다룬다.
* 휴대폰 인증과 같은 방식이고 서버의 코드·표·설정을 함께 쓴다. 토큰 확인, 같은 토큰 다시 쓰기, 횟수 제한, 순서와 동시 요청, 로그, 한계, 저장, 설정은 [휴대폰 인증 API](phone-verification.md)의 그 절에 한 번만 적는다. 이 문서는 이메일에서 다른 것만 적는다.
* 6자리 코드는 없다(Firebase 이메일 링크는 링크만 보낸다). 보내는 주소와 메일 문구는 Firebase 기본값이다(콘솔에서 바꾼다). 서버에는 메일 설정이 없다.

## 흐름

1. 웹·앱이 Firebase SDK로 새 주소에 로그인 링크를 보낸다(`sendSignInLinkToEmail`, `handleCodeInApp: true`, 돌아올 주소는 이메일 인증 화면). 주소는 그 기기에 잠시 둔다(Firebase 문서의 권장).
2. 사용자가 메일의 링크를 열면 그 화면이 링크를 확인해(`isSignInWithEmailLink` → `signInWithEmailLink(주소, 링크)`) Firebase에 로그인한다. Dearby 로그인과는 따로이고 Firebase 쪽 로그인 상태는 쓰지 않는다.
3. Firebase SDK에서 ID 토큰을 받아(`getIdToken()`) 곧바로 `POST /v1/profiles/me/email-verifications`에 보낸다. 링크 확인을 마친 뒤 5분 안이어야 한다. 이 요청은 Dearby 로그인이 필요하므로 링크는 Dearby에 로그인한 브라우저·앱에서 열어야 한다.
4. 서버가 토큰을 확인하면 프로필의 이메일 연락처가 토큰의 주소로 바뀌고 `verified: true`가 된다. 새 주소는 기존 이메일의 공개 여부와 관계없이 비공개로 시작하고, 사용자가 고치기로 켠다(2026-11-11 결정: 남이 넣은 주소를 주인이 무심코 인증해도 공개되지 않게).
5. 클라이언트가 그 Firebase 사용자를 지우고(`user.delete()`) Firebase SDK에서 로그아웃한다(서버에 Firebase 관리 키를 두지 않는다, [휴대폰 인증 API](phone-verification.md) "한계").

## 엔드포인트

| 메서드·경로 | 인가 | 요청 | 성공 응답 |
| --- | --- | --- | --- |
| POST /v1/profiles/me/email-verifications | USER | `{idToken}` | 200 MyProfile([프로필 API](profile.md)와 같은 모양) |

```json
{"idToken": "eyJhbGciOiJSUzI1NiIsImtpZCI6…"}
```

* 주소는 토큰의 `email`만 믿는다. 본문의 다른 칸(주소 등)은 보지 않는다.
* 응답의 이메일 연락처: `{"type": "email", "value": "doyun@example.com", "externalId": null, "public": false, "verified": true}`.

## 이메일에서 다른 것

* 토큰: `firebase.sign_in_provider`가 `password`이고 `email`이 비지 않으며 `email_verified`가 true여야 한다. 그 밖의 클레임과 `password`로 정한 근거(구글·애플 같은 다른 제공자 토큰을 받지 않는 이유 포함)는 [휴대폰 인증 API](phone-verification.md) "토큰 확인".
* 저장하는 주소: 지금 이메일 정리 규칙(앞뒤 공백만 지운다, 대소문자는 그대로)과 형식([프로필 API](profile.md) "연락처")대로 둔다. 형식에 맞지 않으면 400(code 없음)이다. Firebase가 주는 대소문자를 그대로 두므로 409는 같은 표기일 때만 나온다.
* 이미 인증: 지금 이메일과 글자 그대로 같고 인증됐으면 409 `EMAIL_ALREADY_VERIFIED`다.
* 횟수: 사용자마다 하루 5번이고 휴대폰 5번과 따로 센다.

## 프로필과의 관계

* 연락처 응답의 이메일 항목에 `verified`(boolean)가 있다. 이메일·전화 밖의 종류는 `null`이다. 공개 프로필(`GET /v1/profiles/{handle}`)에도 실린다. 요청 본문의 `verified`는 보지 않는다.
* 고치기(`PATCH /v1/profiles/me`)의 `contacts`에서 이메일을 다른 주소로 바꾸거나 없던 이메일을 넣으면 400 `EMAIL_CHANGE_REQUIRES_VERIFICATION`이다. 같은 값(글자 그대로, 대소문자도 같아야 한다)은 인증 여부가 그대로 남고, 공개 여부 바꾸기와 이메일 지우기는 지금처럼 된다.
* 만들기(`POST /v1/profiles`)는 이메일을 받고 인증 안 됨으로 저장한다(프로필이 있어야 인증할 수 있다).
* V29 전에 넣은 이메일은 지우지 않고 인증 안 됨으로 둔다.

## 화면이 할 일

웹 화면은 fixabley/dearby-web#160과 같은 흐름으로, 앱 화면은 뒤 이슈다. 만들 때 할 일:

* 이메일 칸에 새 주소를 넣으면 고치기 대신 Firebase 이메일 링크를 보낸다. 409를 피하려 보내기 전에 지금 이메일과 같고 인증됐는지 먼저 본다.
* 링크는 보낸 브라우저·앱에서 열어야 한다: Firebase가 그 기기에 둔 주소가 필요하고, 이 API는 Dearby 로그인이 필요하다. 다른 기기에서 열면 "보낸 기기에서 열어 주세요"를 보인다(또는 주소를 다시 받고 Dearby 로그인을 거친다). 앱에서 링크를 받는 방법(앱 링크 도메인)은 앱 이슈에서 정한다.
* 토큰을 보내 성공하면 응답의 MyProfile로 화면을 바꾸고 Firebase 사용자를 지운 뒤 로그아웃한다.
* `EMAIL_TOKEN_INVALID`·`EMAIL_TOKEN_ALREADY_USED`: 링크를 다시 받는다(링크 확인 뒤 5분이 지났을 때도 이것이다). 429: `retryAfterSeconds` 동안 막는다. 503 `EMAIL_VERIFICATION_DISABLED`: 이메일 바꾸기를 막고 "지금은 이메일을 바꿀 수 없습니다"를 보인다.
* `verified`가 false인 이메일은 "인증 안 됨"으로 보이고 인증 버튼을 둔다.

## 오류

| 상태 | code | 언제 |
| --- | --- | --- |
| 400 | | 읽을 수 없는 본문, `idToken`이 비었음, 토큰의 주소가 이메일 형식에 맞지 않음 |
| 400 | `EMAIL_TOKEN_INVALID` | 토큰 확인 실패([휴대폰 인증 API](phone-verification.md) "토큰 확인"의 어느 하나, 이메일 제공자가 아님, `email` 없음, `email_verified`가 true가 아님) |
| 400 | `EMAIL_TOKEN_ALREADY_USED` | 이미 쓴 토큰 |
| 400 | `EMAIL_CHANGE_REQUIRES_VERIFICATION` | 프로필 고치기에서 이메일을 다른 주소로 바꾸거나 없던 이메일을 넣음([프로필 API](profile.md)) |
| 401 | | Dearby 토큰 없음·잘못됨·만료 |
| 403 | | 역할(USER)이 없는 토큰 |
| 404 | `PROFILE_NOT_FOUND` | 프로필이 없음(탈퇴한 계정도) |
| 409 | `EMAIL_ALREADY_VERIFIED` | 지금 이메일과 같은 주소이고 이미 인증됨 |
| 429 | `EMAIL_VERIFICATION_RATE_LIMITED` | 하루 5번을 넘음. `Retry-After`·`retryAfterSeconds`에 남은 초 |
| 502 | | Firebase 공개 키를 받지 못함. 잠시 뒤 다시 |
| 503 | `EMAIL_VERIFICATION_DISABLED` | `FIREBASE_PROJECT_ID`가 없음 |

## 설정

* 서버는 휴대폰 인증과 같은 `FIREBASE_PROJECT_ID` 하나다([휴대폰 인증 API](phone-verification.md) "설정"). 메일 서버 설정(`MAIL_*`)과 메일 링크의 웹 주소(`DEARBY_WEB_ORIGIN`)는 쓰지 않는다.
* Firebase 콘솔에서 할 일(사용자): Authentication → 로그인 방법 → 이메일/비밀번호를 켜고 "이메일 링크(비밀번호 없는 로그인)"를 켠다. 승인된 도메인에 웹 주소가 있어야 한다(휴대폰 인증 때 넣었다). 메일 문구·보내는 이름은 Authentication → 템플릿에서 바꾼다.
