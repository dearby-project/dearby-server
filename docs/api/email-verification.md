# 이메일 인증 API

2026-11-11 사용자 요청(fixabley/dearby-server#163): 프로필 이메일(연락처)을 새 주소로 바꿀 때 그 주소를 인증한다. 인증 메일에는 웹 링크와 6자리 코드가 함께 있고 둘 가운데 하나로 인증한다. 인증 전에는 기존 이메일이 그대로 남는다.

* 공통 규칙(경로 `/v1`, JSON camelCase, 시각 ISO 8601, 오류 본문 ProblemDetail과 `code`, Bearer 인증)은 [로그인 API](auth.md) "공통"과 같다.
* 연락처의 형식·공개 여부는 [프로필 API](profile.md) "연락처"에 있다. 이 문서는 이메일을 바꾸는 길만 다룬다.
* 메일은 구글 계정(Gmail · Google Workspace)의 SMTP로 보낸다(2026-11-11 사용자 결정, AWS SES 대신). 설정이 없으면 인증 요청만 503 `EMAIL_DISABLED`이고 서버는 그대로 뜬다(아래 "설정").

## 흐름

1. 앱·웹이 새 주소로 `POST /v1/profiles/me/email-verifications`를 부른다. 서버가 그 주소로 인증 메일을 보낸다(202).
2. 사용자가 앱·웹의 입력 칸에 코드를 넣으면 `POST /v1/profiles/me/email-verifications/confirm`. 성공하면 바뀐 내 프로필이 온다.
3. 또는 메일의 링크(`{DEARBY_WEB_ORIGIN}/verify-email?token=…`)를 열면 웹 페이지가 뜨고, 페이지의 "인증하기" 버튼이 `POST /v1/email-verifications/confirm-link`를 부른다. 로그인하지 않은 브라우저여도 된다.
4. 인증되면 프로필의 이메일 연락처가 새 주소로 바뀌고 `verified: true`가 된다. 공개 여부는 기존 이메일의 값을 잇고, 이메일이 없었으면 비공개다.

## 엔드포인트

| 메서드·경로 | 인가 | 요청 | 성공 응답 |
| --- | --- | --- | --- |
| POST /v1/profiles/me/email-verifications | USER | `{email}` | 202 `{email, expiresAt}` |
| POST /v1/profiles/me/email-verifications/confirm | USER | `{code}` | 200 MyProfile([프로필 API](profile.md)와 같은 모양) |
| POST /v1/email-verifications/confirm-link | 없음 | `{token}` | 200 `{maskedEmail}` |

주소 깊이: `/v1/profiles/me/email-verifications/confirm`은 깊이 4라 README "주소"의 "깊이 4 이상은 피한다"에 걸린다. 이슈에서 정한 경로를 그대로 두었다.

### 인증 메일 받기: POST /v1/profiles/me/email-verifications

```json
{"email": "doyun.new@example.com"}
```

```json
{"email": "doyun.new@example.com", "expiresAt": "2026-11-11T09:28:55.206046Z"}
```

* `email`은 앞뒤 공백을 지운 값이다. 형식은 연락처 이메일과 같고([프로필 API](profile.md) "연락처" "형식"), 메일을 보낼 수 없는 글자(꺾쇠 `<>`, 쉼표, 따옴표, 공백, ASCII가 아닌 글자 등)가 있으면 400이다. 받는 쪽 이름은 영문·숫자와 ``.!#$%&'*+/=?^_`{|}~-``, 도메인은 영문·숫자·하이픈을 점으로 이은 것만 받는다. 대소문자는 보낸 그대로 저장한다.
* 메일 글의 언어는 요청의 `Accept-Language`로 고른다(한국어·영어, 고르지 않으면 영어. [직무 분류 API](job-category.md) "이름의 언어"와 같은 공통 함수).
* 프로필이 없으면 404 `PROFILE_NOT_FOUND`다.
* 지금 이메일과 글자 그대로 같은 주소이고 이미 인증됐으면 409 `EMAIL_ALREADY_VERIFIED`다. 인증되지 않은 지금 주소(V29 전에 넣은 이메일, 만들기에서 넣은 이메일)는 보낸다.
* 새로 요청하면 그 사용자의 이전 요청(코드·링크)은 무효가 된다.
* 횟수 제한(아래 "횟수 제한")에 걸리면 429다.
* 메일 서버가 받지 않으면 502다(구글 하루 발송 한도 포함). 이 요청도 횟수에 들고 이전 요청은 이미 무효다. 잠시 뒤 다시 한다.

### 코드로 인증: POST /v1/profiles/me/email-verifications/confirm

```json
{"code": "266387"}
```

* 로그인한 사용자의 살아 있는 가장 최근 요청에 맞춰 본다. 다른 사람의 코드는 쓸 수 없다(그 사람의 요청이라 내 요청이 없으면 400 `EMAIL_VERIFICATION_EXPIRED`, 있으면 틀린 코드다).
* 숫자 6자리가 아니면 횟수를 쓰지 않고 그냥 400이다(`code` 없음).
* 틀리면 400 `EMAIL_CODE_INVALID`와 남은 횟수(`remainingAttempts`)다. 다섯 번째로 틀리면 400 `EMAIL_CODE_TOO_MANY_ATTEMPTS`이고 그 요청(링크 포함)은 무효다.
* 맞으면 200과 바뀐 MyProfile이다.

```json
{"detail": "인증 코드가 맞지 않습니다", "instance": "/v1/profiles/me/email-verifications/confirm", "status": 400, "title": "Bad Request", "code": "EMAIL_CODE_INVALID", "remainingAttempts": 4}
```

### 링크로 인증: POST /v1/email-verifications/confirm-link

```json
{"token": "woFrAciBcIWRt0EppB8DLSkk43TQJDKxXjU9XYZr4k0"}
```

```json
{"maskedEmail": "d***@example.com"}
```

* 토큰이 사용자와 주소를 정하므로 로그인이 필요 없다. Bearer를 붙이면 확인은 하지만(잘못됐으면 401) 그 사용자와 맞춰 보지는 않는다.
* GET으로는 인증하지 않는다(같은 경로의 GET은 405). 메일 보안 검사기·미리보기가 링크를 미리 열어도 인증되지 않게, 웹 페이지가 버튼을 누를 때 POST로 부른다.
* 없는 토큰, 이미 쓴 요청(코드로 이미 인증한 경우 포함), 무효·만료된 요청, 탈퇴했거나 프로필이 없는 계정은 모두 400 `EMAIL_VERIFICATION_EXPIRED`다. 같은 링크를 두 번 누르면 두 번째는 이 400이다.
* `maskedEmail`은 인증한 주소의 첫 글자와 도메인만 남긴 것이다.

GET 미리보기(`GET /v1/email-verifications/link?token=`, 버튼 전에 어느 주소인지 보여 주기)는 만들지 않았다: 토큰이 API 접근 로그의 쿼리에 남고, 누가 요청했는지는 메일 본문이 핸들로 알린다. 웹이 필요하다고 하면 쓰지 않는 POST 미리보기로 더한다.

## 규칙

| 무엇 | 값 |
| --- | --- |
| 코드 | 숫자 6자리(000000~999999, `SecureRandom`) |
| 링크 토큰 | 무작위 32바이트(256비트)의 base64url(패딩 없음, 43자) |
| 수명 | 요청부터 10분. 코드와 링크가 같은 요청에 묶여 같은 시각에 끝난다 |
| 쓰기 | 코드나 링크 가운데 하나로 한 번만. 쓰면 둘 다 끝난다 |
| 틀린 코드 | 다섯 번까지. 다섯 번째에 그 요청이 무효(링크 포함) |
| 이전 요청 | 새로 요청하면 무효 |

### 해시

* 코드와 토큰은 원문을 저장하지 않고 HMAC-SHA256 값만 둔다. HMAC 키는 새 환경 변수 없이 access token 서명 키(`JWT_KEY_PATH`의 RSA 개인키)에서 용도 문자열로 가른다(확인 기록 해시 `HmacItemKeyHasher`와 같은 방식).
* 코드는 요청 id·사용자 id와 함께 해시한다. 6자리라 값만 해시하면 DB가 새었을 때 백만 번이면 맞춰 볼 수 있으므로, DB에 없는 서버 비밀을 섞어 DB만으로는 맞춰 볼 수 없게 한다.
* 토큰은 그 HMAC 값으로 DB에서 요청을 찾는다. 코드 비교는 시간 차가 나지 않게 한다(`MessageDigest.isEqual`).
* 서명 키를 바꾸면 살아 있는 요청(10분)은 모두 맞지 않게 되어 다시 받으면 된다.

### 횟수 제한

인증 요청(메일 보내기)만 센다. 넘으면 메일을 보내지 않고 429 `EMAIL_VERIFICATION_RATE_LIMITED`이며, 다시 할 수 있을 때까지 남은 초를 `Retry-After` 헤더와 본문의 `retryAfterSeconds`로 준다.

| 단위 | 제한 |
| --- | --- |
| 다시 보내기 | 같은 사용자의 마지막 요청에서 60초 |
| 사용자 | 1시간에 5번 |
| 받는 주소 | 하루(24시간)에 10번. 사용자를 가리지 않는다 |

* 요청 표(`email_verifications`)의 만든 시각으로 센다. 무효·사용한 요청도 센다. 서버를 다시 띄워도 남는다(메모리로 세는 업로드·GitHub와 다르다).
* 받는 주소는 같은 메일함으로 가는 변형을 하나로 센다: 소문자로 바꾸고, 받는 쪽 이름의 `+` 뒤를 떼고, `gmail.com`·`googlemail.com`은 점을 빼고 `gmail.com`으로 맞춘다. 저장하는 주소는 바꾸지 않는다.
* 요청 받기를 DB 잠금 하나(`pg_advisory_xact_lock`)로 한 줄로 세운다. 동시에 보내도 넘지 않는다(같은 사용자의 동시 요청 둘은 하나가 202, 하나가 429).
* 틀린 형식(400)·프로필 없음(404)·설정 없음(503)·이미 인증(409)은 세지 않는다.
* 걸린 제한이 여럿이면 가장 늦게 풀리는 시각까지 남은 초를 준다.
* 다른 사람의 주소로 보내기: 여러 계정으로 보내도 받는 주소마다 하루 10통을 넘지 않는다. 대신 누군가 그 10번을 먼저 채우면 주인도 하루 동안 그 주소로 인증 메일을 받지 못한다(감수한다).
* 확인(코드·링크)은 횟수 제한 대신 요청마다 다섯 번 제한이 막는다. 링크 토큰은 256비트라 맞춰 볼 수 없다.

### 동시 요청

* 같은 요청에 코드 확인과 링크 확인이 함께 오면 요청 행을 잠그고(`select … for update`) 차례로 처리해 하나만 성공한다(나머지는 400 `EMAIL_VERIFICATION_EXPIRED`). 틀린 코드의 횟수도 잃지 않는다.
* 인증 확인은 요청 행 → 프로필 행 순으로 잠근다. 인증 요청은 프로필 행을 잠그지 않아 서로 기다리다 멈추지 않는다.
* 인증과 프로필 고치기가 겹치면 프로필 행에서 차례로 처리된다. 인증이 먼저 끝나면 옛 이메일을 보낸 고치기는 400 `EMAIL_CHANGE_REQUIRES_VERIFICATION`이다(아래 "화면이 할 일").

### 로그

* 오류 응답의 로그에는 요청 id·사용자 id만 남긴다. 주소·코드·토큰은 남기지 않는다.
* 메일 서버 실패는 예외 이름과 SMTP 응답 코드만 남긴다(예외 메시지에는 받는 주소와 서버 응답이 들어 있다).
* 로컬 개발의 로그 발송기만 받는 주소·코드·링크를 남긴다(아래 "로컬에서 확인하기"). 운영 설정에서는 켜지지 않는다.

## 프로필과의 관계

* 연락처 응답의 이메일 항목에 `verified`(boolean)가 있다. 다른 종류는 `null`이다. 공개 프로필(`GET /v1/profiles/{handle}`)에도 실린다. 요청 본문의 `verified`는 보지 않는다.
* 고치기(`PATCH /v1/profiles/me`)의 `contacts`에서 이메일을 다른 주소로 바꾸거나 없던 이메일을 넣으면 400 `EMAIL_CHANGE_REQUIRES_VERIFICATION`이다. 같은 값(글자 그대로, 대소문자도 같아야 한다)은 인증 여부가 그대로 남고, 공개 여부 바꾸기와 이메일 지우기는 지금처럼 된다.
* 만들기(`POST /v1/profiles`)는 이메일을 받고 인증 안 됨으로 저장한다(프로필이 있어야 인증을 요청할 수 있다).
* V29 전에 넣은 이메일은 지우지 않고 인증 안 됨으로 둔다.
* 같은 주소를 여러 프로필이 인증됨으로 가질 수 있다(막으면 "이 주소는 이미 쓰고 있음"이 드러난다).

## 메일

* 제목 "Dearby 이메일 인증"(영어 "Dearby email verification"). 글 본문과 HTML 본문을 함께 보낸다(받는 쪽이 둘 가운데 하나를 고르는 multipart 메일).
* 본문: 어느 프로필(@핸들)이 이 주소를 넣으려 하는지, 코드, 링크, 10분 동안 한 번만 쓸 수 있다는 것, 직접 요청하지 않았으면 무시하라는 것. 남이 내 주소를 자기 프로필에 넣으려 할 때 받는 사람이 알아보게 하려는 것이다.
* 링크는 `{DEARBY_WEB_ORIGIN}/verify-email?token=…`이다.

## 화면이 할 일

웹 `/verify-email` 페이지와 앱 화면은 이 이슈의 범위가 아니다(뒤 이슈). 만들 때 할 일:

* 프로필 수정의 이메일 칸: 새 주소를 넣으면 고치기 대신 인증 요청을 부르고, 코드 입력 화면으로 간다. 입력 화면은 `expiresAt`까지 남은 시간과 "다시 받기"를 보이고, 429의 `retryAfterSeconds` 동안 다시 받기를 막는다. 코드는 숫자 6자리 키보드로 받고 한 번에 붙여넣기도 받는다(iOS `oneTimeCode`, Android SMS가 아니라 메일이라 자동 채움은 없다).
* 코드 입력 오류: `EMAIL_CODE_INVALID`는 남은 횟수를 보이고, `EMAIL_CODE_TOO_MANY_ATTEMPTS`·`EMAIL_VERIFICATION_EXPIRED`는 "다시 받기"로 보낸다.
* 성공하면 응답의 MyProfile로 화면을 바꾼다. 다른 화면에서 메일 링크로 인증했을 수 있으니 프로필 화면에 돌아올 때 다시 불러온다.
* 고치기가 400 `EMAIL_CHANGE_REQUIRES_VERIFICATION`이면(다른 기기에서 인증해 이메일이 바뀐 뒤 옛 값을 보낸 경우 등) 내 프로필을 다시 불러온 뒤 다시 고친다. 고치기에서는 이메일 항목을 받은 그대로(같은 값) 보내고, 바꾸기는 인증 흐름으로만 한다.
* 이메일 연락처에 `verified`가 false면 "인증 안 됨"으로 보이고 인증 버튼을 둔다(같은 주소로 인증 요청). 인증된 연락처만 "인증됨"으로 보인다.
* 웹 `/verify-email?token=` 페이지: 열면 바로 부르지 않고 "인증하기" 버튼을 보인다(메일 검사기가 미리 열어도 인증되지 않게). 버튼 위에 "메일에 적힌 프로필(@핸들)이 내 것일 때만 누르세요"를 둔다: 남이 내 주소를 자기 프로필에 넣으려 한 메일이면 누르는 순간 그 프로필에 내 주소가 인증됨으로 붙는다. 버튼이 웹 서버를 거쳐 `POST /v1/email-verifications/confirm-link`를 부르고, 200이면 `maskedEmail`과 함께 "인증되었습니다", 400이면 "링크가 만료되었거나 이미 썼습니다. 앱에서 다시 받아 주세요"를 보인다. 페이지는 토큰이 다른 곳으로 새지 않게 `Referrer-Policy: no-referrer`를 두고, 바깥 스크립트·이미지를 싣지 않는다. 로그인은 필요 없다.
* 503 `EMAIL_DISABLED`면 이메일 바꾸기를 막고 "지금은 이메일을 바꿀 수 없습니다"를 보인다. 502면 잠시 뒤 다시 받기를 안내한다.

## 오류

| 상태 | code | 언제 |
| --- | --- | --- |
| 400 | | 읽을 수 없는 본문, 이메일이 비었거나 형식에 맞지 않음, 메일을 보낼 수 없는 글자, 코드가 숫자 6자리가 아님 |
| 400 | `EMAIL_CODE_INVALID` | 틀린 코드. `remainingAttempts`에 남은 횟수 |
| 400 | `EMAIL_CODE_TOO_MANY_ATTEMPTS` | 다섯 번째로 틀림. 그 요청은 무효 |
| 400 | `EMAIL_VERIFICATION_EXPIRED` | 살아 있는 요청이 없음(끝남·이미 씀·무효·새 요청으로 대체), 없는 링크 토큰, 탈퇴했거나 프로필이 없는 계정의 링크 |
| 400 | `EMAIL_CHANGE_REQUIRES_VERIFICATION` | 프로필 고치기에서 이메일을 다른 주소로 바꾸거나 없던 이메일을 넣음([프로필 API](profile.md)) |
| 401 | | 토큰 없음·잘못됨·만료(요청과 코드 확인. 링크 확인은 잘못된 Bearer를 붙였을 때만) |
| 403 | | 역할(USER)이 없는 토큰 |
| 404 | `PROFILE_NOT_FOUND` | 인증 요청·코드 확인인데 프로필이 없음 |
| 405 | | 링크 확인을 GET으로 부름 |
| 409 | `EMAIL_ALREADY_VERIFIED` | 지금 이메일과 같은 주소이고 이미 인증됨 |
| 429 | `EMAIL_VERIFICATION_RATE_LIMITED` | 횟수 제한. `Retry-After`·`retryAfterSeconds`에 남은 초 |
| 502 | | 메일 서버가 받지 않았거나 연결하지 못함(구글 하루 한도 포함). 잠시 뒤 다시 |
| 503 | `EMAIL_DISABLED` | 메일 설정(`MAIL_HOST`·`MAIL_USERNAME`·`MAIL_FROM`·웹 주소)이 없음 |

## 저장

`V29__email_verification.sql`이 만든다. 더하기만 해서 옛 서버도 이 스키마에서 돈다.

| 테이블·칸 | 내용 |
| --- | --- |
| `profile_contacts.is_verified` | 이메일 인증 여부. 기존 행은 false, 기본값 false. `EMAIL` 행만 true일 수 있다(check) |
| `email_verifications` | 인증 요청: `id`, `user_id`(계정 행이 지워지면 함께 지워진다), `email`(받는 주소, 보낸 그대로), `email_key`(횟수를 셀 때의 주소 키), `code_hash`·`token_hash`(HMAC hex, 토큰 해시는 유일), `failed_attempts`, `created_at`, `expires_at`, `used_at`, `invalidated_at` |

* 만든 지 하루가 지난 요청은 하루 한 번 작업이 지운다(탈퇴 여부와 관계없다, [로그인 API](auth.md) "보관과 파기"). 받는 주소마다 하루 횟수를 이 표로 세므로 하루보다 짧게 둘 수 없고, 남의 주소일 수 있어 그보다 길게 두지 않는다.
* 옛 서버(V28까지의 코드)로 되돌린 동안 프로필을 고치면 연락처를 지우고 다시 넣으면서 인증됨이 풀린다(기본값 false). 다시 인증하면 된다.

## 설정

| 키 | 뜻 |
| --- | --- |
| `MAIL_HOST` | 메일 서버(운영 `smtp.gmail.com`). 비면 인증 요청이 503 |
| `MAIL_PORT` | 포트(기본 587, STARTTLS) |
| `MAIL_USERNAME` | 로그인할 구글 계정 주소. 비면 인증 요청이 503 |
| `MAIL_PASSWORD` | 그 계정의 앱 비밀번호 |
| `MAIL_FROM` | 보내는 사람. `Dearby <noreply@example.com>`처럼 표시 이름을 붙여도 된다. 비었거나 주소로 읽히지 않으면 503(읽히지 않을 때만 기동할 때 경고) |
| `DEARBY_WEB_ORIGIN` | 메일 링크가 여는 웹 주소. 운영은 `compose.prod.yaml`이 `https://dearby.wid.io.kr`로 둔다. 비면 503 |
| `EMAIL_LOG_ONLY` | 로컬(local 프로필)에서만 읽는다. 기본 true(보내지 않고 로그에 남김) |

* 접속은 Spring Boot의 메일 설정(`spring.mail.*`)이고 STARTTLS를 켜고 강제한다(`mail.smtp.starttls.required`, 서버가 STARTTLS를 주지 않으면 평문으로 내려가지 않고 실패한다). 인증서의 호스트 이름도 확인한다(`mail.smtp.ssl.checkserveridentity`). 시간 제한은 연결 5초·읽기와 쓰기 10초다.
* 503 조건: `MAIL_HOST`·`MAIL_USERNAME`·`MAIL_FROM`·`DEARBY_WEB_ORIGIN` 가운데 하나라도 비었거나 `MAIL_FROM`이 주소로 읽히지 않을 때.
* 메일 실패는 모두 502다. 구글 한도 오류를 따로 나누지 않는다(실제 발송을 하지 않아 응답 코드를 확인하지 못했다).

### 운영 메모(구글 계정)

아래는 구글 도움말로 알려진 내용이고 이 작업에서 실제로 확인하지는 않았다.

* 앱 비밀번호는 2단계 인증을 켠 계정에서만 만들 수 있다. Workspace는 관리자가 막아 둘 수 있다.
* 보내는 사람(`MAIL_FROM`)의 주소는 로그인한 계정이거나 Gmail에 등록한 "다른 주소로 보내기" 별칭이어야 한다. 아니면 구글이 로그인한 계정 주소로 바꿔 보낸다.
* 하루 발송 한도: 개인 Gmail 약 500통, Workspace 약 2,000통(받는 사람 수 기준). 넘으면 구글이 한동안 보내기를 막고 이 API는 502다. 사용자 시간당 5번이라 한 계정이 하루 120통까지 보낼 수 있으므로, 계정 몇 개로 한도를 채울 수 있다(아래 "정할 것").
* 자체 도메인 주소로 보내면 그 도메인의 SPF·DKIM(DNS TXT 레코드)을 구글 기준으로 맞춰야 받는 쪽에서 스팸으로 덜 간다. gmail.com 주소면 따로 할 일이 없다.

### 로컬에서 확인하기

* `./gradlew bootRun`(local 프로필)은 메일을 보내지 않고 서버 로그에 `Email verification (log only) to … code 123456 link http://localhost:3000/verify-email?token=… expires …`를 남긴다. 기동할 때 경고 한 줄로 이 모드임을 알린다.
* 로그 발송기는 local 프로필이면서 `dearby.email.log-only`가 true일 때만 쓴다. 그 값은 `application-local.yaml`에만 있다(`EMAIL_LOG_ONLY`로 끈다). 끄면 SMTP 발송기를 쓰고 `MAIL_*`이 없으면 503이다.
* 끝나는 시각 확인은 DB의 `expires_at`을 지난 시각으로 바꿔 본다.
* `.env.local`(properties)에 `EMAIL_LOG_ONLY=`·`DEARBY_WEB_ORIGIN=`처럼 빈 줄을 두면 기본값이 쓰이지 않는다. `EMAIL_LOG_ONLY`가 빈 값이면 발송기가 하나도 없어 서버가 뜨지 않고, `DEARBY_WEB_ORIGIN`이 빈 값이면 인증 요청이 503이다. 바꿀 때만 줄을 적는다. `MAIL_PORT`도 빈 값이면 587이 아니라 SMTP 기본 포트가 되므로 값을 적는다.

## 정할 것

* 사용자 하루 상한·서버 전체 하루 상한: 지금은 사용자 시간당 5번뿐이라 계정 몇 개로 구글 하루 한도를 채워 모든 사용자의 인증을 막을 수 있다. 사용자 하루 10번, 서버 전체 하루(한도보다 낮게)를 더하는 것을 추천한다.
* 새 주소의 공개 여부: 이슈대로 기존 이메일의 공개 여부를 잇는다. 공개였던 주소를 바꾸면 새 주소도 바로 공개다. "새로 넣은 항목은 비공개"(#33)와 다르므로 비공개로 시작할지 정한다.
* 만들기와 고치기의 차이: 만들기는 인증 없이 이메일을 받고(인증 안 됨) 고치기는 받지 않는다. 만들기에서도 받지 않게 할지 정한다(온보딩 화면에 영향).
* 링크의 토큰 위치: `?token=`은 웹 서버·nginx 접근 로그에 남는다. `#token=`(fragment)이면 서버로 가지 않는다. 웹 페이지를 만들 때 정한다(서버는 토큰을 본문으로만 받아 어느 쪽이든 그대로다).
