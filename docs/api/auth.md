# 로그인 API

2026-11-08 결정: 로그인은 디스코드·구글·애플 세 가지만 쓴다. 패스키는 없다. 프로필과 핸들은 [프로필 API](profile.md)에 있다.

- 어느 제공자든 처음 로그인하면 그 자리에서 계정(역할 USER)을 만든다.
- 이메일로 계정을 합치지 않는다. 다른 제공자로 로그인하면 다른 계정이 된다. 한 계정으로 묶으려면 로그인한 상태에서 다른 제공자를 연결한다.
- 한 계정에는 제공자마다 외부 계정 하나만 연결된다. 외부 계정 하나는 한 계정에만 연결된다.

## 공통

- 기본 경로 `/v1`, JSON 이름은 camelCase, 시각은 ISO 8601이다.
- 폼·쿼리 값은 snake_case 이름도 받는다(같은 값이 두 이름으로 오면 camelCase가 이긴다). 예: 애플 콜백의 `id_token`. JSON 본문은 camelCase만 받는다.
- 오류 본문은 RFC 9457 ProblemDetail이다. `detail`은 사용자에게 보여도 되는 문장이고, 앱이 경우를 나눠야 할 때만 `code`가 붙는다. 앱은 상태 코드와 `code`로 분기하고 `detail`은 안내 문구로만 쓴다.

```json
{"type": "about:blank", "title": "Conflict", "status": 409, "detail": "마지막 로그인 수단은 해제할 수 없습니다", "instance": "/v1/identities/google", "code": "LAST_SIGN_IN_METHOD"}
```

### 인증과 인가

- 로그인한 사용자용 경로는 `Authorization: Bearer <accessToken>`이 필요하다. 토큰이 없으면 401이고 `WWW-Authenticate: Bearer` 헤더가 붙는다. 역할(USER)이 없는 토큰이면 403이다.
- 인가는 각 핸들러에 붙인 표준 애너테이션이 정한다: 로그인 사용자용은 `@RolesAllowed(UserRole.Name.USER)`, refresh·로그인·nonce·애플 웹 방식·로그아웃은 `@PermitAll`. 애너테이션이 빠진 핸들러가 있으면 서버가 뜨지 않는다.
- access token의 `roles` 클레임이 `ROLE_` 권한이 된다(`spring.security.oauth2.resourceserver.jwt.authorities-claim-name`·`authority-prefix`).
- Bearer가 붙어 있으면 어느 경로든 핸들러보다 먼저 확인한다. 그래서 앱은 refresh·로그인·nonce를 부를 때 만료된 access token을 `Authorization`에 붙이지 않는다. 잘못됐거나 만료된 Bearer가 오면 그 경로가 `@PermitAll`이어도 401이다.

### 토큰

로그인·refresh 성공 응답(TokenPair):

```json
{"accessToken": "<JWT>", "refreshToken": "<무작위 값>", "user": {"id": "<사용자 UUID>", "roles": ["USER"]}, "provider": "google"}
```

- access token: 서버가 `JWT_KEY_PATH`의 RSA 키로 서명한 RS256 JWT. `sub` 사용자 id, `roles` 역할, `iss` 서버(`JWT_ISSUER`), `exp` 1분 뒤.
- refresh token: JWT가 아닌 무작위 값. 90일. 서버에는 해시만 둔다. 한 번 쓰면 폐기하고 새 쌍을 준다(회전).
- `provider`: 이 세션을 연 로그인 제공자(`apple`·`google`·`discord`, `/v1/identities/{provider}`와 같은 값, #56). 애플 웹 방식(Android)도 `apple`이다. 서버가 refresh token 행(`refresh_tokens.provider`, `V17__refresh_token_provider.sql`)에 함께 두고 refresh로 회전할 때 그대로 잇는다. 칸은 늘 싣는다.
  - `null`: V17 전에 만든 세션과 그 회전. 그 세션은 어느 제공자로 열었는지 몰라 비워 둔다. 다시 로그인하면 값이 생긴다.
  - 연결 추가·끊기는 이 값을 바꾸지 않는다. 그래서 세션을 연 제공자를 끊었으면 이미 끊긴 제공자를 계속 가리킬 수 있다.
- 앱 동작: access token으로 401을 받으면 refresh를 한 번 한다. refresh도 401이면 저장한 토큰을 지우고 로그아웃 상태로 돌아간다. 네트워크 오류·5xx면 토큰을 남긴다. 동시에 여러 요청이 401을 받아도 refresh는 한 번만 한다(회전하므로 두 번째는 401이다).

## 엔드포인트

본문이 제공자마다 다른 로그인·연결은 제공자별 경로이고, 본문이 없거나 모두 같은 nonce·해제는 경로 변수 `{provider}`(apple·google·discord)로 받는다. 모르는 제공자 이름은 400이다.

| 메서드·경로 | 인가 | 요청 | 성공 응답 |
| --- | --- | --- | --- |
| POST /v1/auth/{provider}/nonce | 없음 | 없음 | 200 `{nonce}` (구글·애플, 10분, 한 번만) |
| POST /v1/auth/google | 없음 | `{idToken, nonce}` | 200 TokenPair |
| POST /v1/auth/apple | 없음 | `{idToken, nonce, code?, displayName?, redirectUri?}` | 200 TokenPair |
| POST /v1/auth/apple-web/start | 없음 | `{verifierHash}` | 200 `{authorizeUrl}` |
| POST /v1/auth/apple-web/callback | 없음 | 애플 form_post | 303 `dearby://auth/apple?code=…` 또는 `?error=cancelled\|failed` |
| POST /v1/auth/apple-web | 없음 | `{code, verifier}` | 200 TokenPair |
| POST /v1/auth/discord | 없음 | `{code, codeVerifier, redirectUri}` | 200 TokenPair |
| POST /v1/auth/refresh | 없음 | `{refreshToken}` | 200 TokenPair |
| POST /v1/auth/logout | 없음 | `{refreshToken}` | 204 (이미 무효여도 204) |
| GET /v1/users/me | USER | 없음 | 200 `{id, roles}` |
| DELETE /v1/users/me | USER | 없음 | 204 (탈퇴, 되돌릴 수 없다. 이미 탈퇴했거나 없는 계정이어도 204) |
| GET /v1/identities/me | USER | 없음 | 200 `{items: [{provider, email, displayName, avatarUrl, linkedAt}]}` |
| POST /v1/identities/google | USER | 로그인과 같다 | 204 |
| POST /v1/identities/apple | USER | 로그인과 같다 | 204 |
| POST /v1/identities/apple-web | USER | `{code, verifier}` | 204 |
| POST /v1/identities/discord | USER | 로그인과 같다 | 204 |
| DELETE /v1/identities/{provider} | USER | 없음 | 204 |

- 자기 자신의 자원은 `/{자원}/me`로 가리키고 서버가 토큰의 사용자로 찾는다(2026-11-09 사용자 결정, [README](../../README.md) "주소").
- 애플 웹 방식(Android)의 주소는 `apple-web` 한 칸으로 묶는다(2026-11-09 사용자 결정): 시작 `/v1/auth/apple-web/start`, 콜백 `/v1/auth/apple-web/callback`, 로그인 `POST /v1/auth/apple-web`, 연결 `POST /v1/identities/apple-web`.
- 로그인 응답은 새 계정이든 기존 계정이든 200이다. 처음 가입인지는 프로필이 있는지로 판단한다: `GET /v1/profiles/me`가 404 `PROFILE_NOT_FOUND`면 만들기 화면을 띄운다([프로필 API](profile.md)).
- 형식이 틀린 본문(빈 값, 틀린 모양)은 제공자 설정과 관계없이 400이다. 형식이 맞으면 꺼진 제공자는 503 `PROVIDER_DISABLED`다.

### 꺼진 제공자

설정 값이 비어 있는 제공자는 꺼진다. 서버는 그대로 뜨고 그 제공자의 경로만 503 `PROVIDER_DISABLED`를 준다. 아무 제공자도 설정하지 않아도 로컬 개발은 된다(refresh·내 계정 경로는 그대로 동작한다). 앱은 503 `PROVIDER_DISABLED`를 받으면 그 버튼을 숨긴다.

| 제공자 | 켜지는 조건 |
| --- | --- |
| 구글 | `GOOGLE_CLIENT_IDS`가 하나 이상 |
| 애플 | `APPLE_CLIENT_IDS`가 하나 이상. 웹 방식은 `APPLE_SERVICES_ID`·`APPLE_CALLBACK_URL`도 있어야 하고 없으면 `/v1/auth/apple-web/start`만 503 |
| 디스코드 | `DISCORD_CLIENT_ID`·`DISCORD_CLIENT_SECRET` 둘 다(redirect URI 허용 목록에는 앱 주소가 늘 들어간다) |

디스코드를 따로 끄려면 `DISCORD_CLIENT_ID`·`DISCORD_CLIENT_SECRET`을 비운다. 허용 목록에 앱 주소가 늘 들어가므로 `DISCORD_REDIRECT_URIS`를 비워 끄는 방법은 2026-11-12부터 없다.

### redirect URI 허용 목록

디스코드 로그인과 애플 웹(Apple JS) 로그인은 클라이언트가 보낸 `redirectUri`가 허용 목록에 글자 그대로 있을 때만 받는다(없으면 400이고 제공자를 부르지 않는다). 제공자(디스코드·애플)도 인가 요청과 코드 교환의 redirect URI를 검사하므로, 서버 목록이 하는 일은 둘이다: 같은 client id에 localhost가 등록돼 있어도 운영 서버는 운영 주소의 코드만 받게 하고, 잘못된 설정을 제공자 호출 전에 알린다.

서버는 이미 아는 주소로 목록을 만든다(2026-11-12 사용자 결정). 새 주소는 제공자 콘솔(디스코드 포털, 애플 Services ID)에만 등록하면 되고, `DISCORD_REDIRECT_URIS`·`APPLE_REDIRECT_URIS`는 아래 기본 목록 밖의 주소를 더할 때만 쓴다.

| 설정 | 디스코드 | 애플(Apple JS) |
| --- | --- | --- |
| `WEB_ORIGIN` | `<WEB_ORIGIN>/auth/discord/callback` | `<WEB_ORIGIN>/` |
| `ADMIN_ORIGIN` | `<ADMIN_ORIGIN>/auth/discord/callback` | `<ADMIN_ORIGIN>/` |
| `DISCORD_CLIENT_ID` | `discord-<DISCORD_CLIENT_ID>:/authorize/callback`(iOS·Android 앱) | 없음 |
| `DISCORD_REDIRECT_URIS`·`APPLE_REDIRECT_URIS` | 적은 값을 그대로 더한다 | 적은 값을 그대로 더한다 |

- 경로는 웹(dearby-web)·어드민(dearby-admin)이 인가 요청에 쓰는 값과 같다: 디스코드는 `location.origin`에 `/auth/discord/callback`(`DISCORD_CALLBACK_PATH`)을 붙이고, 애플은 `location.origin`에 `/`를 붙인다(`appleRedirectUri`, 끝 `/` 포함). 앱 주소는 iOS `WebSignIn`·Android `SignInController`가 만드는 값이다.
- `WEB_ORIGIN`·`ADMIN_ORIGIN`은 브라우저의 `location.origin` 모양으로 적는다(예: `https://dearby.wid.io.kr`, 기본 포트는 적지 않는다). 끝의 `/`는 서버가 떼고, 비어 있으면 그 주소의 항목만 만들지 않는다.
- 그 모양이 아니면 그 값만 목록에서 빼고 WARN 로그(`WEB_ORIGIN 값이 origin 모양이 아니라 허용 목록에서 뺍니다: …`)를 남기며, 서버는 그대로 뜬다. 모양이 아닌 것: 경로·쿼리·조각·사용자 정보가 붙었거나, scheme이 `https`가 아니거나(`http`는 `localhost`·`127.0.0.1`·`[::1]`일 때만 받는다), host가 없을 때. 운영 배포에 되돌리기가 없어 허용 목록에만 쓰는 값의 오타 하나로 API 전체가 내려가지 않게 했다(2026-11-12 결정). 뺀 결과는 아래 기동 로그의 목록에서 보인다. 덧붙이는 `*_REDIRECT_URIS`는 이 검사를 하지 않는다(앱 scheme 주소, 그 밖의 개발 주소).
- 비교는 글자 그대로다. 대소문자·포트 표기·끝 `/`를 서버가 맞춰 주지 않는다.
- 기본 목록과 환경 변수의 합집합이라, 환경 변수에 이미 적은 주소는 기본 목록과 겹쳐도 그대로 받는다.
- 서버는 기동할 때 최종 목록을 로그에 한 번 남긴다(`Discord redirect URIs: [...]`, `Apple redirect URIs: [...]`). 주소는 비밀이 아니다. 운영 배포(`scripts/deploy-prod.sh`)는 이 두 줄과 위 WARN 줄을 배포 출력에 함께 보인다.

## 구글

1. `POST /v1/auth/google/nonce`로 nonce를 받는다.
2. 앱의 구글 SDK 요청에 그 nonce를 그대로 넣는다(iOS `GIDSignIn`의 nonce, Android `GetGoogleIdOption`의 nonce).
3. SDK가 준 ID 토큰을 `POST /v1/auth/google {idToken, nonce}`로 보낸다. 연결은 같은 본문을 `POST /v1/identities/google`로 보낸다.

서버가 확인하는 것: 구글 공개키(`https://www.googleapis.com/oauth2/v3/certs`) 서명, `iss`가 `https://accounts.google.com` 또는 `accounts.google.com`, `aud`가 `GOOGLE_CLIENT_IDS` 중 하나, 만료, `nonce` 클레임이 서버가 발급한 값과 같고 아직 쓰지 않았는지. 계정 식별자는 `sub`다. 이메일은 `email_verified`가 true일 때만 저장하고 이름(`name`)·사진(`picture`)을 함께 둔다. 이름·사진 클레임은 구글이 늘 넣는다고 보장하지 않으므로 빠져 있으면 저장된 값을 그대로 둔다. 구글 토큰은 받지 않으므로 해제·삭제 때 폐기할 것도 없다.

`GOOGLE_CLIENT_IDS`에는 Android가 `serverClientId`로 쓰는 웹 클라이언트 id와 iOS 클라이언트 id를 쉼표로 함께 넣는다(두 SDK가 `aud`를 다르게 보낸다).

## 애플

### 네이티브(iOS)와 웹(Apple JS)

1. `POST /v1/auth/apple/nonce`로 nonce를 받는다.
2. 인가 요청에 그 nonce를 해시하지 않고 그대로 넣는다(iOS `ASAuthorizationAppleIDRequest.nonce`, scope `fullName`·`email`).
3. `POST /v1/auth/apple {idToken, nonce, code, displayName, redirectUri}`: `idToken`은 identity token, `code`는 authorization code, `displayName`은 첫 인가 때만 오는 이름, `redirectUri`는 웹만 보내는 인가 요청의 redirectURI(아래). 연결은 같은 본문을 `POST /v1/identities/apple`로 보낸다.

Apple JS(웹)는 Services ID로 같은 흐름을 쓴다. 그 Services ID도 `APPLE_CLIENT_IDS`에 넣는다.

- 웹은 `AppleID.auth.init`에 넣은 `redirectURI`를 글자 하나 다르지 않게 `redirectUri`로 보낸다(운영 `https://dearby.wid.io.kr/`, 끝 `/` 포함). 서버는 그 값이 허용 목록(위 "redirect URI 허용 목록": `WEB_ORIGIN`·`ADMIN_ORIGIN` 뒤에 `/`, `APPLE_REDIRECT_URIS`)에 글자 그대로 있는지 보고(없으면 nonce를 쓰지 않고 400), code를 애플 토큰으로 바꿀 때 `redirect_uri`로 쓴다. 애플은 이 값이 인가 요청의 것과 같아야 code를 바꿔 준다(애플 "Generate and validate tokens": "The destination URI provided in the authorization request … Authorization code requests require this parameter", 다르면 `invalid_grant`). Services ID의 Return URL에는 쓰는 주소(웹·어드민 주소 뒤에 `/`)를 등록한다(#44). 서버 환경 변수에는 다시 넣지 않는다.
- `redirectUri`를 보내지 않으면 전과 같다: `aud`가 Services ID인 code는 웹 방식(Android)의 서버 콜백 주소(`APPLE_CALLBACK_URL`)로, iOS(번들 ID)는 `redirect_uri` 없이 바꾼다. 그래서 `redirectUri`를 보내지 않는 웹은 code를 바꾸지 못해 애플 토큰이 저장되지 않는다(로그인은 된다).
- 빈 문자열도 허용 목록에 없으니 400이다. 보내지 않을 때는 칸을 빼거나 null로 둔다.

### 웹 방식(Android)

1. 앱이 무작위 verifier(43자 이상)를 만들고 `verifierHash = BASE64URL(SHA256(verifier))`(패딩 없음, 43자)를 `POST /v1/auth/apple-web/start`로 보낸다.
2. 받은 `authorizeUrl`을 Custom Tab으로 연다.
3. 애플이 Services ID의 Return URL(`APPLE_CALLBACK_URL`, 이 서버의 `/v1/auth/apple-web/callback`)로 form_post한다. 서버는 identity token을 확인하고 authorization code를 애플 토큰으로 바꾼 뒤 `dearby://auth/apple?code=<1회용>`으로 돌려보낸다. 취소면 `?error=cancelled`, 그 밖의 실패는 `?error=failed`다. 주소에 토큰은 싣지 않는다.
4. 앱은 그 code와 verifier로 `POST /v1/auth/apple-web`(로그인) 또는 `POST /v1/identities/apple-web`(연결)을 부른다. 결과 code는 10분, 한 번만 쓰고, verifier가 없는 다른 앱은 바꿔 갈 수 없다. 401이면 처음부터 다시 한다.

애플은 https Return URL만 받고 localhost를 받지 않는다. 그래서 로컬 서버로는 웹 방식을 끝까지 확인할 수 없다(https 터널이 필요하다).

### 서버가 확인하는 것

애플 공개키(`https://appleid.apple.com/auth/keys`) 서명, `iss`가 `https://appleid.apple.com`, `aud`가 `APPLE_CLIENT_IDS` 중 하나, 만료, `nonce`가 서버가 발급한 값과 같고 아직 쓰지 않았는지. 계정 식별자는 `sub`이고 이메일은 받은 그대로 둔다(가린 이메일 `@privaterelay.appleid.com`일 수 있다).

### 애플 토큰

App Store 심사 기준 5.1.1(v)에 따라 계정 삭제 때 애플 토큰을 폐기한다. 서버는 authorization code를 `.p8` 키(`APPLE_TEAM_ID`·`APPLE_KEY_ID`·`APPLE_PRIVATE_KEY_PATH`)로 서명한 client secret으로 애플 refresh token으로 바꿔 `apple_tokens`에 둔다(기존 서비스처럼 평문, 로그인·연결 뒤 저장하거나 바꾼다). 연결 해제·계정 삭제 때 그 토큰을 폐기한다. 키가 없거나 읽지 못하면, 또는 교환·저장·폐기가 실패하면 로그만 남기고 로그인·해제·삭제는 그대로 진행한다. 다음 로그인 때 다시 저장된다.

## 디스코드

### 흐름(PKCE)

1. 앱·웹이 `codeVerifier`(영문·숫자와 `-` `.` `_` `~`로 된 43~128자 무작위 값), `codeChallenge = BASE64URL(SHA256(codeVerifier))`, 무작위 `state`를 만든다.
2. 디스코드 인가 주소를 연다.

```
https://discord.com/oauth2/authorize?response_type=code&client_id=<DISCORD_CLIENT_ID>&scope=openid%20identify%20email&redirect_uri=<redirectUri>&state=<state>&code_challenge=<codeChallenge>&code_challenge_method=S256
```

   - iOS: `ASWebAuthenticationSession`, callback scheme `discord-<DISCORD_CLIENT_ID>`
   - Android: Custom Tab과 scheme `discord-<DISCORD_CLIENT_ID>`의 intent filter
   - 웹: 브라우저를 그 주소로 보내고 돌아오는 페이지(예: `/auth/discord/callback`)에서 `code`·`state`를 읽는다

3. 돌아온 주소의 `state`가 보낸 값과 같은지 앱·웹이 확인한다(`iss`가 있으면 `https://discord.com`인지도). `error=access_denied`면 사용자가 취소한 것이다.
4. `POST /v1/auth/discord {code, codeVerifier, redirectUri}`를 부른다. `redirectUri`는 2번의 값과 글자 하나까지 같아야 한다. 연결은 같은 본문을 `POST /v1/identities/discord`로 보낸다.

앱·웹은 디스코드 Client ID(공개 값)를 빌드 설정으로 가진다. 서버가 꺼져 있으면 4번에서 503 `PROVIDER_DISABLED`다.

### 서버가 확인하는 것

1. 서버 상태 없이 `redirectUri`가 허용 목록(위 "redirect URI 허용 목록")에 글자 그대로 있는지 본다(없으면 400, 디스코드를 부르지 않는다).
2. `https://discord.com/api/v10/oauth2/token`에 client id·client secret·`code`·`redirect_uri`·`code_verifier`로 코드를 바꾼다.
3. 받은 `id_token`을 디스코드 공개키(`https://discord.com/api/oauth2/keys`, RS256) 서명, `iss` `https://discord.com`, `aud` `DISCORD_CLIENT_ID`, 만료로 확인하고 `sub`(디스코드 사용자 id)로 계정을 정한다. 구글·애플과 같은 ID 토큰 구조다.
4. 받은 access token으로 `/users/@me`를 한 번 불러 이름(`global_name`, 없으면 `username`)·아바타·인증된 이메일(`verified`가 true일 때만)을 채운다. 그 `id`가 `sub`와 다르면 401이다.
   친구 추가에 쓰는 고유 사용자 이름(`username`)도 받은 그대로 저장한다(`user_identities.username`, fixabley/dearby-server#49). 프로필 연락처의 디스코드가 이 값을 보여 준다([프로필 API](profile.md) "연락처"). 형식은 보지 않는다.
   - 이 저장(`V11__identity_username.sql`) 전에 연결한 디스코드 계정은 사용자 이름이 비어 있고, 다음 디스코드 로그인이나 다시 연결(`POST /v1/identities/discord`) 때 채워진다.
   - 옛 디스코드 태그(이름 뒤 `#숫자`)는 저장하지 않는다. 디스코드 개발자 문서([User Object](https://docs.discord.com/developers/resources/user))는 `discriminator`를 "the user's Discord-tag"로만 적고 새 사용자 이름으로 옮긴 계정에서 어떤 값인지 밝히지 않는다(2026-11-09 확인). 아직 옮기지 않은 계정이 있다면 `username`만으로는 친구를 찾지 못할 수 있다.
5. 디스코드 토큰은 저장하지 않는다.

코드가 만료됐거나 이미 썼거나 verifier·redirect_uri가 맞지 않으면(`invalid_grant`) 401, scope에 `openid identify`가 없어 `id_token`이 오지 않으면 400, 디스코드가 응답하지 않거나 5xx·429·`invalid_client`(설정 오류)면 502다.

### 서버 콜백 대신 PKCE를 쓰는 이유

같은 디스코드 앱의 "디스코드 연결"(기존 서비스)은 서버 콜백 방식이다. 로그인은 클라이언트 PKCE가 더 맞아 이렇게 정했다.

- 디스코드 문서가 비밀 값을 가진 서버가 있는 모바일 앱에 권하는 방식이 이것이다: 앱이 PKCE로 인가 코드를 받아 code·verifier·redirect URI를 서버에 보내고, 서버가 client secret과 함께 바꾼다.
- 서버에 디스코드용 상태 표·콜백 경로·1회용 결과 code가 필요 없고 서버 호출이 한 번이다.
- iOS·Android·웹이 같은 흐름을 쓰고 redirect URI만 다르다.
- 로그인에는 결과를 묶을 Bearer가 없어서, 서버 콜백이면 Android에서 다른 앱이 가로챈 결과를 쓰지 못하게 하는 verifier 묶기(애플 웹 방식처럼)를 따로 만들어야 한다. PKCE는 그 일을 표준으로 한다.
- 대신 redirect URI를 클라이언트마다(앱 scheme, 웹 origin마다) 포털에 등록해야 하고, 클라이언트가 Client ID를 가져야 한다.

### 디스코드 개발자 포털에 등록할 redirect URI

포털 > 앱 > OAuth2 > Redirects에 아래 값을 등록한다. 서버는 같은 값을 오른쪽 설정으로 스스로 만들므로(위 "redirect URI 허용 목록") `DISCORD_REDIRECT_URIS`에 다시 넣지 않는다. 기존 "디스코드 연결"용 서버 콜백은 로그인에 쓰지 않는다.

| 쓰는 곳 | redirect URI | 서버가 만드는 설정 |
| --- | --- | --- |
| iOS·Android 앱(로컬·운영 같다) | `discord-<DISCORD_CLIENT_ID>:/authorize/callback` | `DISCORD_CLIENT_ID` |
| 운영 웹 | `https://dearby.wid.io.kr/auth/discord/callback` | `WEB_ORIGIN` |
| 운영 어드민 | `<어드민 주소>/auth/discord/callback` | `ADMIN_ORIGIN` |
| 로컬 웹 개발 서버(3000번 포트일 때) | `http://localhost:3000/auth/discord/callback` | 로컬 서버의 `WEB_ORIGIN` |
| 로컬 어드민 개발 서버(3001번 포트일 때) | `http://localhost:3001/auth/discord/callback` | 로컬 서버의 `ADMIN_ORIGIN` |

로컬 `.env.local` 예: `WEB_ORIGIN=http://localhost:3000`, `ADMIN_ORIGIN=http://localhost:3001`. 운영 서버에는 운영 주소만 넣으므로 포털에 localhost가 함께 등록돼 있어도 localhost의 코드는 받지 않는다.

앱 scheme은 디스코드 문서가 모바일에 쓰는 `discord-<앱 ID>:/authorize/callback` 모양을 따랐다. `dearby://auth/discord` 같은 다른 scheme을 포털이 받는지는 확인하지 않았다.

### 로컬에서 손으로 확인하기

웹 앱이 없어도 확인할 수 있다. 위 로컬 웹 redirect URI를 포털에 등록하고 로컬 서버에 `WEB_ORIGIN=http://localhost:3000`을 넣은 뒤, 1번 값으로 인가 주소를 브라우저에서 연다. 승인하면 브라우저가 `http://localhost:3000/auth/discord/callback?code=…&state=…`로 가며(페이지가 없어도 주소창에 보인다), 그 code와 codeVerifier로 `POST /v1/auth/discord`를 부른다. 인가 코드는 몇 분 안에 만료되고 한 번만 쓸 수 있다.

## 내 계정

### GET /v1/users/me

`{id, roles}`. `id`는 토큰의 `sub`와 같은 사용자 id, `roles`는 지금 DB에 있는 역할이다(예: `["USER"]`). 토큰은 맞지만 탈퇴했거나 지워진 계정이면 401이다(탈퇴 직후 1분 남은 access token).

계정 자원은 따로 두지 않는다(2026-11-09 사용자 결정): 간편 로그인만 쓰므로 id·역할이면 충분하다. 연결된 로그인은 `GET /v1/identities/me`에 있다. 계정 가입 시각은 주지 않고, 화면의 가입 시각은 내 프로필의 `joinedAt`(프로필을 만든 시각)이다.

### GET /v1/identities/me

`{items: [{provider, email, displayName, avatarUrl, linkedAt}]}`. `provider`는 소문자, `avatarUrl`은 구글 사진·디스코드 아바타(애플은 null), `linkedAt`은 연결 시각이다. 끊거나 떼어 낸 연결은 빠진다.

이름·이메일·사진과 디스코드 사용자 이름은 그 외부 계정으로 로그인하거나 다시 연결할 때마다 제공자가 준 최신 값으로 바뀐다(2026-11-09 결정). 디스코드 사용자 이름은 이 목록에 싣지 않고 프로필 연락처에서 보인다. `linkedAt`은 그대로다. 제공자가 빈 값으로 준 항목은 비운다(인증되지 않은 구글 이메일, 빈 값으로 온 구글 이름·사진, 지운 디스코드 아바타).

애플은 이름을 첫 인가 때만 준다. 그래서 다시 로그인할 때 이름이 비어 오면 저장된 이름을 그대로 둔다. 이메일은 애플이 다시 로그인할 때도 identity token에 넣으므로 받은 값으로 바꾼다.

구글은 이름(`name`)·사진(`picture`) 클레임을 ID 토큰에 늘 넣는다고 보장하지 않는다(구글 문서). 그래서 클레임이 빠져 오면 저장된 값을 그대로 두고, 빈 값으로 실려 오면 비운다(2026-11-09 사용자 결정).

이미 이 계정에 연결된 외부 계정을 다시 연결(`POST /v1/identities/…`)해도 로그인 때와 똑같이 바꾼다(2026-11-09 사용자 결정). 프로필([프로필 API](profile.md))은 로그인·연결 어느 쪽으로도 바꾸지 않는다.

### 연결: POST /v1/identities/{google|apple|apple-web|discord}

로그인한 상태에서 다른 제공자의 증표를 로그인과 같은 본문으로 보낸다. 같은 확인을 거쳐 204.

- 그 외부 계정이 이미 이 계정에 연결돼 있으면 이름·이메일·사진을 로그인 때처럼 바꾸고 204(`linkedAt`은 그대로)
- 다른 계정에 연결된 외부 계정이면 409 `IDENTITY_ALREADY_LINKED`
- 이 계정에 같은 제공자의 다른 계정이 이미 있으면 409 `PROVIDER_ALREADY_LINKED`(먼저 해제한다)

### 해제: DELETE /v1/identities/{provider}

204. 끊은 연결은 로그인·목록에서 빠지고 행은 30일 뒤 지운다(아래 "보관과 파기"). 끊은 뒤 같은 외부 계정으로 로그인하면 새 계정이고, 다른 계정에 연결할 수도 있다. 연결된 외부 계정이 하나뿐이면 409 `LAST_SIGN_IN_METHOD`, 그 제공자가 연결돼 있지 않으면 404다. 애플이면 보관한 애플 토큰을 폐기하고 지운다(폐기가 실패해도 해제는 된다). 두 수단을 동시에 해제해도 하나는 남는다(사용자 행을 잠근다).

### 탈퇴: DELETE /v1/users/me

204. 되돌릴 수 없다(아래 "탈퇴"). 앱은 확인을 받은 뒤 부르고, 성공하면 저장한 토큰을 지운다.

## 탈퇴

2026-11-10 사용자 결정(fixabley/dearby-server#71): 탈퇴하면 복구 없이 모든 로그인 수단을 끊고 데이터는 30일 뒤 파기만 한다. 2026-11-09의 30일 복구 결정(#22)을 대신한다. 복구(`PATCH /v1/users/me`)와 DELETED 역할은 없앴다.

### 흐름

1. 탈퇴(`DELETE /v1/users/me`, USER): 한 트랜잭션에서 계정에 탈퇴 시각을 찍고 그 계정의 로그인 연결을 모두 끊는다. 이어서 refresh token을 모두 지우고 보관한 애플 토큰을 폐기한다(실패해도 탈퇴는 된다). 이미 발급한 access token은 1분 안에 끝난다.
2. 프로필·프로젝트는 지우지 않고 감춘다: 공개 프로필과 그 핸들로 하는 신고는 404이고, 핸들은 그대로 쥐어 다른 사람이 쓰지 못한다. 30일 뒤 하루 한 번 작업이 내용을 파기한다(아래 "보관과 파기").
3. 탈퇴한 뒤 같은 외부 계정으로 로그인하면 새 계정이다(새 사용자 id, 프로필 없음). 옛 데이터는 되살리지 않고 옛 핸들도 2년 동안 쓸 수 없다. 그 외부 계정을 다른 계정에 연결할 수도 있다.
4. 탈퇴한 계정으로는 로그인·refresh하지 않는다. refresh token이 남아 있어도(아래) refresh는 401이다.

- 수단이 여럿인 계정도 모두 끊긴다. 어느 수단으로 로그인해도 새 계정이다.
- 탈퇴 직후 남은 access token(USER, 1분): `GET /v1/users/me`와 연결(`POST /v1/identities/…`)은 401, 연결 목록은 비어 있고 해제는 404다. 그 밖의 경로에서 만든 것은 탈퇴한 계정의 것으로 남아 보이지 않고 30일 뒤 함께 파기된다.
- 탈퇴와 겹쳐 진행 중이던 refresh가 넣은 새 refresh token 행은 탈퇴가 지우지 못하고 남을 수 있다(#69). 그 토큰으로 하는 refresh는 401이고 행은 계정 행이 지워질 때까지(2년) 남는다(쓸 수 없다. 401이면 폐기 표시도 되돌려진다). 그 refresh가 내준 access token은 1분 안에 끝난다.
- 탈퇴와 겹친 로그인도 같다: 로그인이 잠금 없이 사용자를 읽은 직후 탈퇴가 끝나면 탈퇴한 계정의 access token(1분)과 refresh token 행이 새로 생긴다. 그 refresh는 401이고 행은 위와 같이 남는다.
- 애플 연결(`POST /v1/identities/apple`)과 탈퇴가 수 밀리초 안에 겹치면, 탈퇴가 보관 토큰을 꺼낸 뒤에 저장된 애플 토큰은 폐기되지 않고 계정 행이 지워질 때까지 남을 수 있다.
- ADMIN이 탈퇴해도 같다. 역할 행은 계정 행과 함께 2년 뒤 지워진다.

### #71 전에 탈퇴한 계정

#71 전에는 탈퇴해도 연결을 30일 동안 두었다(복구용). 그렇게 연결이 남은 탈퇴 계정은 데이터 마이그레이션 없이 코드가 정리한다.

- 그 연결로 로그인하면 그 자리에서 그 계정의 연결을 모두 떼어 내고(refresh token 삭제, 보관한 애플 토큰 폐기) 새 계정을 만든다.
- 하루 한 번 작업이 탈퇴했는데 연결이 남은 계정을 찾아 같은 식으로 떼어 낸다. 배포 뒤 첫 작업에서 모두 정리된다.
- 그 계정의 refresh token(복구 화면까지 간 세션)으로 하는 refresh는 바로 401이다.
- 연결은 이미 없는데(복구하지 않기로 모두 끊음) refresh token만 남은 탈퇴 계정은 하루 한 번 작업이 건너뛴다. 그 토큰은 쓸 수 없고 행은 계정 행과 함께 지워진다.
- 첫 작업 전(최대 하루)에 다른 계정이 그 외부 계정을 연결하면 409 `IDENTITY_ALREADY_LINKED`다. 로그인은 그 자리에서 떼어 내므로 기다리지 않는다.
- 복구는 더 할 수 없다. 내용은 탈퇴한 날부터 30일 뒤 파기된다(전과 같다).

### 보관과 파기

| 무엇 | 언제 | 어떻게 |
| --- | --- | --- |
| refresh token | 탈퇴할 때 | 지운다 |
| 애플 토큰 | 연결이 살아 있는 상태를 벗어날 때(해제, 탈퇴) | 애플에 폐기를 요청하고 실패해도 행을 지운다 |
| 기기 토큰(알림) | 탈퇴 뒤 다음 하루 작업 | 지운다. 그 사이 보내기에서 빠진다 |
| 탈퇴한 계정의 알림 기록·알림 설정([알림 API](notification.md)) | 탈퇴 30일 뒤 | 지운다. 받는 사람만 보는 기록이라 그 사이에도 다른 사람에게 보이지 않는다. 탈퇴한 사람의 이름이 다른 사람이 받은 알림의 글에 들어 있으면(명함 교환을 요청한 사람 등) 그 알림은 아래 "알림 기록"대로 만든 지 90일까지 남는다 |
| 올린 공개 파일(프로필 사진, 프로그램 커버·로고, 조직 로고, 관련 앱 아이콘) | 바꾸거나 뗀 저장이 끝난 직후. 자원째 지우면 다음 하루 작업 | 저장소에서 지운다. 실패하면 하루 한 번 다시 지운다([업로드 API](uploads.md) "공개 파일 지우기") |
| 게스트 세션(가입하지 않은 사람이 웹에서 명함을 받은 기록. 세션 값의 해시와 받은 기록뿐이고 개인정보는 없다, [명함 건네기 API](card-exchange.md) "게스트") | 마지막으로 명함을 받은 지 30일 뒤 | 세션, 그 세션이 받은 건넨 기록, 이관 코드를 지운다. 가입해 옮기면 그때 세션을 지운다 |
| 탈퇴한 계정의 내용: 프로필 이름·실명·직업(지금 상태·현직업·희망 직무)·소개·사진·공개 여부·소셜 링크·링크·연락처(인증 여부 포함), 명함(담은 항목 포함, [명함 API](card.md)), 건넸거나 받은 명함의 기록(받은 사람의 메모 포함, [명함 건네기 API](card-exchange.md)), 프로젝트(관련 앱·저장소 포함), 연결의 이메일·이름·사진·사용자 이름, 그 사람이 더한 조직의 만든 사람 | 탈퇴 30일 뒤 | 프로필은 행을 남겨 핸들을 쥐고 내용만 비운다(사진은 키를 비운다). 그 사람이 현직업으로 더한 미확인 조직은 다른 사람이 고르고 있을 수 있어 지우지 않고 만든 사람만 비운다(#139). 명함 · 건넨 기록 · 프로젝트는 행을 지운다(그 사이 30일 동안 건넨 기록은 상대의 목록에서 빠진다). 연결(탈퇴할 때 이미 끊었다)은 식별자(제공자·subject)만 남긴다. 저장소에 올린 공개 파일(프로필 사진, 관련 앱 아이콘)도 이때 지운다([업로드 API](uploads.md) "공개 파일 지우기") |
| 탈퇴한 계정의 참가 기록: 담은 활동(지원함·찜·캘린더에만), 고른 구분, 단계 기록([참가 기록 API](participation.md)) | 탈퇴 30일 뒤 | 행을 지운다. 주인만 보는 기록이라 그 사이에도 다른 사람에게 보이지 않는다 |
| 탈퇴한 계정이 건 "열리면 알림"([발견 API](discover.md)) | 탈퇴 30일 뒤 | 행을 지운다. 그 사이 모집이 시작되면 보내지 않고 지워진다 |
| 탈퇴한 계정의 최소 정보: 계정 id, 연결된 로그인 식별자, 핸들 | 탈퇴 2년 뒤 | 계정 행을 지운다. 역할·연결·프로필·refresh token 행은 FK로 함께 지워지고 핸들이 풀린다. 신고의 신고한 사람·처리한 관리자 id는 비워진다 |
| 계정을 둔 채 지운 것: 지운 프로젝트, 끊은 연결 | 지운 지 30일 뒤 | 행을 지운다. 탈퇴하면서 끊은 연결은 탈퇴한 계정의 최소 정보라 2년 둔다 |
| 불러온 항목의 확인 기록과 GitHub 기여 수 기록(항목 키의 해시, [프로젝트 API](project.md) "확인 기록"·"기여 수") | 목록을 받은(센) 때부터 7일 | 지운다. 탈퇴 여부와 관계없다. 프로젝트에 저장된 확인 값은 프로젝트와 함께 간다 |
| 명함 교환의 일회용 코드(해시, [명함 건네기 API](card-exchange.md) "저장") | 끝난(만든 지 60초) 때부터 1일 | 지운다. 쓴 것 · 끈 것 · 지난 것 모두, 탈퇴 여부와 관계없다 |
| 신고 기록 | 만든 날부터 2년 | 지운다([신고 API](report.md)) |
| 지원팀 문의 | 처리 표시한 날부터 1년, 처리 전 문의는 접수한 날부터 3년 | 지운다([지원팀 문의 API](inquiry.md)) |
| 알림 기록([알림 API](notification.md) "보관") | 만든 지 90일 | 지운다. 탈퇴 여부와 관계없다 |
| 연락처 인증 기록(종류와 쓴 Firebase ID 토큰의 해시, [이메일 인증 API](email-verification.md)·[휴대폰 인증 API](phone-verification.md)) | 만든 때부터 1일 | 지운다. 탈퇴 여부와 관계없다. 주소·번호는 두지 않는다(프로필 연락처에만 있다). Firebase Authentication에 남는 주소·번호·uid는 이 서버 밖이고 클라이언트가 인증 뒤 지운다([휴대폰 인증 API](phone-verification.md) "한계") |

- 목적·항목·기간은 개인정보 처리방침에 적는다(서버 범위 밖).
- 같은 사람이 같은 외부 계정으로 다시 가입하면 새 계정이고 옛 데이터는 되살리지 않는다. 옛 핸들도 2년 동안 쓸 수 없다.
- 기간은 `Retention`(도메인)에 있다: 탈퇴한 계정의 내용 30일, 계정을 둔 채 지운 것 30일, 확인 기록 7일, 최소 정보·신고 2년, 문의 1년, 처리 전 문의 3년, 알림 기록 90일, 연락처 인증 기록 1일.

### 하루 한 번 작업

- `RetentionScheduler`가 매일 서울 시각 4시(`RETENTION_CRON`)에 `RetentionService`를 부른다. 순서: 탈퇴했는데 연결이 남은 계정(#71 전에 탈퇴)의 연결 떼어 내기(보관한 애플 토큰 폐기) → 프로필 내용 파기 → 건넨 기록 → 명함 → 지난 교환 코드 → 끝난 게스트 세션(그 세션이 받은 명함의 기록과 이관 코드 포함, [명함 건네기 API](card-exchange.md) "게스트") → 조직의 만든 사람 비우기 → 프로젝트 → 참가 기록 → 확인 기록 → 기기 토큰 · 알림 기록 · 알림 설정 → 연결 내용 지우기·끊은 연결·2년 지난 계정 → 신고 → 문의 → 연락처 인증 기록 → 공개 파일 지우기.
- 서버가 여럿이어도 한 곳에서만 돌게 PostgreSQL advisory lock(세션 잠금 `pg_try_advisory_lock`)을 잡는다. 다른 서버가 잡고 있으면 건너뛴다. 애플 폐기 같은 네트워크 호출이 있어 작업 전체를 트랜잭션 하나로 감싸지 않고 도메인마다 트랜잭션을 연다.
- 다시 돌려도 이미 지운 것은 건드리지 않는다. 중간에 실패하면 다음 날 이어서 한다.

### 클라이언트가 할 일

- 탈퇴: 되돌릴 수 없다고 알리고 확인을 받은 뒤 `DELETE /v1/users/me` → 저장한 토큰을 지우고 로그인 화면으로 간다.
- 복구 화면은 없앤다. 로그인·refresh 응답의 `user.roles`에 `DELETED`는 더 오지 않고 `PATCH /v1/users/me`는 없는 경로다.

### 저장

`V14__soft_delete.sql`이 만든다.

- `users.deleted_at`: 탈퇴한 시각. 프로필·프로젝트·기기 토큰은 탈퇴할 때 바꾸지 않고 조회가 이 칸을 읽어 뺀다.
- `user_identities.deleted_at`: 끊은 시각(탈퇴하면서 끊은 연결은 탈퇴 시각과 같다). 유일 키 `(provider, subject)`·`(user_id, provider)`는 이 칸이 빈 행에만 있는 부분 유일 인덱스다. 그래서 같은 외부 계정으로 새로 가입·연결할 수 있다. 행을 가리키는 대리 키 `id`를 두었다(도메인 id가 아니라 `apple_tokens`가 가리키는 저장용 키라 DB가 만든다).
- `apple_tokens.identity_id`: 그 토큰의 연결 행. 연결 행이 지워지면 함께 지워진다.
- `profiles.deleted_at`(내용을 파기한 시각, 그때 `name` 등은 비운다), `projects.deleted_at`(지운 시각).

## 오류

| 상태 | code | 언제 |
| --- | --- | --- |
| 400 | | 읽을 수 없는 본문, 형식이 틀린 값(`detail`에 칸 이름), 모르는 제공자 이름, nonce를 쓰지 않는 제공자에 nonce 요청, 허용 목록에 없는 디스코드 redirectUri, 디스코드 scope 부족, 허용 목록에 없는 애플 redirectUri(위 "redirect URI 허용 목록") |
| 401 | | access token 없음·잘못됨·만료(로그인 사용자용 경로, Bearer가 붙은 모든 경로), 제공자 증표 확인 실패, nonce·인가 코드·웹 방식 결과가 없음·만료·이미 씀, refresh token 무효, 탈퇴했거나 지워진 계정(refresh, `GET /v1/users/me`, 연결) |
| 403 | | 역할(USER)이 없는 토큰 |
| 404 | | 해제하려는 제공자가 연결돼 있지 않음 |
| 409 | `IDENTITY_ALREADY_LINKED` | 연결하려는 외부 계정이 다른 계정에 연결돼 있음 |
| 409 | `PROVIDER_ALREADY_LINKED` | 같은 제공자의 다른 계정이 이미 연결돼 있음 |
| 409 | `LAST_SIGN_IN_METHOD` | 마지막 로그인 수단은 해제할 수 없음 |
| 502 | | 제공자(공개키·토큰 교환·사용자 조회)가 응답하지 않거나 예상하지 못한 오류 |
| 503 | `PROVIDER_DISABLED` | 그 제공자의 설정이 비어 있음 |

## 설정

값은 환경 변수로 넣는다. 로컬은 `.env.local`(`.env.local.example` 참고)을 local 프로필이 읽는다. 외부 호출은 연결 5초·읽기 10초에서 끊는다(`spring.http.clients`).

| 키 | 뜻 |
| --- | --- |
| `JWT_KEY_PATH` | access token 서명용 RSA 개인키(PKCS#8 PEM) 경로. 없으면 기동할 때 만든다. 여러 서버·재배포 사이에 유지되는 경로여야 한다(필수) |
| `JWT_ISSUER` | access token의 `iss`(필수) |
| `WEB_ORIGIN`·`ADMIN_ORIGIN` | 웹·어드민 주소(origin, 예: `https://dearby.wid.io.kr`, 끝 `/` 없이). 디스코드·애플의 redirect URI 허용 목록을 이 주소로 만든다(위 "redirect URI 허용 목록"). 비어 있으면 그 주소의 항목만 빠지고, origin 모양이 아니면(`http`는 이 컴퓨터만) 그 값만 빼고 WARN 로그를 남긴다(기동은 계속) |
| `APPLE_CLIENT_IDS` | identity token `aud`로 받을 값(쉼표 구분): iOS 번들 ID, Services ID |
| `APPLE_SERVICES_ID` | 웹 방식 인가 요청의 client_id |
| `APPLE_CALLBACK_URL` | Services ID에 등록한 Return URL(이 서버의 `/v1/auth/apple-web/callback`, https) |
| `APPLE_REDIRECT_URIS` | 기본 허용 목록(`WEB_ORIGIN`·`ADMIN_ORIGIN` 뒤에 `/`) 밖에 Apple JS(웹)의 `redirectUri`로 더 받을 값(쉼표 구분, 글자 그대로 비교). 보통 비워 둔다. 목록 전체가 비어 있으면 `redirectUri`를 보낸 요청은 400 |
| `APPLE_TEAM_ID`·`APPLE_KEY_ID`·`APPLE_PRIVATE_KEY_PATH` | 애플 토큰 받기·폐기용 `.p8` 키(이 기기의 파일 경로) |
| `GOOGLE_CLIENT_IDS` | ID 토큰 `aud`로 허용할 OAuth 클라이언트 id(쉼표 구분) |
| `DISCORD_CLIENT_ID`·`DISCORD_CLIENT_SECRET` | 디스코드 개발자 포털 앱의 Client ID·Client Secret("디스코드 연결"과 같은 앱) |
| `DISCORD_REDIRECT_URIS` | 기본 허용 목록(앱 주소, `WEB_ORIGIN`·`ADMIN_ORIGIN`의 콜백) 밖에 더 받을 redirect URI(쉼표 구분, 글자 그대로 비교). 보통 비워 둔다 |
| `RETENTION_CRON` | 지운 것 파기 작업 시각(Spring cron, 초 분 시 일 월 요일, 서울 시각). 두지 않으면 매일 4시(`0 0 4 * * *`). 빈 값으로 두면 기동하지 않는다 |

## 기존 서비스(dearby-api)와 다른 점

- 패스키가 없다. 처음 보는 외부 계정은 202(`linkToken`)로 고르게 하지 않고 바로 계정을 만든다(`/register` 없음).
- 연결은 `linkToken` 대신 그 제공자의 증표를 보낸다. 다른 계정에 연결된 외부 계정은 400이 아니라 409 `IDENTITY_ALREADY_LINKED`, 같은 제공자 중복은 409 `PROVIDER_ALREADY_LINKED`다.
- 애플 nonce 응답은 `{nonce}`이고 로그인 본문은 `{idToken, nonce, code, displayName}`이다(기존 `{challengeId, nonce}`, `{challengeId, identityToken, authorizationCode, displayName}`).
- 디스코드 로그인이 새로 생겼다.
- 애플 토큰은 `user_identities`가 아니라 auth가 쓰는 `apple_tokens`에 둔다.
- 꺼진 제공자의 503에 `code: PROVIDER_DISABLED`가 붙고, 제공자 호출 실패는 401이 아니라 502다.
