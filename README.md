# dearby-server

Dearby 백엔드 서버. Kotlin·Spring Boot·jOOQ·Flyway·PostgreSQL 17. 지금은 로그인(디스코드·구글·애플)·내 계정(탈퇴 포함) API([docs/api/auth.md](docs/api/auth.md)), 조직 API([docs/api/organization.md](docs/api/organization.md)), 프로그램·태그 API([docs/api/program.md](docs/api/program.md)), 활동 API([docs/api/activity.md](docs/api/activity.md)), 프로필 API([docs/api/profile.md](docs/api/profile.md)), 내 프로젝트 API([docs/api/project.md](docs/api/project.md)), 신고 API([docs/api/report.md](docs/api/report.md)), 지원팀 문의 API([docs/api/inquiry.md](docs/api/inquiry.md)), 알림 API(FCM 기기 토큰·시험 알림, [docs/api/notification.md](docs/api/notification.md))가 있다.

필요한 것: JDK 25, Docker

## 빌드

```sh
docker compose up -d
./gradlew build
```

`docker compose up -d`는 jOOQ 코드 생성용 DB `postgres-test`(127.0.0.1:5435)를 띄운다. 메모리에만 두어 재시작하면 비워진다.

빌드는 컴파일 전에 이 DB를 비우고(flywayClean) `src/main/resources/db/migration`을 적용한 뒤(flywayMigrate) 그 스키마로 jOOQ 코드를 만든다(jooqCodegen). 그래서 컴파일(`build`·`bootRun`)마다 이 DB가 떠 있어야 한다. 생성 코드는 `build/generated-sources/jooq`에 생기고 커밋하지 않는다.

접속 정보 기본값은 `postgres-test`다. 바꾸려면 Gradle 속성(`-PtestDbUrl`·`-PtestDbUser`·`-PtestDbPassword`)이나 환경 변수(`TEST_DB_URL`·`TEST_DB_USER`·`TEST_DB_PASSWORD`)를 쓴다. 빌드마다 비우는 DB라 이름이 `_test`로 끝나야 한다. 포트만 바꿀 때는 `TEST_DB_PORT`를 compose와 Gradle에 같은 값으로 준다.

## 린트

```sh
./gradlew lint     # ktlint 검사 + detekt. 코드 생성 DB 없이 돈다
./gradlew format   # ktlint로 서식을 고친다. 고칠 수 없는 위반은 남겨 알린다
```

서식은 ktlint 1.8.0(intellij_idea 스타일, 한 줄 120자)이 보고 규칙은 `.editorconfig`에 있다. IntelliJ도 같은 파일을 읽으므로 Reformat Code가 ktlint 위반을 만들지 않게 값을 맞춰 두었다. 다만 ktlint가 더 엄격한 곳(한 줄에 들어가는 클래스 머리 합치기 등)은 IntelliJ가 고쳐 주지 않으니 `./gradlew format`을 쓴다. 코드 냄새는 detekt 2.0.0-alpha.6이 기본 규칙에 `config/detekt/detekt.yml`의 조정만 얹어 본다. 둘 다 `check`에 들어 있어 `build`와 CI에서도 돈다.

파일을 저장할 때 그 파일만 고치려면 ktlint CLI를 쓴다(`brew install ktlint`, `ktlint -F 파일`). Gradle과 결과가 같으려면 CLI도 1.8.0이어야 한다.

커밋할 때는 `.githooks/pre-commit`이 `./gradlew lint`로 전체를 검사하고, 실패하면 커밋을 막는다. `./gradlew format`으로 고친 뒤 남은 위반(긴 문자열·와일드카드 import 등)은 손으로 고친다. 이 훅은 컴파일(`build`·`bootRun`)할 때 Gradle이 git에 연결해 둔다(`core.hooksPath=.githooks`, 작업 `installGitHooks`). git 저장소가 아니거나 CI면 건너뛴다.

## 로컬 실행

```sh
cp .env.local.example .env.local   # DB_*·JWT_* 값을 채운다. 로그인 제공자 값은 비워 두면 그 로그인만 꺼진다
docker compose --env-file .env.local --profile dev up -d
./gradlew bootRun
```

`--profile dev`는 개발용 DB `postgres`를 함께 띄운다. 데이터는 `data/postgres`에 남는다. `bootRun`은 local 프로필로 뜨고 `.env.local`의 값을 읽는다. 다른 환경에서는 같은 이름의 환경 변수로 넘긴다. access token 서명 키는 `JWT_KEY_PATH`(예: `data/jwt/private.pem`)에 없으면 처음 뜰 때 만든다.

## 운영 배포

운영은 이 저장소의 별도 배포 폴더(이 Mac의 git worktree)에서 `compose.prod.yaml`로 돌린다. 앱은 `127.0.0.1:${APP_PORT}`(기본 58866)에서만 열리고 바깥은 nginx가 `api.dearby.wid.io.kr`을 넘긴다. DB와 키는 배포 폴더의 `data/prod-postgres`·`secrets/`에 남는다(Git 제외).

```sh
cp .env.production.example .env.production   # DB 비밀번호·제공자 값을 채운다
TEST_DB_PORT=… ./gradlew bootJar               # jOOQ 코드 생성 DB가 필요하다(빌드 절)
docker compose -f compose.prod.yaml --env-file .env.production up -d --build
```

새 버전은 main에 병합하면 나간다(#85): main의 ci가 통과하면 `deploy` 워크플로가 같은 Mac의 self-hosted 러너에서 `scripts/deploy-prod.sh <커밋>`을 돌린다. 스크립트는 운영 DB를 `~/.dearby-server-backups`에 백업하고, 배포 폴더(`~/.dearby-server-deploy`)를 그 커밋으로 옮겨 `bootJar`와 위 `up -d --build`를 다시 한 뒤 바깥 주소로 확인한다(기대한 상태 코드가 아니면 실패). 병합이 곧 배포이므로 마이그레이션이 든 변경은 병합 전에 확인한다. 손으로 돌릴 때는 Actions의 Run workflow나 이 Mac에서 같은 스크립트를 부른다. 비밀 값은 GitHub에 두지 않고 배포 폴더의 `.env.production`에만 둔다. 마이그레이션은 앱이 뜰 때 Flyway가 한다. 내리기는 `docker compose -f compose.prod.yaml --env-file .env.production stop`(데이터는 남는다).

## 구조

`adaptor`(웹·DB·외부 제공자·보안) → `application`(서비스) → `domain`(도메인 타입·예외) 방향으로만 참조한다.

- `application/<도메인>`: 서비스와 데이터 타입. 컨트롤러는 서비스를 직접 부르고, auth는 user를 직접 부른다(한 방향). user는 auth를 참조하지 않는다. profile과 user는 서로 부르지 않는다(가입 시각은 프로필을 만든 시각이고, 지워진 계정은 프로필을 만들 때 사용자 FK 위반으로 안다. 디스코드 연락처의 사용자 이름은 프로필 저장소가 `user_identities`를 읽기만 해서 채운다, #49). project는 주인 사용자로 user만 참조할 수 있고(한 방향) profile과는 서로 참조하지 않는다. verification(불러온 항목의 확인 기록 #82, GitHub 기여 수 기록 #84)은 사용자 id만 참조하고 다른 도메인을 부르지 않는다. 목록을 돌려주는 project(Play Console·App Store Connect)와 profile(GitHub 저장소 목록, GitHub 기여 수)이 기록을 남기고 project가 저장할 때 찾아본다(한 방향). report는 신고 도메인마다 대상 찾기 구현을 두고 프로필 신고는 profile을 부른다(한 방향). user·profile은 report를 모른다. notification(알림)은 사용자 id만 참조하고 다른 도메인을 부르지 않는다(계정을 지우면 기기 토큰은 FK로 함께 지워진다, #53). inquiry(지원팀 문의)도 사용자 id만 참조하고 다른 도메인을 부르지 않는다(#70). program(프로그램)은 organization(여는 조직의 요약)과 tag(태그 사전)를 한 방향으로 부르고 그 둘은 program을 모른다(#94). tag는 다른 도메인을 참조하지 않는다. activity(활동과 일정)는 program을 한 방향으로 부르고 program은 activity를 모른다(#95). 프로그램이 있는 조직, 활동이 있는 프로그램, 붙인 곳이 있는 태그의 삭제는 DB 외래 키가 막는다(조직·프로그램 저장소는 그 외래 키의 이름만 알아 409 `HAS_PROGRAMS`·`HAS_ACTIVITIES`로 바꾼다). 탈퇴는 `users.deleted_at`에만 찍히고(#22) profile·project·notification의 저장소가 그 칸을 읽기만 해서 탈퇴한 주인의 것을 뺀다.
- `application/retention`: 지운 것 파기(#22, [docs/api/auth.md](docs/api/auth.md) "보관과 파기")의 순서만 잡는다. auth·user·profile·project·verification·notification·report·inquiry를 한 방향으로 부르고 그쪽은 retention을 모른다. 기간은 `domain/Retention`, 대상은 도메인마다의 서비스가 정한다. 하루 한 번 `adaptor/scheduling`의 `RetentionScheduler`가 PostgreSQL advisory lock을 잡고 부른다.
- `application/<도메인>/required`: 거꾸로 참조해야 하는 곳의 인터페이스(adaptor가 구현하는 포트, 다른 도메인이 구현하는 것). 한 방향으로 참조하는 곳에는 인터페이스를 두지 않고 구체 클래스를 쓴다. 저장소·관련 앱 링크 처리(App Store 공개 조회)·Play Console 앱 목록(`GooglePlayAppLister`)·App Store Connect 앱 목록(`AppStoreConnectAppLister`)·토큰 서명·GitHub 계정 확인·저장소 목록·가져오기·기여 수 세기(소셜 링크 GitHub 연결의 `GitHubAccountVerifier`·`GitHubRepositoryLister`·`GitHubRepositoryImporter`·`GitHubContributionCounter`)·알림 보내기(`PushSender`)·확인 기록 항목 키 해시(`ItemKeyHasher`) 포트는 adaptor가, 로그인 제공자 포트 `LoginProvider`와 그 증표·외부 계정·제공자 토큰(`ProviderCredential`·`ExternalIdentity`·`ProviderToken`)은 `adaptor/identity`가, user의 `IdentityProfile`은 auth의 `ExternalIdentity`가 구현한다.
- application에는 로그인 제공자 이름(애플·구글·디스코드)을 쓰지 않는다. 제공자마다 다른 일(nonce, 로그인 뒤 후처리, 보관한 토큰과 그 폐기)은 `LoginProvider`의 기본 구현을 그 제공자가 바꿔서 하고, `LoginProviders`가 제공자 구현 목록을 `IdentityProvider` 키로 묶어 고른다(겹치거나 빠진 제공자가 있으면 기동하지 않는다). 관련 앱 링크 종류도 같은 방식으로 `AppLinkResolvers`가, 신고 도메인의 대상 찾기는 `ReportTargetResolvers`가 고른다.
- `adaptor/identity/<제공자>`: 그 제공자의 구현을 모은다. 증표 확인·nonce, 증표(로그인·연결 요청 본문)와 계정 타입, 애플은 애플 토큰 보관·폐기와 웹 방식(Android) 흐름·컨트롤러까지. 여러 제공자가 함께 쓰는 것(ID 토큰 확인, 로그인 중간 상태 `sign_in_states`)은 `adaptor/identity`에 둔다.
- `adaptor/sociallink/<서비스>`: 연결해서 넣는 소셜 링크의 그 서비스 호출(GitHub 토큰 교환·사용자 조회). 로그인 제공자가 아니라서 `adaptor/identity`와 나눈다.
- `adaptor/push/fcm`: 알림 보내기(`PushSender`)의 Firebase Cloud Messaging HTTP v1 구현. 서비스 계정 키로 OAuth access token을 받는다.
- `adaptor/persistence`: application 저장소 포트의 jOOQ 구현. 외부 로그인에만 쓰는 저장(`sign_in_states`·`apple_tokens`)은 그것을 쓰는 `adaptor/identity`에 둔다.
- `adaptor/web`: 컨트롤러는 로그인한 사용자를 `User` 파라미터로 받는다(2026-11-09 사용자 요청, #23). `UserArgumentResolver`가 access token만으로 `User(id, roles)`를 만들고 DB는 보지 않는다. 비로그인으로도 부르는 `@PermitAll` 핸들러는 `User?`로 받는다. `User`는 다른 인자 뒤에 둔다: 인자는 순서대로 읽으므로 형식이 틀린 요청은 토큰이 없어도 400이 먼저 나온다(지금까지의 동작).

## 규칙

2026-11-09 사용자 결정(#35): 도메인을 바꾸는 일은 application이 도메인 객체의 메서드를 불러서 한다. 새로 쓰거나 고치는 코드부터 적용하고, 나머지는 soft delete(#22) 전에 도메인별로 옮긴다.

- 상태를 바꾸는 일과 그 규칙은 도메인 객체의 메서드에 둔다. 도메인 객체는 불변이고 메서드는 새 객체를 돌려준다. 생성 규칙은 생성자(init)에서 검사해 copy로도 우회되지 않게 한다.
- application은 순서만 잡는다: 불러오기 → 도메인 메서드 → 저장, 트랜잭션. 여러 객체·DB·외부가 필요한 확인(유일성, 위쪽 경로 모으기, App Store 조회 등)은 application이 모아 메서드에 넘긴다.
- 시각과 id는 application이 만들어 넘긴다. 도메인은 저장소·시계·네트워크를 모른다.
- 동시 수정은 같은 트랜잭션에서 행을 잠그고(select for update) 불러와 막는다. version 칸은 클라이언트가 옛 데이터로 덮는 것을 막아야 할 때만 둔다(지금은 없다).
- user·연결된 외부 계정(identity)은 로그인·회원가입·연결(link·unlink)·탈퇴 흐름에서만 바꾼다. 다른 흐름(프로필 등)에서는 읽기만 한다(2026-11-09 사용자 결정). 보관 기간이 지난 것의 파기도 탈퇴 흐름이다(#22).
- 사용자 리소스는 바로 지우지 않는다(soft delete, #22): 계정·연결·프로젝트는 `deleted_at`을 찍고 조회에서 빼며, 보관 기간이 지나면 하루 한 번 작업이 파기한다. 로그인 토큰(refresh·애플 토큰)은 바로 지운다.

## 이름

주입받는 필드와 인자(생성자, `@Bean` 메서드)는 타입 이름을 소문자로 시작해 그대로 쓴다: `userService`·`tokenService`·`userRepository`·`userIdentityRepository`·`refreshTokenRepository`·`dslContext`. 서비스와 저장소가 같은 복수형(`users`·`identities`)으로 불려 헷갈리지 않게 하려는 것이다(2026-11-09 결정). 복수형은 `Map`·`List`처럼 여러 개를 담은 것에만 쓴다(`loginProviders`).

## 주소

2026-11-09 사용자 결정: API 주소는 RESTful하게 쓰고 깊이 4 이상은 피한다. 깊이는 버전 접두어 `/v1`을 빼고 센다(`/v1/profiles/handle/{handle}`은 3).

- 자기 자신의 자원은 `/{리소스}/me`로 가리키고 토큰의 사용자(sub)로 찾는다: `/v1/users/me`, `/v1/profiles/me`, `/v1/projects/me`, `/v1/identities/me`.
- 특정 자원은 `/{리소스}/{id}`(핸들로 가리키는 자원은 그 키)로 가리키고 토큰을 해석해 인가를 판단한다: `/v1/projects/{projectId}`(주인이 아니면 403), `/v1/profiles/{handle}`, `/v1/organizations/{id}`.
- 한 자원에 딸린 목록은 그 자원 주소 아래에 둔다(깊이 3): 하위 조직 `GET /v1/organizations/{id}/children`(2026-11-09 사용자 결정, #29), 조직의 프로그램 `GET /v1/organizations/{id}/programs`(#94, 컨트롤러는 program 쪽에 둔다), 프로그램의 활동 `GET /v1/programs/{id}/activities`(#95, 컨트롤러는 activity 쪽에 둔다).
- 종류 이름으로 가리키는 자기 자원은 `/{리소스}/{종류}`로 쓰고 토큰의 사용자로 찾는다: `DELETE /v1/identities/{provider}`, `POST·PATCH·DELETE /v1/social-links/github`, `GET·POST /v1/social-links/github/repositories`, `POST /v1/social-links/github/contributions`, 시험 알림 `POST /v1/notifications/test`.
- 기록에 남기지 않을 값(FCM 기기 토큰)은 주소에 넣지 않는다. 본문으로 등록하고 서버가 준 id로 가리킨다: `POST /v1/push-tokens`, `DELETE /v1/push-tokens/{id}`(#53).
- 문자 그대로의 `/me`가 `/{id}`보다 먼저 맞는다. 그래도 헷갈리지 않게 `me`는 핸들 예약어다.
- 저장하지 않는 조회는 GET으로 받는다(`GET /v1/related-apps/preview?url=`).
- 로그인 주소는 동작 이름을 그대로 두고 애플 웹 방식만 `apple-web` 한 칸으로 묶는다(2026-11-09 사용자 결정): `/v1/auth/apple-web/start`·`/v1/auth/apple-web/callback`, 로그인 `POST /v1/auth/apple-web`, 연결 `POST /v1/identities/apple-web`.

## 마이그레이션

`src/main/resources/db/migration`에 `V{번호}__{설명}.sql`을 추가한다. 앱이 뜰 때 Flyway가 적용한다. DB 이름(테이블·컬럼)만 snake_case로 쓰고 JSON·쿼리·코드는 camelCase로 쓴다.
