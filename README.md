# dearby-server

Dearby 백엔드 서버. Kotlin·Spring Boot·jOOQ·Flyway·PostgreSQL 17. 지금은 로그인(디스코드·구글·애플)·내 계정 API([docs/api/auth.md](docs/api/auth.md)), 조직 API([docs/api/organization.md](docs/api/organization.md)), 프로필 API([docs/api/profile.md](docs/api/profile.md)), 내 프로젝트 API([docs/api/project.md](docs/api/project.md))가 있다.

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

## 구조

`adaptor`(웹·DB·외부 제공자·보안) → `application`(서비스) → `domain`(도메인 타입·예외) 방향으로만 참조한다.

- `application/<도메인>`: 서비스와 데이터 타입. 컨트롤러는 서비스를 직접 부르고, auth는 user를 직접 부른다(한 방향). user는 auth를 참조하지 않는다. profile도 user를 직접 부르고(계정 확인·가입 시각) user는 profile을 참조하지 않는다. project는 주인 사용자로 user만 참조할 수 있고(한 방향) profile과는 서로 참조하지 않는다.
- `application/<도메인>/required`: 거꾸로 참조해야 하는 곳의 인터페이스(adaptor가 구현하는 포트, 다른 도메인이 구현하는 것). 저장소·외부 계정 제공자·관련 앱 링크 처리(App Store 공개 조회)·토큰 서명 포트는 adaptor가, user의 `IdentityProfile`은 auth의 `ExternalIdentity`가 구현한다.

## 마이그레이션

`src/main/resources/db/migration`에 `V{번호}__{설명}.sql`을 추가한다. 앱이 뜰 때 Flyway가 적용한다. DB 이름(테이블·컬럼)만 snake_case로 쓰고 JSON·쿼리·코드는 camelCase로 쓴다.
