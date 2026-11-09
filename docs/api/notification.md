# 알림 API

2026-11-09 사용자 결정(fixabley/dearby-server#53): 웹 알림은 브라우저 알림으로 받고, 보내기는 Firebase Cloud Messaging(FCM)으로 한다. 앞으로 Android(FCM 필수)·iOS(FCM이 APNs로 넘긴다)도 같은 보내기 길(FCM HTTP v1) 하나로 묶을 수 있어서다. 이번에는 알림 받을 준비까지다.

* 기기 토큰 등록·지우기(로그인 사용자, 기기마다 여러 개, 플랫폼 `WEB`·`ANDROID`·`IOS`)
* 시험 알림(내 기기 모두에)
* FCM이 다시는 쓸 수 없다고 한 토큰 지우기
* 알림 종류(새 모집 등)는 그 기능이 생길 때 붙인다.

알림은 user와 따로 둔 도메인이고 사용자 id만 참조한다. 탈퇴한 계정의 기기 토큰은 보내기에서 빼고 다음 하루 한 번 작업이 지운다(#22, [로그인 API](auth.md) "보관과 파기"). 복구하면 앱·웹이 시작할 때 다시 등록한다. 계정 행이 지워지면(탈퇴 2년 뒤) FK로도 지워진다.

## 공통

* 기본 경로·JSON 이름·오류 본문·인증은 [로그인 API](auth.md) "공통"과 같다.
* 모든 경로는 로그인 사용자용이다(`@RolesAllowed(UserRole.Name.USER)`). 토큰이 없으면 401이다.
* 열거 값은 대문자 이름 그대로 쓴다(`WEB`, `ANDROID`, `IOS`).

## 엔드포인트

| 메서드·경로 | 요청 | 성공 응답 |
| --- | --- | --- |
| POST /v1/push-tokens | `{token, platform}` | 200 `{id, platform, registeredAt}` |
| DELETE /v1/push-tokens/{id} | 없음 | 204 |
| POST /v1/notifications/test | 없음 | 200 `{sent, removed, failed}` |

### 주소를 이렇게 정한 까닭

* 기기 토큰은 토큰 값을 주소에 넣지 않는다. 주소는 nginx 접근 기록 같은 곳에 남고, 이 서버는 토큰 값을 기록에 남기지 않기로 해 왔다(로그인·GitHub 연결도 같다). 그래서 등록은 본문으로 받고, 지우기는 등록이 돌려준 `id`(`/{리소스}/{id}`)로 가리킨다.
* 등록은 같은 토큰이면 덮어쓰기라 `PUT`도 생각할 수 있지만 그러면 토큰이 주소에 들어간다. 만들거나 덮어쓰는 `POST /v1/push-tokens`로 두고, 새로 만들었는지와 관계없이 200이다.
* 시험 알림은 README "주소"의 "종류 이름으로 가리키는 자기 자원"(`/v1/social-links/github`와 같은 방식)이다: 주소의 종류 이름 `test`가 토큰 사용자에게 보내는 그 종류의 알림을 가리킨다. 깊이 2다.
* 내 기기 목록(`GET /v1/push-tokens/me`)은 쓰는 화면이 없어 만들지 않았다.

## 기기 토큰

### 등록: POST /v1/push-tokens

```json
{"token": "<FCM 등록 토큰>", "platform": "WEB"}
```

```json
{"id": "15d35aae-0842-4f00-93ef-2df651a2c83e", "platform": "WEB", "registeredAt": "2026-11-09T19:53:05.790882+09:00"}
```

* `token`은 기기의 FCM 등록 토큰이다. 웹은 Firebase JS SDK `getToken()`이 준 값 그대로다.
* 같은 토큰을 다시 올리면 행은 그대로이고 `id`도 같다. 플랫폼과 `registeredAt`(마지막으로 올린 시각)만 새로 한다. 그래서 앱·웹이 시작할 때마다(알림 권한이 있으면) 올려도 된다. FCM 문서도 토큰을 올릴 때마다 시각을 함께 남기라고 권한다([manage-tokens](https://firebase.google.com/docs/cloud-messaging/manage-tokens)).
* 다른 사용자가 등록한 토큰이면 이 사용자에게 옮긴다(같은 브라우저에서 다른 계정으로 로그인). 앞 사용자에게는 그 기기로 더 보내지 않는다. `id`는 그대로라 앞 사용자가 그 `id`로 지워도 지워지지 않는다(아래 "지우기").
* 응답에 토큰 값은 싣지 않는다. 클라이언트가 이미 가지고 있다.
* 토큰은 길이와 공백만 본다: 비었거나 1024자를 넘거나 공백이 들어 있으면 400이다. FCM은 토큰 모양과 최대 길이를 문서로 정해 두지 않았다. 지금 토큰은 160자 안팎이라 넉넉하게 잡았다.
* 알림 설정이 꺼져 있으면 503 `PROVIDER_DISABLED`다. 앱·웹은 이때 알림 켜기를 숨긴다.

### 지우기: DELETE /v1/push-tokens/{id}

* 등록이 돌려준 `id`로 지운다. 로그아웃하거나 알림을 끌 때 부른다.
* 늘 204다: 이미 지웠거나, 없거나, 다른 사용자의 것(다른 계정으로 옮겨 간 토큰)이어도 204이고 남의 것은 지우지 않는다. 로그아웃 흐름에서 다시 불러도 되게 하려는 것이다.
* 알림 설정이 꺼져 있어도 지운다.
* `id`가 UUID 모양이 아니면 400이다.

## 시험 알림: POST /v1/notifications/test

내 기기 모두에 같은 시험 알림을 한 번씩 보낸다.

```json
{"sent": 1, "removed": 1, "failed": 0}
```

* `sent`: FCM이 받은 기기 수. 기기에 실제로 떴는지까지는 알 수 없다.
* `removed`: FCM이 다시는 쓸 수 없다고 해서 지운 토큰 수(아래 "토큰 지우기").
* `failed`: 그 밖의 이유로 보내지 못한 기기 수. 토큰은 남긴다.
* 등록한 기기가 없으면 모두 0으로 200이다.
* 보내기 전에 FCM 보낼 권한(OAuth access token)을 받지 못하면 어느 기기에도 보낼 수 없어 502다.
* 실패해도 다시 보내지 않는다. 사용자가 다시 누르면 된다.

## 보내기

FCM HTTP v1 `POST https://fcm.googleapis.com/v1/projects/{projectId}/messages:send`를 기기마다 한 번 부른다. HTTP v1은 요청 하나에 대상 하나다([projects.messages.send](https://firebase.google.com/docs/reference/fcm/rest/v1/projects.messages/send)).

* 보낼 권한: 서비스 계정 키로 scope `https://www.googleapis.com/auth/firebase.messaging`의 OAuth access token을 받는다([Authorize send requests](https://firebase.google.com/docs/cloud-messaging/send/v1-api)). Google 인증 라이브러리(`com.google.auth:google-auth-library-oauth2-http`)가 받아 두고 만료가 가까울 때만 새로 받는다.
* `projectId`는 서비스 계정 키의 `project_id`다. 설정을 따로 두지 않는다.
* 기기 토큰·access token·FCM 응답 본문은 로그에 남기지 않는다. 상태 코드와 FCM 오류 이름만 남긴다.
* FCM 문서는 서비스 계정 키를 `GOOGLE_APPLICATION_CREDENTIALS`(Application Default Credentials)로 주라고 권한다. 이 서버는 키 경로를 `FCM_SERVICE_ACCOUNT_PATH`로 따로 받는다: ADC는 개발 Mac의 gcloud 사용자 자격 증명까지 찾아 쓰므로 키가 없을 때 꺼짐(503)이 분명하지 않고, 애플 키(`APPLE_PRIVATE_KEY_PATH`)와 같은 방식으로 두려는 것이다. 키 파일은 저장소에 넣지 않는다.

### 페이로드

```json
{
  "message": {
    "token": "<기기 토큰>",
    "notification": {"title": "Dearby 시험 알림", "body": "알림을 받을 준비가 됐어요"},
    "data": {"type": "TEST"},
    "webpush": {"fcm_options": {"link": "<FCM_WEB_ORIGIN>"}}
  }
}
```

* `notification`과 `data`를 함께 싣는다. 웹이 화면 안 알림과 시스템 알림을 둘 다 그릴 수 있게 하려는 것이다. 근거는 FCM 웹 수신 문서의 표다([js/receive](https://firebase.google.com/docs/cloud-messaging/js/receive)): 페이지가 앞에 있으면 notification·data·둘 다 모두 `onMessage`로 오고, 뒤에 있으면 `notification`이 있는 메시지는 SDK 서비스 워커가 시스템 알림을 자동으로 띄운다(`data`만 있으면 `onBackgroundMessage`에서 직접 그려야 한다). 두 경우를 함께 쓰는 권장 모양을 문서가 따로 적지는 않았고, 표에서 끌어낸 것이다.
* `data` 값은 문자열만 된다([Message](https://firebase.google.com/docs/reference/fcm/rest/v1/projects.messages)). `type`은 알림 종류 이름이다. 지금은 `TEST` 하나이고 알림 종류가 생기면 늘어난다.
* `webpush.fcm_options.link`는 시스템 알림을 눌렀을 때 열 주소다. FCM 문서는 https 주소만 된다고 적었다(Message, js/receive). 그래서 `FCM_WEB_ORIGIN`이 비었거나 https가 아니면(로컬 `http://localhost`) 이 칸을 빼고 보낸다. 2026-11-09 실제 호출에서는 http 링크를 넣어도 FCM이 요청을 거절하지는 않았다(본문 검사는 토큰 조회보다 먼저 한다: 아래 "토큰 지우기"의 본문 오류). 거절하지 않아도 눌렀을 때 열리는지는 문서를 따른다. data 메시지는 link를 쓰지 못해 FCM도 notification을 함께 싣기를 권한다(js/receive).
* JSON 이름은 FCM 문서대로 snake_case(`fcm_options`)다. 이 서버의 다른 JSON(camelCase)과 다르다.
* 레퍼런스는 `token` 칸을 `fid`(Firebase Installation ID)로 옮기라고 적고, 옮기는 동안 `token`도 FID를 받는다고 적었다(2026-11-09 확인). 웹 SDK `getToken()`이 주는 값은 등록 토큰이라 `token`으로 보낸다.
* Android·iOS 전용 설정(`android`·`apns`)은 아직 싣지 않는다. 앱이 붙을 때 정한다.

### 토큰 지우기

FCM 문서는 `UNREGISTERED`(404)와 `INVALID_ARGUMENT`(400)를 받으면 그 토큰을 지우라고 권하면서, `INVALID_ARGUMENT`는 본문이 틀려도 온다고 적었다([manage-tokens](https://firebase.google.com/docs/cloud-messaging/manage-tokens), [ErrorCode](https://firebase.google.com/docs/reference/fcm/rest/v1/ErrorCode)). 그래서 이렇게 가른다.

| FCM 응답 | 서버 |
| --- | --- |
| 2xx | `sent` |
| 404, `errorCode: UNREGISTERED` | 토큰을 지운다(`removed`) |
| 400, `errorCode: INVALID_ARGUMENT`이고 틀린 칸이 `message.token` | 토큰을 지운다(`removed`) |
| 그 밖(본문 오류인 400, 401·403 인증 오류, 429 한도 초과, 5xx, 응답 없음) | `failed`. 토큰은 남긴다 |

오류 본문은 문서에 없어 2026-11-09 가짜 토큰으로 실제로 보내 확인했다.

* 모양은 맞지만 없는 토큰(가짜 `…:APA91b…` 169자): 404, `{"error": {"status": "NOT_FOUND", "details": [{"@type": "type.googleapis.com/google.firebase.fcm.v1.FcmError", "errorCode": "UNREGISTERED"}]}}`
* 모양이 틀린 토큰(`not-a-token`, 1024자 `aaa…`): 400, `errorCode: INVALID_ARGUMENT`와 함께 `{"@type": "type.googleapis.com/google.rpc.BadRequest", "fieldViolations": [{"field": "message.token", "description": "The registration token is not a valid FCM registration token"}]}`
* 본문이 틀린 경우(일부러 예약된 data 키 `from`을 넣어 봄): 400, `errorCode: INVALID_ARGUMENT`이지만 `message.token` 위반이 없어 `failed`로 세고 토큰을 남겼다.

다시 보내기는 하지 않는다. FCM 문서는 429·5xx를 기다렸다가 다시 보내라고 권하지만([scale-fcm](https://firebase.google.com/docs/cloud-messaging/scale-fcm)) 시험 알림은 사용자가 다시 누르면 된다. 알림 종류가 생겨 서버가 스스로 보낼 때 정한다.

## 웹이 할 일

* Firebase 웹 앱 설정(apiKey·projectId·messagingSenderId·appId)과 웹 푸시 인증서의 공개 키(VAPID)로 `getToken({vapidKey, serviceWorkerRegistration})`을 부르고, 받은 토큰을 `POST /v1/push-tokens {token, platform: "WEB"}`로 올린다. 응답의 `id`는 지우기에 쓰도록 보관한다.
* 서비스 워커 `firebase-messaging-sw.js`가 있어야 `onMessage`도 받는다(js/receive).
* 페이지가 앞에 있을 때는 시스템 알림이 자동으로 뜨지 않는다. `onMessage(payload)`에서 `payload.notification.title`·`body`로 화면 안 알림을 그린다. 종류는 `payload.data.type`으로 가른다.
* 페이지가 뒤에 있으면 SDK가 `notification`으로 시스템 알림을 띄운다. 누르면 `FCM_WEB_ORIGIN`을 연다(https일 때만). 같은 주소가 열린 탭이 있으면 그 탭을 앞으로 가져온다(js/receive).
* 로그아웃·알림 끄기 때 `DELETE /v1/push-tokens/{id}`를 부른다. `getToken()`이 새 토큰을 주면 다시 올린다(옛 토큰은 FCM이 거절할 때 서버가 지운다).
* 서버가 503 `PROVIDER_DISABLED`를 주면 알림 켜기를 숨긴다.

## 오류

| 상태 | 언제 |
| --- | --- |
| 400 | 읽을 수 없는 본문(`token`·`platform`이 빠짐, 모르는 `platform`), 비었거나 1024자를 넘거나 공백이 든 토큰, UUID가 아닌 `id` |
| 401 | access token 없음·잘못됨·만료, 지워진 계정으로 등록 |
| 403 | 역할(USER)이 없는 토큰 |
| 502 | 시험 알림에서 FCM 보낼 권한(OAuth access token)을 받지 못함 |
| 503 `PROVIDER_DISABLED` | 알림 설정이 꺼져 있을 때의 등록·시험 알림 |

## 설정

| 키 | 뜻 |
| --- | --- |
| `FCM_SERVICE_ACCOUNT_PATH` | Firebase 서비스 계정 키(JSON) 파일 경로. 비었거나 읽지 못하면(파일 없음, 서비스 계정 키가 아님, `project_id` 없음) 기동은 되고 등록·시험 알림이 503 `PROVIDER_DISABLED`다. 읽지 못하면 기동할 때 경고를 남긴다 |
| `FCM_WEB_ORIGIN` | 브라우저 시스템 알림을 누르면 열 웹 주소(예: `https://dearby.wid.io.kr`). https가 아니면 링크 없이 보낸다 |

* 로컬: `.env.local`의 `FCM_SERVICE_ACCOUNT_PATH`에 키 파일의 절대 경로를 넣는다. 키 파일은 저장소 밖(또는 Git에서 빠진 `secrets/`)에 둔다.
* 운영: 배포 폴더의 `secrets/push/fcm-sender.json`에 두고 `FCM_SERVICE_ACCOUNT_PATH=/secrets/push/fcm-sender.json`(컨테이너 안 경로)로 채운다.
* 서비스 계정에는 보낼 권한(IAM `cloudmessaging.messages.create`)이 있어야 한다.

Firebase 콘솔에서 사용자가 할 일(같은 Firebase 프로젝트):

* 웹 앱을 추가해 웹 설정 값을 받는다(웹이 쓴다).
* Cloud Messaging > 웹 푸시 인증서에서 키 쌍을 만들어 공개 키(VAPID)를 받는다(웹이 쓴다).
* iOS로 보내려면 APNs 인증 키를 올린다(앱이 붙을 때).

## 저장

`V13__push_tokens.sql`이 만든다.

* `push_tokens`: `id`(지우기 주소에 쓴다), `token`(유일), `user_id`(사용자를 지우면 함께 지워진다), `platform`, `registered_at`(마지막으로 올린 시각).
* 등록은 `insert … on conflict (token) do update` 문장 하나다. 같은 토큰을 동시에 올려도 행은 하나이고 마지막 요청의 사용자에게 간다.

## 나중에 할 것

* 오래된 토큰 정리: FCM은 Android 토큰이 270일 동안 연결되지 않으면 만료로 보고, 한 달 넘게 연결되지 않은 토큰을 오래된 것으로 본다(manage-tokens). `registered_at`을 기준으로 정리하는 일은 서버가 스스로 보내기 시작할 때 정한다. 지금은 사용자마다 토큰 수에 상한이 없다.
* 알림 종류(새 모집 등)와 사용자의 알림 설정
* 실패한 보내기 다시 하기(429·5xx)
* Android·iOS 전용 페이로드, iOS APNs 인증 키
* `token`에서 `fid`로 옮기기(클라이언트 SDK가 FID를 줄 때)
