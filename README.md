# dearby-server

Dearby 백엔드 서버. Kotlin·Spring Boot·jOOQ·Flyway·PostgreSQL 17. 지금은 로그인(디스코드·구글·애플)·내 계정(탈퇴 포함) API([docs/api/auth.md](docs/api/auth.md)), 조직 API([docs/api/organization.md](docs/api/organization.md)), 프로그램·태그 API([docs/api/program.md](docs/api/program.md)), 지역 · 분야 API(활동 장소의 시 · 도와 태그로 묶은 프로그램, [docs/api/region-field.md](docs/api/region-field.md)), 활동 API(일정과 일정그룹, 선발 단계, 구분과 그 방식, 자격의 필수·우대 조건, [docs/api/activity.md](docs/api/activity.md)), 참가 기록(내 활동, 찜과 찜한 활동, 앱 참여 신청과 지원서 질문, 지난 활동 추가: "참여했어요" · 호스트 참여 확인 요청 · 목록에 없는 활동의 등록 요청과 개인 기록) API([docs/api/participation.md](docs/api/participation.md) "지난 활동 추가"), 챕터와 과제 API(일정과 과제를 묶는 챕터, 과제와 링크 제출, 마감 알림, [docs/api/assignment.md](docs/api/assignment.md)), 시간표 API(전체 시간 안의 시간표 항목과 기본 보기, 항목 담기와 내 일정, 내 시간표, 홈의 오늘, [docs/api/timetable.md](docs/api/timetable.md)), 캘린더 내보내기 API(회원마다의 ics 구독 주소, [docs/api/calendar-feed.md](docs/api/calendar-feed.md)), 발견 API(프로그램마다 대표 회차 한 줄인 목록, 분야 · 조직, 공개 이름 검색(끝난 활동 · 지난 기수까지 `includeEnded`), 열리면 알림, [docs/api/discover.md](docs/api/discover.md)), 맞춤 대기열 API(프로필과 활동 기록(찜 포함)으로 고른 오늘의 묶음과 근거형 이유, 반응 신호, 옛 관심 표시한 활동, [docs/api/recommendation.md](docs/api/recommendation.md)), 팔로우 API(조직 · 시리즈 팔로우, 팔로워 수, 새 모집 알림, [docs/api/follow.md](docs/api/follow.md)), 프로필 API(직업 포함, 닉네임과 실명, [docs/api/profile.md](docs/api/profile.md)), 명함 API(프로필 항목을 골라 묶은 명함 5장까지와 기본 명함, [docs/api/card.md](docs/api/card.md)), 명함 건네기 API(QR 교환의 일회용 코드, 받은 명함 · 건넨 명함, 명함을 받은 사람이 보는 프로필, [docs/api/card-exchange.md](docs/api/card-exchange.md)), 참가자 목록에서 공유 API(활동의 확정된 참가자끼리 보는 목록과 목록에서 명함 건네기, [docs/api/contact-share.md](docs/api/contact-share.md)), 소속 인증과 활동 등록 API(기관 이메일로 최하위 조직의 소속, 사용자 프로그램의 조직 등록, 동아리 등록 요청, [docs/api/affiliation.md](docs/api/affiliation.md)), 참가자 목록에서 공유 API(활동의 확정된 참가자끼리 보는 목록과 목록에서 명함 건네기, [docs/api/contact-share.md](docs/api/contact-share.md)), 직무 분류 API(이름은 언어마다 두고 `Accept-Language`로 하나를 고른다, [docs/api/job-category.md](docs/api/job-category.md) "이름의 언어"), 직급 분류 API(직무 분류와 같은 모양, 프로필 현직업에서 고른다. 조직에서 쓸 직급은 종류 기본값과 조직에 붙인 직급을 상위 조직에서 물려받는다, [docs/api/rank-category.md](docs/api/rank-category.md) "조직에서 쓸 직급"), 내 프로젝트 API([docs/api/project.md](docs/api/project.md)), 신고 API([docs/api/report.md](docs/api/report.md)), 회원 차단 API([docs/api/block.md](docs/api/block.md)), 팀 API(팀 설정, 지원 전 팀 꾸리기와 초대, 팀으로 지원 · 팀 단위 선발, 활동 안 팀 꾸리기, 호스트의 팀 나누기, [docs/api/team.md](docs/api/team.md)), 권한 · 역할 API(조직 · 프로그램 · 활동 쓰기의 판정, 역할과 부여, [docs/api/role.md](docs/api/role.md)), 지원팀 문의 API([docs/api/inquiry.md](docs/api/inquiry.md)), 알림 API(FCM 기기 토큰·시험 알림, 알림 기록·목록·읽음·설정과 다른 도메인이 부르는 알림 남기기, [docs/api/notification.md](docs/api/notification.md)), 파일 업로드 API([docs/api/uploads.md](docs/api/uploads.md)), 이메일 인증 API(프로필 이메일을 바꿀 때 Firebase 이메일 링크 로그인 토큰, [docs/api/email-verification.md](docs/api/email-verification.md)), 휴대폰 인증 API(프로필 전화를 바꿀 때 Firebase 전화 인증 토큰, [docs/api/phone-verification.md](docs/api/phone-verification.md)), 자동 수집 API(수집 배치의 서비스 토큰 · 결과 올리기 · 중복 판정, 운영자의 확인 · 공개 · 정답 라벨, 지침 판과 최적화, [docs/api/collection.md](docs/api/collection.md)), 장소 API(도로명주소 · OSM 장소 검색과 지도에서 찍은 점의 주소, 글자 주소의 좌표 · 시 · 도 정규화와 기존 장소 채우기, [docs/api/place.md](docs/api/place.md))가 있다.

필요한 것: JDK 25, Docker

## 빌드

```sh
docker compose up -d
./gradlew build
```

`docker compose up -d`는 jOOQ 코드 생성용 DB `postgres-test`(127.0.0.1:5435)를 띄운다. 메모리에만 두어 재시작하면 비워진다.

빌드는 컴파일 전에 이 DB를 비우고(flywayClean) `src/main/resources/db/migration`을 적용한 뒤(flywayMigrate) 그 스키마로 jOOQ 코드를 만든다(jooqCodegen). 그래서 컴파일(`build`·`bootRun`)마다 이 DB가 떠 있어야 한다. 생성 코드는 `build/generated-sources/jooq`에 생기고 커밋하지 않는다.

접속 정보 기본값은 `postgres-test`다. 바꾸려면 Gradle 속성(`-PtestDbUrl`·`-PtestDbUser`·`-PtestDbPassword`)이나 환경 변수(`TEST_DB_URL`·`TEST_DB_USER`·`TEST_DB_PASSWORD`)를 쓴다. 빌드마다 비우는 DB라 이름이 `_test`로 끝나야 한다. 포트만 바꿀 때는 `TEST_DB_PORT`를 compose와 Gradle에 같은 값으로 준다.

자동 테스트는 권한 판정 · 부여 규칙(#136의 17개, 사용자 합의)만 있고 `build`가 함께 돌린다(`./gradlew test`). DB가 필요한 셋은 같은 `postgres-test`에 붙어 쓰고 되돌린다([docs/api/role.md](docs/api/role.md) "자동 테스트"). 그 밖의 자동 테스트는 쓰지 않는다.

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

`--profile dev`는 개발용 DB `postgres`를 함께 띄운다. 데이터는 `data/postgres`에 남는다. `bootRun`은 local 프로필로 뜨고 `.env.local`의 값을 읽는다. 다른 환경에서는 같은 이름의 환경 변수로 넘긴다. access token 서명 키는 `JWT_KEY_PATH`(예: `data/jwt/private.pem`)에 없으면 처음 뜰 때 만든다. 디스코드·애플 로그인의 redirect URI는 서버가 허용 목록 없이 모양만 보므로 새 주소(웹·어드민·앱)는 제공자 콘솔에만 등록한다([docs/api/auth.md](docs/api/auth.md) "redirect URI 검사").

### 파일 저장소(AWS S3)

업로드는 클라이언트가 S3 버킷에 바로 올린다([docs/api/uploads.md](docs/api/uploads.md)). 2026-11-09 사용자 결정으로 개발에도 로컬 저장소를 띄우지 않고 실제 AWS S3를 쓴다. 서버는 `STORAGE_*`로 버킷에 붙고, 비워 두면 업로드만 503이고 서버는 뜬다.

개발과 운영은 버킷을 나눈다(예: `dearby-uploads-dev`·`dearby-uploads-prod`, 이름은 전 세계에서 하나라 겹치면 뒤에 글자를 붙인다). 버킷마다 IAM 키를 따로 두면 개발 키로 운영 파일을 건드릴 수 없고, CORS는 버킷 단위라 개발 출처(localhost)가 운영 버킷에 열리지 않으며, 비용도 버킷별로 보인다. 한 버킷을 접두어로 나누면 이 셋을 정책 조건으로 일일이 막아야 한다.

AWS 콘솔에서 할 일(개발 버킷 기준이고 운영 버킷도 같은 순서로 따로 한다. 아래 `<버킷>`은 만든 버킷 이름):

1. 버킷 만들기: 리전은 아시아 태평양(서울) `ap-northeast-2`. 이름에 점(.)을 넣지 않는다(가상 호스트 주소의 TLS 인증서가 맞지 않는다). 객체 소유권은 ACL 비활성화(기본), 버전 관리·암호화는 기본값.
2. 퍼블릭 액세스 차단(버킷 → 권한): 정책으로 주는 공개를 막는 두 칸(BlockPublicPolicy·RestrictPublicBuckets)만 끄고 ACL로 주는 공개를 막는 두 칸(BlockPublicAcls·IgnorePublicAcls)은 켜 둔다. 계정 단위 차단이 켜져 있으면 거기서도 같은 두 칸을 끈다.
3. 버킷 정책(버킷 → 권한): 공개 읽기는 `public/`만 연다. 목록 보기·`tmp/` 읽기는 열지 않는다.

   ```json
   {"Version": "2012-10-17", "Statement": [{"Sid": "PublicRead", "Effect": "Allow", "Principal": "*", "Action": "s3:GetObject", "Resource": "arn:aws:s3:::<버킷>/public/*"}]}
   ```

4. CORS(버킷 → 권한): 브라우저가 바로 올릴 웹 출처. 개발 버킷은 웹 개발 서버 주소, 운영 버킷은 운영 웹 주소만 넣는다.

   ```json
   [{"AllowedOrigins": ["http://localhost:3000"], "AllowedMethods": ["PUT"], "AllowedHeaders": ["content-type"], "MaxAgeSeconds": 3000}]
   ```

5. 수명 주기 규칙(버킷 → 관리) 두 개: 붙이지 않은 파일은 접두어 `tmp/`의 현재 버전 객체를 만든 지 1일 뒤 만료, 올리다 만 멀티파트 업로드는 버킷 전체에서 1일 뒤 삭제.
6. IAM 사용자(IAM → 사용자 만들기, 콘솔 접근 없음, 예: `dearby-uploads-dev`)에 아래 인라인 정책을 붙이고, 보안 자격 증명에서 액세스 키를 만든다(사용 사례: AWS 밖에서 실행되는 애플리케이션). 키는 `.env.local`(운영은 배포 폴더의 `.env.production`)에만 넣고 문서·채팅·커밋에 적지 않는다.

   ```json
   {"Version": "2012-10-17", "Statement": [
     {"Sid": "Temporary", "Effect": "Allow", "Action": ["s3:PutObject", "s3:GetObject", "s3:DeleteObject"], "Resource": "arn:aws:s3:::<버킷>/tmp/*"},
     {"Sid": "Publish", "Effect": "Allow", "Action": ["s3:PutObject", "s3:DeleteObject"], "Resource": "arn:aws:s3:::<버킷>/public/*"},
     {"Sid": "MissingIs404", "Effect": "Allow", "Action": "s3:ListBucket", "Resource": "arn:aws:s3:::<버킷>"}
   ]}
   ```

   서버는 `tmp/`에 올릴 주소를 서명하고(PutObject), 붙일 때 `tmp/`를 읽어 `public/`으로 복사한 뒤 지운다. ListBucket이 없으면 없는 파일을 물을 때 S3가 404 대신 403을 줘 "올린 파일 없음(400)"이 502가 된다. `public/*`의 DeleteObject는 바꾸거나 뗀 사진·로고·아이콘과 탈퇴한 계정의 파일을 지우는 데 쓴다(#167). 이 권한이 없으면 지우기가 403으로 실패해 파일이 남고, 서버는 로그만 남긴 채 지울 키를 대기열에 두었다가 하루 한 번 다시 지운다([docs/api/uploads.md](docs/api/uploads.md) "공개 파일 지우기").
7. `.env.local`에 넣는다: `STORAGE_REGION`(`ap-northeast-2`), `STORAGE_BUCKET`, `STORAGE_ACCESS_KEY`, `STORAGE_SECRET_KEY`, `STORAGE_PUBLIC_BASE_URL`(`https://<버킷>.s3.ap-northeast-2.amazonaws.com`). `STORAGE_ENDPOINT`·`STORAGE_PATH_STYLE`은 두지 않는다(S3 호환 저장소를 쓸 때만 넣는다).

나중에 CloudFront를 붙이면 버킷을 다시 비공개로 닫고(배포 원본 접근 제어) `STORAGE_PUBLIC_BASE_URL`만 CloudFront 주소로 바꾼다. 업로드 코드는 그대로다. 프로필 사진은 공개 키(`AttachedFile.key`)만 저장하고 응답에서 주소를 조합해 이 전환을 따라간다. 프로그램 커버·로고, 조직 로고, 관련 앱 아이콘은 이미 바깥 주소를 담던 칸에 공개 주소 전체를 저장하므로(#130, 까닭은 [docs/api/uploads.md](docs/api/uploads.md) "키와 주소 가운데 무엇을 저장하나") 전환할 때 그 칸의 앞부분을 한 번 바꾼다. `STORAGE_PUBLIC_BASE_URL`은 https 주소여야 한다(프로그램·조직의 주소 규칙).

예상 비용(서울, 2026-11-09 AWS 가격표): 저장 GB당 월 $0.025, PUT·COPY·LIST 1,000건당 $0.0045, GET 1,000건당 $0.00035, 인터넷으로 나가는 전송은 AWS 무료 한도를 넘으면 GB당 $0.126이다. 개발 버킷은 1GB를 두고 한 달에 1만 번 올리고 10만 번 읽어도 $0.1 안팎이다.

### 이메일 · 휴대폰 인증(Firebase)

이메일 인증([docs/api/email-verification.md](docs/api/email-verification.md))과 휴대폰 인증([docs/api/phone-verification.md](docs/api/phone-verification.md))은 Firebase 이메일 링크 로그인·전화 인증의 ID 토큰을 확인한다(2026-11-11 사용자 결정). 서버 설정은 `FIREBASE_PROJECT_ID` 하나이고 비밀이 아니다. 메일 서버 설정은 없다. 비면 두 인증만 503 `EMAIL_VERIFICATION_DISABLED`·`PHONE_VERIFICATION_DISABLED`이고 서버는 뜬다. Firebase 콘솔에서 할 일은 이슈 #164 댓글과 이메일 인증 문서 "설정"에 있다.

## 조직 가져오기

학교 · 회사 · 정부기관 · 연합동아리 조직을 공개 데이터로 채우는 작업이다(#176). 규칙은 [docs/api/organization.md](docs/api/organization.md) "가져오기"에 있다. 서버를 띄우지 않고 출처 하나를 가져온 뒤 끝난다(종료 코드 0, 실패하면 1). 같은 파일로 다시 돌려도 결과는 같다.

```sh
TEST_DB_PORT=… ./gradlew bootJar
SPRING_PROFILES_ACTIVE=local java -jar build/libs/app.jar --server.port=0 --dearby.import.source=<출처> [인자…]
```

`--server.port=0`은 웹 서버를 임의 포트로 띄운다. 웹 없이(`web-application-type=none`) 띄우면 보안 설정이 뜨지 않는다. 출처는 아래 순서로 돌린다. 대기업집단은 회사를 먼저 가져와야 상장사가 DART의 이름 · 주소를 지킨다.

| 출처 | 인자 | 키 |
| --- | --- | --- |
| `universities` | `--dearby.import.file=<교육부 대학교 주소기반 좌표정보 XLSX>`, 선택 `--dearby.import.departments-file=<대학알리미 표준분류체계별 학과정보 XLSX>`(의학 계열 계산) | 없음 |
| `departments-api` | `--dearby.import.file=<대교협 대학별 학과정보 응답 XML>`(받기 도우미가 합친 `kcue/departments-merged.xml`, 쉼표로 여러 파일), `--dearby.import.universities-file=<universities와 같은 대학 XLSX>`. `universities` 다음에 돌린다(학교가 없으면 학과를 만들지 않고 `parentsMissing`으로 센다) | 없음(응답은 공공데이터포털 키로 따로 받아 저장한다) |
| `seed` | 없음(jar 안의 `organization-import/seed.json`). `--dearby.import.file`로 다른 파일을 줄 수 있다 | 없음 |
| `schools` | `--dearby.import.file=<NEIS schoolInfo 응답 JSON>`(없으면 API), 선택 `--dearby.import.locations-file=<전국초중등학교위치표준데이터 CSV>` | 파일이 없을 때 `NEIS_API_KEY` |
| `companies` | `--dearby.import.file=<corpCode.xml 응답 ZIP 또는 XML>`(없으면 API), `--dearby.import.companies-dir=<기업개황 JSON 폴더>`, 선택 `--dearby.import.year=` | 받을 것이 있으면 `OPENDART_API_KEY` |
| `business-groups` | `--dearby.import.file=<appnGroupSttusList 응답 XML · JSON>`, `--dearby.import.affiliates-file=<appnGroupAffiList 응답 XML · JSON>`(쪽마다 저장했으면 쉼표로 여러 파일), 선택 `--dearby.import.year=` | 없음(응답은 공공데이터포털 키로 따로 받아 저장한다) |
| `agencies` | `--dearby.import.file=<행정표준코드 기관코드 StanOrgCd2 응답 JSON · XML>`(쪽마다 쉼표로 여러 파일), 선택 `--dearby.import.max-depth=`(기본 2). 학교와 겹치는 기관을 DB의 학교와 견줘 거르므로 `universities` · `schools` · `seed` 뒤에 돌린다 | 없음(위와 같다) |
| `legacy` | `--dearby.import.file=<legacy.json>`, 선택 `--dearby.import.decisions-file=` · `--dearby.import.report-file=` · `--dearby.import.apply=true`. 옛 Dearby 운영 DB의 조직 · 프로그램 · 활동(#238). 다른 출처와 달리 기본이 미리 보기다. [docs/import-legacy.md](docs/import-legacy.md) | 없음(적용에는 파일 저장소 설정) |

- 키는 환경 변수(`.env.local`이나 셸)로만 준다. 문서 · 채팅 · 커밋에 적지 않는다. OpenDART 인증키는 약관상 제3자에게 쓰게 하지 않는다.
- `companies-dir`에는 받은 기업개황을 `corp_code.json`으로 저장하고, 다음 실행은 받은 지 30일이 안 된 것을 먼저 읽는다(시장 이동 · 주소 · 홈페이지가 바뀌므로 그보다 오래된 것은 다시 받는다). 요청 제한을 넘기면(status 020, 개발 가이드는 "일반적으로 20,000건 이상"이라고 적었다) 받은 데까지만 가져오고 같은 명령으로 이어 간다. 키 · IP 문제 같은 다른 오류 코드는 바로 멈춘다. NEIS도 RESULT 코드가 정상 · 자료 없음이 아니면 멈춘다.
- API 키는 요청 주소에 들어가므로 호출 실패는 서비스 이름과 HTTP 상태만 로그에 남긴다.
- 형식은 확장자로 고른다: `.xlsx`(첫 시트, 첫 줄이 열 이름), `.json` · `.xml`(API 응답을 그대로 저장한 것. 안에서 가장 많이 되풀이되는 행 요소를 읽는다), 그 밖은 CSV(UTF-8이나 CP949). 공정위 · 행정표준코드 API는 이 저장소가 부르지 않는다: 요청 주소의 작업 경로가 명세 페이지에 없어 실제로 확인하기 전에 코드를 두지 않았다. 행정표준코드 전체자료 파일(15092039)은 모든 코드를 묶은 TXT라 쓰지 않는다. 열 이름은 `adaptor/importing/ImportColumns.kt`의 표 한곳에서 본다. "확인 필요"가 붙은 이름은 실제 파일을 보기 전에 짐작한 것이다.
- 운영 DB에 넣는 일은 로컬 결과를 사용자에게 보이고 따로 승인받은 뒤 한다(#176). 그때는 배포된 것과 같은 이미지로 `docker compose -f compose.prod.yaml --env-file .env.production run --rm -v <파일 폴더>:/import:ro app --server.port=0 --dearby.import.source=…`처럼 돌린다. 파일 경로는 `/import/…`이고 `companies-dir`는 쓰기가 되는 폴더여야 한다.

### 정부기관 정리

가져오기는 아무것도 지우지 않는다. 거르기 규칙이 바뀌어 이제 넣지 않는 정부기관(직위 · 끝난 기구 · 학교와 겹치는 기관, docs/api/organization.md "정부기관에서 빼는 행", #216)이 이미 들어가 있으면 정리 모드로 지운다. 분류 칸과 원본의 하위 행은 DB에 없으므로 가져올 때 쓴 것과 같은 원본 파일을 준다.

```sh
# 1. 미리 보기: 지울 목록(would delete, 직위는 옮길 하위 수) · 건너뛸 목록(skipped)과 개수만 로그에 남기고 아무것도 바꾸지 않는다
java -jar build/libs/app.jar --server.port=0 --dearby.import.source=agencies --dearby.import.file=<StanOrgCd2 파일들> --dearby.import.prune=true
# 2. 지우기: 목록을 확인한 뒤 같은 명령에 prune-apply를 더한다
java -jar build/libs/app.jar --server.port=0 --dearby.import.source=agencies --dearby.import.file=<StanOrgCd2 파일들> --dearby.import.prune=true --dearby.import.prune-apply=true
# 3. 다시 가져오기: 직위 아래에서 올려 잇는 단위가 새로 생긴다
java -jar build/libs/app.jar --server.port=0 --dearby.import.source=agencies --dearby.import.file=<StanOrgCd2 파일들>
```

- 순서: 이 규칙이 든 서버를 배포한 뒤 미리 보기 → 지우기 → 다시 가져오기 → 미리 보기를 한 번 더 돌려 지울 것이 0이고 건너뛴 것만 남는지 본다. missing은 원본에서 빠지지만 DB에 없는 행이다(직위 아래 직위처럼 원래 넣지 않던 행, 지우기 뒤에는 이미 지운 행도 센다). 로그 첫 줄의 원본 행 수와 견준 학교 수(0이면 학교를 먼저 가져오지 않은 것)가 미리 보기와 지우기에서 같은지 본다. 원본 파일과 `max-depth`는 가져올 때와 같게 준다(다르면 고르는 행이 달라진다). 다시 가져와도 지운 행은 생기지 않는다.
- 가져오기가 만든 정부기관(`AGENCY_CODE`로 찾고 kind가 GOVERNMENT이며 import_snapshot이 있음)만 지운다. 직위는 가져오기가 그 아래에 둔 정부기관을 직위의 상위로 먼저 옮기고 지운다(옮긴 뒤 지우기가 막히면 옮김도 되돌아간다). 사람이 둔 하위 · 프로그램 · 현직업 · 역할 · 역할 부여가 있으면 지우지 않고 그 수를 로그에 남긴다. 사람이 이름 · 상위 조직을 고쳤거나 로고를 올린 조직도 건너뛴다(edited). 역할 · 역할 부여는 조직을 지우면 409 없이 함께 지워지므로 미리 센다. 건너뛴 조직은 참조를 옮긴 뒤 다시 돌린다(확인된 조직끼리 합치기는 400이다).
- 하위부터 지우고 행마다 트랜잭션이다. 지울 때는 계층 잠금과 조직 행 잠금을 잡은 뒤 세므로 그사이 하위 · 프로그램 · 역할이 새로 붙지 못한다. 이미 있는 조직별 직업에 현직업이 붙으면 지우기가 409로 막히고 건너뜀으로 센다. 미리 보기와 지우기 사이에 데이터가 바뀌면 결과가 다를 수 있으니 지우기 로그(deleted)를 기록으로 둔다.
- 운영에서는 위 "운영 DB에 넣는 일"과 같은 이미지로 돌린다. 파일 경로는 `/import/…`이다.

### 미리 보기 스크립트

`scripts/import-preview.sh`는 위 순서를 한 번에 돌려 결과를 보인다. 운영 DB는 건드리지 않는다. 사용자가 이 Mac에서 직접 돌린다.

```sh
scripts/import-preview.sh [파일 폴더(기본 ~/dearby-import)] [--reset] [--no-download]
```

- 키 `OPENDART_API_KEY` · `NEIS_API_KEY` · `DATA_GO_KR_SERVICE_KEY`가 있는지 먼저 본다(환경 변수, 없으면 `~/.dearby-server-deploy/.env.production`). 값은 출력하지 않고 하나라도 없으면 이름을 알리고 멈춘다.
- 키로 받는 것(`scripts/import_preview_fetch.py`): OpenDART 상장사 기업개황(요청 사이 간격 · 일 한도 18,000건, 받은 것은 건너뛰고 끊겨도 다시 돌리면 이어 받음), NEIS 학교기본정보, 공정위 기업집단 · 소속회사(올해 5월 기준), 행정표준코드 기관코드(`type=json`), 대교협 대학별 학과정보(아래). 쪽마다 파일로 저장하고 로그에서 키를 가린다. 공공데이터포털 게이트웨이 오류(키 · 한도 · 없는 서비스, `returnReasonCode`)는 멈춘다.
- 대교협 대학별 학과정보(`kcue`, `universities.xlsx`가 있을 때): 대학 파일의 폐교 아닌 행 학교명에서 첫 "(" · 공백 앞을 모은 이름 411개(2026-11-12 파일)로 부른다. 이 API는 학교명 앞부분으로 찾아 "연세대학교" 하나로 분교 · 대학원까지 온다. 999행씩 요청하고(연세대학교는 대학원까지 676행이 한 쪽에 왔다) 받은 행이 총건수에 닿을 때까지 쪽을 넘기므로 대개 학교마다 1쪽, 모두 약 411~450건이다(서버가 쪽 크기를 줄여 주면 그만큼 는다). 공공데이터포털 개발 계정 일 트래픽(활용신청 상세에서 확인, 흔히 1,000건) 안에 든다. 한도에 닿으면(사유 코드 22) 받은 데까지 합치고 끝나며 다음 날 같은 명령으로 이어 받는다. 조사년도는 `KCUE_SURVEY_YEAR`(기본 2025). 받은 쪽은 `kcue/<연도>/major-<이름>-<쪽>.xml`, 0건 학교는 `kcue/<연도>/no-data.txt`에 남아 다시 묻지 않는다(연도를 바꾸면 새로 받는다). 가져오기는 교육과정 · 진로 글을 빼고 합친 `kcue/departments-merged.xml`을 읽는다. 처음 다 받은 뒤 `no-data.txt`에 대학 이름이 있으면 대학 파일과 응답의 학교명이 다른 것이니 확인한다.
- 공정위 두 API의 작업 경로와 소속회사 API의 호출 방식(집단마다 부름)은 명세 페이지에 없어 짐작했다("확인 필요", 스크립트 머리에 변수). 안 맞으면 `FTC_GROUPS_URL` · `FTC_AFFILIATES_URL` · `STANORG_URL` 환경 변수로 바꿔 돌린다.
- 로그인해야 받는 파일 셋은 사용자가 손으로 받아 폴더에 넣는다. 없으면 그 출처만 건너뛴다: `universities.xlsx`([교육부 대학교 주소기반 좌표정보](https://www.data.go.kr/data/15138981/fileData.do)), `departments.xlsx`([대학알리미 표준분류체계별 학과 정보](https://www.data.go.kr/data/15119005/fileData.do), `universities`의 의학 계열 계산에만 쓴다. 학과는 대교협 학과정보로 넣는다), `school-locations.csv`([전국초중등학교위치표준데이터](https://www.data.go.kr/data/15021148/standard.do)).
- 미리 보기 DB는 `docker compose -p dearby-import-preview`(127.0.0.1:5701, 빌드용 5702, 겹치면 `PREVIEW_DB_PORT` · `BUILD_DB_PORT`)로 띄우고, 이 저장소의 `origin/main`을 따로 풀어 빌드한 jar로 마이그레이션 후 가져온다. 작업 폴더는 건드리지 않는다.
- 끝에 출처별 건수, 종류별 조직 수, 예시, IntelliJ 연결 정보(DB `dearby_import_preview`, 사용자 · 비밀번호 같은 이름)와 운영에 넣는 명령(출력만 하고 실행하지 않는다)을 보인다. `--reset`은 미리 보기 DB를 비우고 처음부터 돌린다.

## 로고 자동 받기

홈페이지가 있는 조직(회사 · 학교 본체 · 정부기관 · 연합동아리)의 사이트에서 정사각 아이콘과 가로 로고를 받아 저장소(S3)에 올린다(#176). 규칙은 [docs/api/organization.md](docs/api/organization.md) "로고 자동 받기"에 있다. 가져오기처럼 한 번 돌고 끝난다.

```sh
SPRING_PROFILES_ACTIVE=local java -jar build/libs/app.jar --server.port=0 \
  --dearby.logo-fetch.run=true --dearby.logo-fetch.contact=<연락처 주소> [인자…]
```

| 인자 | 뜻 |
| --- | --- |
| `contact` | 필수. User-Agent `DearbyLogoBot/1.0 (+연락처)`에 넣는 주소(사이트 운영자가 문의할 곳). 사용자가 정한다 |
| `limit` | 한 번에 받을 조직 수(기본 100, id 순) |
| `kind` | `COMPANY` · `SCHOOL` · `GOVERNMENT` · `CLUB` 가운데 하나만 |
| `retry-after-days` | 실패(NONE · ROBOTS · MOVED · ERROR)한 조직을 이만큼 지난 뒤 다시 받는다. 없으면 다시 받지 않는다 |
| `skip-upload` | 올리지 않고 찾은 것과 해시만 기록한다(저장소 없이 확인할 때, NOT_UPLOADED). 나중에 이 인자 없이 돌리면 그 조직을 다시 받아 올린다 |
| `parallelism` | 함께 도는 조직 수(기본 8). 같은 호스트는 늘 차례로(앞 요청이 끝난 뒤) 1초 간격이다 |
| `origin-override` | 로컬 확인용(local 프로필에서만): 모든 요청을 이 주소의 `/{호스트}{경로}`로 보낸다. 이때는 사설 주소 막기가 꺼진다 |

- 저장소 설정(`STORAGE_*`)이 없으면 올리기가 실패해 그 조직은 ERROR로 남는다. 다시 받으려면 `retry-after-days`를 준다.
- 끝에 결과 수(FOUND · NONE · SHARED …)를 로그에 남긴다. 처음에는 `limit`을 작게 해 결과를 본 뒤 늘린다.

## 운영 배포

운영은 이 저장소의 별도 배포 폴더(이 Mac의 git worktree)에서 `compose.prod.yaml`로 돌린다. 앱은 `127.0.0.1:${APP_PORT}`(기본 58866)에서만 열리고 바깥은 nginx가 `api.dearby.wid.io.kr`을 넘긴다. DB와 키는 배포 폴더의 `data/prod-postgres`·`secrets/`에 남는다(Git 제외).

```sh
cp .env.production.example .env.production   # DB 비밀번호·제공자 값을 채운다
TEST_DB_PORT=… ./gradlew bootJar               # jOOQ 코드 생성 DB가 필요하다(빌드 절)
docker compose -f compose.prod.yaml --env-file .env.production up -d --build
```

새 버전은 main에 병합하면 나간다(#85): main의 ci가 통과하면 `deploy` 워크플로가 같은 Mac의 self-hosted 러너에서 `scripts/deploy-prod.sh <커밋>`을 돌린다. 스크립트는 운영 DB를 `~/.dearby-server-backups`에 백업하고(만든 지 30일 지난 백업은 이때 지운다. 방금 만든 백업은 늘 남는다, #167), 배포 폴더(`~/.dearby-server-deploy`)를 그 커밋으로 옮겨 `bootJar`와 위 `up -d --build`를 다시 한 뒤 바깥 주소로 확인한다(기대한 상태 코드가 아니면 실패). 병합이 곧 배포이므로 마이그레이션이 든 변경은 병합 전에 확인한다. 손으로 돌릴 때는 Actions의 Run workflow나 이 Mac에서 같은 스크립트를 부른다. 비밀 값은 GitHub에 두지 않고 배포 폴더의 `.env.production`에만 둔다. 마이그레이션은 앱이 뜰 때 Flyway가 한다. 내리기는 `docker compose -f compose.prod.yaml --env-file .env.production stop`(데이터는 남는다).

수집 배치(`batch/`, [docs/api/collection.md](docs/api/collection.md) "배치")는 같은 compose의 `collector`로 함께 뜬다. 설정은 배포 폴더의 `.env.collector`(`.env.collector.example`)에만 두고, 파일이 없거나 `COLLECTION_ENABLED`가 꺼져 있으면 아무것도 부르지 않고 기다린다.

운영 DB는 이 Mac 안에서만 `127.0.0.1:${DB_PUBLISH_PORT}`(기본 15432)로 열린다(#169). IntelliJ 같은 도구로 보고 고칠 때 쓴다(2026-11-11 사용자 결정으로 쓰기 가능). 고치기 전에는 트랜잭션을 수동으로 두고 확인한 뒤 커밋한다. 계정은 `.env.production`의 `DB_USERNAME` · `DB_PASSWORD`, DB 이름은 `DB_NAME`이다.

## 구조

`adaptor`(웹·DB·외부 제공자·보안) → `application`(서비스) → `domain`(도메인 타입·예외) 방향으로만 참조한다.

- `application/<도메인>`: 서비스와 데이터 타입. 컨트롤러는 서비스를 직접 부르고, auth는 user를 직접 부른다(한 방향). user는 auth를 참조하지 않는다. profile과 user는 서로 부르지 않는다(가입 시각은 프로필을 만든 시각이고, 지워진 계정은 프로필을 만들 때 사용자 FK 위반으로 안다. 디스코드 연락처의 사용자 이름은 프로필 저장소가 `user_identities`를 읽기만 해서 채운다, #49). project는 주인 사용자로 user만 참조할 수 있고(한 방향) profile과는 서로 참조하지 않는다. card(명함)는 profile(담을 항목 읽기, 쓰기 전의 프로필 행 잠금)과 project(내 프로젝트 id)를 한 방향으로 부르고 그 둘은 card를 모른다. 프로필을 고칠 때 없어진 항목을 가리키는 명함 항목을 지우는 일은 profile의 포트 `ProfileItemReferences`를 명함 저장소가 구현한다(organization의 `OrganizationJobTransfer`와 같은 방식). 명함 건네기(V52)에서 card는 participation(건넨 사람의 활동 기록, 받은 사람이 참가한 활동인지)과 activity(QR을 띄운 활동, 만난 활동의 요약)도 한 방향으로 부르고 그 둘은 card를 모른다. 교환이 이뤄지면 card가 알림 남기기(`NotificationService.notify`, `CARD_EXCHANGED`)를 교환 트랜잭션을 끝낸 뒤 부른다. 디스코드 연결을 끊을 때 명함의 디스코드 항목을 지우는 일은 user의 포트 `UnlinkedIdentityReferences`를 명함 저장소가 구현한다(user는 card · profile을 모른다). 받은 사람에게 보이는 프로필은 `ProfileController`가 card의 `CardGrantService`를 불러 고른다(profile 서비스는 card를 모른다). verification(불러온 항목의 확인 기록 #82, GitHub 기여 수 기록 #84)은 사용자 id만 참조하고 다른 도메인을 부르지 않는다. 목록을 돌려주는 project(Play Console·App Store Connect)와 profile(GitHub 저장소 목록, GitHub 기여 수)이 기록을 남기고 project가 저장할 때 찾아본다(한 방향). report는 신고 도메인마다 대상 찾기 구현을 두고 프로필 신고는 profile을, 팀 초대 신고는 team을 부른다(한 방향). user·profile은 report를 모른다. notification(알림)은 사용자 id만 참조하고 다른 도메인을 부르지 않는다(계정을 지우면 기기 토큰·알림 기록·설정은 FK로 함께 지워진다, #53). 알림을 보내는 도메인이 알림 남기기(`NotificationService.notify`, #110)를 한 방향으로 부르고 notification은 그들을 모른다. 알림 기록은 누르면 열 활동의 id와 보낸 때의 글을 들고 있을 뿐 활동 표·서비스를 읽지 않는다. 탈퇴 여부만 `users`를 읽기만 해서 안다. inquiry(지원팀 문의)도 사용자 id만 참조하고 다른 도메인을 부르지 않는다(#70). program(프로그램)은 organization(여는 조직의 요약)과 tag(태그 사전)를 한 방향으로 부르고 그 둘은 program을 모른다(#94). 사용자가 연 프로그램(#117)의 연 사람 요약(이름 · 핸들 · 사진)은 프로그램 저장소가 `profiles`를 읽기만 해서 얻는다(program은 profile을 모른다). profile은 직업(#139)으로 organization(현직업의 조직, 이름으로 더하는 미확인 조직)과 job(직무 분류), rank(현직업의 직급 분류, #227)를 한 방향으로 부르고 셋은 profile을 모른다. job과 rank(#225)는 다른 도메인을 참조하지 않는다(고른 사람이 있는 분류 지우기는 그 저장소가 현직업 · 희망 직무 외래 키 이름만 알아 409로 바꾼다). organizationrank(조직에서 쓸 직급, #231)는 organization · rank를 한 방향으로 부르고 둘은 organizationrank를 모른다(붙인 조직을 지우면 그 붙이기는 외래 키 cascade로 함께 지워지고, 붙었거나 종류 기본값인 직급 지우기는 rank 저장소가 그 외래 키 이름만 알아 409 `RANK_CATEGORY_ATTACHED`로 바꾼다). 미확인 조직 합치기에서 조직별 직업을 옮기는 일은 organization의 포트 `OrganizationJobTransfer`를 프로필 저장소가 구현한다(활동의 `RecordedOptions`와 같은 방식). tag는 다른 도메인을 참조하지 않는다. activity(활동과 일정)는 program을 한 방향으로 부르고 program은 activity를 모른다(#95). authority(권한 · 역할 · 역할 부여, #136)는 다른 서비스를 부르지 않고, organization · program · activity가 쓰기의 판정과 개설자 부여로 authority를 한 방향으로 부른다(범위 사슬은 authority의 저장소가 조직 · 프로그램 · 활동 표를 읽기만 해서 만든다). 프로그램 응답의 활동 개수·최근 활동 날짜와 조직별 프로그램의 최근 활동 순은 프로그램 저장소가 `activities` 표를 읽기만 해서 정한다(#97, 모집 상태의 SQL은 `adaptor/persistence/RecruitmentConditions.kt` 한 벌을 활동 저장소와 함께 쓴다). 지역 · 분야별 프로그램(#106)도 program이 센다: 지역은 프로그램 저장소가 활동의 위치(뷰 `activity_locations`, 지역 색인 V88)의 시 · 도 코드를 읽기만 해서, 분야는 태그로 모은다. 조직 주변 활동(`nearOrganizationId`)의 조직 좌표는 웹 어댑터(`ActivityLocationParams`)가 organization에서 받아 activity에 기준점으로 넘긴다(activity는 organization을 모른다). 시 · 도 표(`domain/region/Regions`)는 조직 주소의 지역과 활동 장소의 시 · 도 코드가 함께 쓰는 값이라 어느 도메인에도 두지 않는다(activity는 organization을 모른다). 장소 지오코딩은 activity의 포트 `PlaceGeocoder`를 adaptor가 구현한다(서비스 · 키가 정해지기 전이라 늘 못 찾는 `NoPlaceGeocoder`, 막힘 #235). participation(참가 기록: 사용자와 활동의 관계 하나와 단계 기록, #104)은 activity를 한 방향으로 부르고(담은 활동 읽기, 쓰기 전의 활동 행 잠금, 구분 해석 `Activity.resolve`) 사용자는 id로만 참조한다. activity는 participation을 모른다(활동 고치기가 고른 사람이 있는 일정·선택지를 지키려고 읽는 것은 activity의 포트 `RecordedOptions`를 참가 기록 저장소가 구현한다). 프로필의 활동 섹션(`GET /v1/profiles/me/activities`)도 participation이 주고 profile과는 서로 참조하지 않는다. 활동 상세의 선발 과정 · 일정 카드가 쓰는 타임라인(`GET /v1/activities/{id}/timeline`, 선발 일정을 단계로 묶기 `SelectionStage`, 내 자리 `SelectionProgress`)도 내 참가 기록을 읽으므로 participation이 준다. calendar(캘린더 내보내기의 구독 주소, #105)는 participation을 한 방향으로 부르고(내 참가 기록 전부와 계산한 상태 `ParticipationService.all`) participation · activity는 calendar를 모른다. recruitmentalert(발견의 "열리면 알림")는 activity(활동 읽기) · notification(알림 남기기, `RECRUITMENT_OPENED`) · authority를 한 방향으로 부르고 그쪽은 recruitmentalert를 모른다. 발견 목록은 activity가, 발견의 분야 · 조직은 program이 주고(프로그램 저장소가 `activities`를 읽기만 해서 센다) 컨트롤러가 줄마다 건 알림을 붙인다. 모집이 시작된 활동을 찾는 일은 `adaptor/scheduling`의 `RecruitmentAlertScheduler`가 1분마다 부른다(`RetentionScheduler`와 같은 advisory lock 방식). 넣을 항목을 고르는 규칙과 ics 글은 `domain/calendar`에 있고, 주소의 토큰 만들기(`CalendarFeedTokens`)와 바깥 주소(`CalendarLinks`)는 adaptor가 구현하는 포트다. 프로그램이 있는 조직, 활동이 있는 프로그램, 참가 기록이 있는 활동, 사용자가 고른 일정·선택지, 붙인 곳이 있는 태그의 삭제는 DB 외래 키가 막는다(조직·프로그램·활동 저장소는 그 외래 키의 이름만 알아 409 `HAS_PROGRAMS`·`HAS_ACTIVITIES`·`HAS_PARTICIPATIONS`·`SCHEDULE_IN_USE`·`STATUS_OPTION_IN_USE`로 바꾼다). 탈퇴는 `users.deleted_at`에만 찍히고(#22) profile·project·notification의 저장소가 그 칸을 읽기만 해서 탈퇴한 주인의 것을 뺀다(participation은 주인만 보는 기록이라 조회에서 거르지 않고 파기할 때만 읽는다).
- block(회원 차단, V72)은 profile(핸들로 찾기)을 한 방향으로 부르고, 차단의 효과를 거는 card(QR 찍기 · 나도 명함 주기 · 받은 명함의 모습)와 contactshare(참가자 목록)가 block을 한 방향으로 부른다. 참가자 목록의 "나를 신고한 사람 숨기기"는 차단 저장소가 `reports`를 읽기만 해서 안다(report는 block을 모른다).
- team(팀, V73)은 activity · participation · profile · card(서로 건넨 명함) · contactshare(같은 활동의 참가자 목록) · block · authority · notification을 한 방향으로 부르고 그쪽은 team을 모른다([docs/api/team.md](docs/api/team.md)).
- follow(조직 · 시리즈 팔로우, V78)는 organization · program · activity · notification(`NEW_RECRUITMENT`)을 한 방향으로 부르고 그쪽은 follow를 모른다. 조직 · 프로그램 한 건 응답의 `followerCount` · `following`은 `OrganizationController` · `ProgramController`가 붙인다. 새 모집 알림은 `RecruitmentAlertScheduler`가 "열리면 알림"보다 먼저 부른다. retention이 탈퇴한 계정의 팔로우를 지우려고 부른다.
- recommendation(맞춤 대기열과 반응 신호)은 activity · participation · profile · job · affiliation · follow를 한 방향으로 부르고 그쪽은 recommendation을 모른다. 후보와 기록의 사실(프로그램의 종류 · 태그 · 조직 사슬)은 그 저장소가 표를 읽기만 해서 얻는다. 내 활동에서 지우거나 다시 담을 때의 신호는 `MyActivityController`가 참가 기록을 바꾼 뒤 부른다. retention이 탈퇴한 계정의 신호 · 대기열을 지우려고 부른다(한 방향).
- applicationform(지원서 질문)은 activity(활동 읽기 · 잠금)와 authority(호스트 판정)를 한 방향으로 부르고, participation이 신청할 때 applicationform을 불러 답을 검사하고 저장한다(한 방향). 신청이 있는지는 질문 저장소가 `activity_participations`를 읽기만 해서 안다.
- assignment(챕터와 과제)는 activity · participation(확정된 참가자와 트랙) · authority · notification을 한 방향으로 부르고 그쪽은 assignment를 모른다. calendar가 과제 마감을 내려고 assignment를 부른다(한 방향). 마감 24시간 전 알림은 `adaptor/scheduling`의 `AssignmentReminderScheduler`가 1분마다 부른다(advisory lock 220_003).
- affiliation(소속 인증 · 활동 등록 · 동아리 요청, V67)은 contactverification(`withVerifiedEmail`, 이메일 링크 토큰) · organization · program · participation · authority를 한 방향으로 부르고 그쪽은 affiliation을 모른다.
- schedulechange(쉬는 날 · 반복 회차 예외 · 보강, V66)는 activity(활동 읽기 · 잠금 · `ActivityService.splitSchedule`) · participation · notification · authority를 한 방향으로 부른다. 활동을 읽을 때 일정마다 예외를 붙이는 일은 활동 저장소가 같은 표를 읽어서 한다(`Activity.withExceptions`).
- contactshare(참가자 목록에서 공유, V65)는 activity · participation · card · profile · authority를 한 방향으로 부르고 그쪽은 contactshare를 모른다. 목록에서 건네기는 card의 `CardExchangeService.giveInActivity`가 같은 건넨 기록(`PARTICIPANT_LIST`)으로 한다.
- relatedactivity(관련 활동, V64)는 activity · program · authority를 한 방향으로 부르고 그쪽은 relatedactivity를 모른다. 활동 한 건 응답의 `related`는 `ActivityController`가 붙인다.
- reminder(모집 마감 임박 · 시작 하루 전 알림)는 activity · participation · notification을 한 방향으로 부르고, 활동 · 참가 기록은 그 저장소가 읽기만 한다. `ReminderScheduler`가 1분마다 부른다(advisory lock 220_004).
- timetable(시간표, #109)은 activity(활동 · 일정 · 구분 읽기, 활동 행 잠금), participation(내 구분과 확정된 참가자인지), authority(호스트인지)를 한 방향으로 부르고 그쪽은 timetable을 모른다. 항목의 대상은 일정그룹과 같은 `TrackTarget`으로 읽는다. 일정 · 구분 항목을 지우면 시간표 항목 · 대상은 FK로 함께 지워진다.
- `application/retention`: 지운 것 파기(#22, [docs/api/auth.md](docs/api/auth.md) "보관과 파기")의 순서만 잡는다. auth·user·profile·card(명함, 건넨 기록, 지난 교환 코드)·organization(만든 사람 비우기, #139)·project·participation·recruitmentalert·verification·notification(기기 토큰·알림 기록·설정, #110)·report·inquiry·contactverification을 한 방향으로 부르고 그쪽은 retention을 모른다. 기간은 `domain/Retention`, 대상은 도메인마다의 서비스가 정한다. 하루 한 번 `adaptor/scheduling`의 `RetentionScheduler`가 PostgreSQL advisory lock을 잡고 부른다.
- contactverification(연락처 인증: 이메일 #163, 전화 #164)은 profile을 한 방향으로 부른다(지금 연락처 읽기, 인증한 값 반영 `ProfileService.verifyContact`). profile은 contactverification을 모른다. Firebase ID 토큰 확인은 포트 `ContactTokenVerifier`를 `adaptor/identity/firebase`가 구현한다.
- upload는 다른 도메인과 따로 둔다. 파일을 받는 도메인(profile·program·organization·project, #130)이 `UploadService.attachAndSave`를 한 방향으로 부르고 upload는 그 도메인들을 모른다. 올린 파일의 기록은 DB에 두지 않고 저장소의 키(`tmp/{용도}/{사용자}/{업로드 id}`)로 주인과 용도를 가린다. 붙인 업로드 id만 `attached_uploads`에 남겨 한 번만 붙게 한다. `attachAndSave`는 받는 쪽의 저장을 트랜잭션으로 감싸므로(미리 한 번 해 보고 되돌린 뒤, 트랜잭션 밖에서 붙이고, 다시 저장) 받는 쪽의 만들기·고치기 메서드에는 `@Transactional`을 붙이지 않는다.
- `application/<도메인>/required`: 거꾸로 참조해야 하는 곳의 인터페이스(adaptor가 구현하는 포트, 다른 도메인이 구현하는 것). 한 방향으로 참조하는 곳에는 인터페이스를 두지 않고 구체 클래스를 쓴다. 저장소·관련 앱 링크 처리(App Store 공개 조회)·Play Console 앱 목록(`GooglePlayAppLister`)·App Store Connect 앱 목록(`AppStoreConnectAppLister`)·토큰 서명·GitHub 계정 확인·저장소 목록·가져오기·기여 수 세기(소셜 링크 GitHub 연결의 `GitHubAccountVerifier`·`GitHubRepositoryLister`·`GitHubRepositoryImporter`·`GitHubContributionCounter`)·알림 보내기(`PushSender`)·확인 기록 항목 키 해시(`ItemKeyHasher`)·파일 저장소(`ObjectStorage`) 포트는 adaptor가, 로그인 제공자 포트 `LoginProvider`와 그 증표·외부 계정·제공자 토큰(`ProviderCredential`·`ExternalIdentity`·`ProviderToken`)은 `adaptor/identity`가, user의 `IdentityProfile`은 auth의 `ExternalIdentity`가 구현한다.
- application에는 로그인 제공자 이름(애플·구글·디스코드)을 쓰지 않는다. 제공자마다 다른 일(nonce, 로그인 뒤 후처리, 보관한 토큰과 그 폐기)은 `LoginProvider`의 기본 구현을 그 제공자가 바꿔서 하고, `LoginProviders`가 제공자 구현 목록을 `IdentityProvider` 키로 묶어 고른다(겹치거나 빠진 제공자가 있으면 기동하지 않는다). 관련 앱 링크 종류도 같은 방식으로 `AppLinkResolvers`가, 신고 도메인의 대상 찾기는 `ReportTargetResolvers`가 고른다.
- `adaptor/identity/<제공자>`: 그 제공자의 구현을 모은다. 증표 확인·nonce, 증표(로그인·연결 요청 본문)와 계정 타입, 애플은 애플 토큰 보관·폐기와 웹 방식(Android) 흐름·컨트롤러까지. 여러 제공자가 함께 쓰는 것(ID 토큰 확인, 로그인 중간 상태 `sign_in_states`)은 `adaptor/identity`에 둔다.
- 언어마다의 글(운영자가 넣는 이름, 지금은 직무 · 직급 분류 이름)은 `domain/LocalizedText.kt`의 `LocalizedText`(한국어 필수, 영어 선택)로 두고, 응답의 글 하나는 `adaptor/web/AcceptLanguage.kt`의 `preferredLanguage`(요청의 `Accept-Language`)와 `LocalizedText.pick`(고른 언어, 없으면 영어, 그다음 한국어)으로 고른다. 서버의 기본 로캘은 쓰지 않는다. 자격 키처럼 새로 언어를 나누는 글도 이 둘을 쓴다.
- `adaptor/sociallink/<서비스>`: 연결해서 넣는 소셜 링크의 그 서비스 호출(GitHub 토큰 교환·사용자 조회). 로그인 제공자가 아니라서 `adaptor/identity`와 나눈다.
- `adaptor/push/fcm`: 알림 보내기(`PushSender`)의 Firebase Cloud Messaging HTTP v1 구현. 서비스 계정 키로 OAuth access token을 받는다.
- `adaptor/storage`: 파일 저장소 포트의 S3 구현(AWS SDK for Java v2). S3 호환 저장소는 `dearby.storage`의 주소·지역·키·path-style만 바꿔 쓴다.
- `adaptor/persistence`: application 저장소 포트의 jOOQ 구현. 외부 로그인에만 쓰는 저장(`sign_in_states`·`apple_tokens`)은 그것을 쓰는 `adaptor/identity`에 둔다.
- `adaptor/web`: 컨트롤러는 로그인한 사용자를 `User` 파라미터로 받는다(2026-11-09 사용자 요청, #23). `UserArgumentResolver`가 access token만으로 `User(id, roles)`를 만들고 DB는 보지 않는다. 비로그인으로도 부르는 `@PermitAll` 핸들러는 `User?`로 받는다. `User`는 다른 인자 뒤에 둔다: 인자는 순서대로 읽으므로 형식이 틀린 요청은 토큰이 없어도 400이 먼저 나온다(지금까지의 동작).

## 규칙

2026-11-09 사용자 결정(#35): 도메인을 바꾸는 일은 application이 도메인 객체의 메서드를 불러서 한다. 새로 쓰거나 고치는 코드부터 적용하고, 나머지는 soft delete(#22) 전에 도메인별로 옮긴다.

- 상태를 바꾸는 일과 그 규칙은 도메인 객체의 메서드에 둔다. 도메인 객체는 불변이고 메서드는 새 객체를 돌려준다. 생성 규칙은 생성자(init)에서 검사해 copy로도 우회되지 않게 한다.
- application은 순서만 잡는다: 불러오기 → 도메인 메서드 → 저장, 트랜잭션. 여러 객체·DB·외부가 필요한 확인(유일성, 위쪽 경로 모으기, App Store 조회 등)은 application이 모아 메서드에 넘긴다.
- 시각과 id는 application이 만들어 넘긴다. 도메인은 저장소·시계·네트워크를 모른다.
- 동시 수정은 같은 트랜잭션에서 행을 잠그고(select for update) 불러와 막는다. version 칸은 클라이언트가 옛 데이터로 덮는 것을 막아야 할 때만 둔다(지금은 없다).
- user·연결된 외부 계정(identity)은 로그인·회원가입·연결(link·unlink)·탈퇴 흐름에서만 바꾼다. 다른 흐름(프로필 등)에서는 읽기만 한다(2026-11-09 사용자 결정). 보관 기간이 지난 것의 파기도 탈퇴 흐름이다(#22).
- 사용자 리소스는 바로 지우지 않는다(soft delete, #22): 계정·연결·프로젝트는 `deleted_at`을 찍고 조회에서 빼며, 보관 기간이 지나면 하루 한 번 작업이 파기한다. 로그인 토큰(refresh·애플 토큰)은 바로 지운다. 예외: 사용자가 연 프로그램 · 활동(#117)은 조직 프로그램처럼 바로 지운다(2026-11-11 결정, 활동 · 참가 기록이 있으면 409라 참여 이력은 남는다, [docs/api/program.md](docs/api/program.md) "사용자가 여는 프로그램"). 명함도 바로 지운다(2026-11-16): 값이 아니라 프로필 항목을 가리키는 표시라 되살릴 내용이 없다([docs/api/card.md](docs/api/card.md) "저장").

## 이름

주입받는 필드와 인자(생성자, `@Bean` 메서드)는 타입 이름을 소문자로 시작해 그대로 쓴다: `userService`·`tokenService`·`userRepository`·`userIdentityRepository`·`refreshTokenRepository`·`dslContext`. 서비스와 저장소가 같은 복수형(`users`·`identities`)으로 불려 헷갈리지 않게 하려는 것이다(2026-11-09 결정). 복수형은 `Map`·`List`처럼 여러 개를 담은 것에만 쓴다(`loginProviders`).

## 주소

2026-11-09 사용자 결정: API 주소는 RESTful하게 쓰고 깊이 4 이상은 피한다. 깊이는 버전 접두어 `/v1`을 빼고 센다(`/v1/profiles/handle/{handle}`은 3).

- 자기 자신의 자원은 `/{리소스}/me`로 가리키고 토큰의 사용자(sub)로 찾는다: `/v1/users/me`, `/v1/profiles/me`, `/v1/projects/me`, `/v1/cards/me`, `/v1/identities/me`.
- 특정 자원은 `/{리소스}/{id}`(핸들로 가리키는 자원은 그 키)로 가리키고 토큰을 해석해 인가를 판단한다: `/v1/projects/{projectId}`·`/v1/cards/{cardId}`(주인이 아니면 403), `/v1/received-cards/{id}`·`/v1/given-cards/{id}`(건넨 기록의 id, 내 것이 아니면 404), `/v1/profiles/{handle}`, `/v1/organizations/{id}`.
- 한 자원에 딸린 목록은 그 자원 주소 아래에 둔다(깊이 3): 하위 조직 `GET /v1/organizations/{id}/children`(2026-11-09 사용자 결정, #29), 조직의 프로그램 `GET /v1/organizations/{id}/programs`(#94, 컨트롤러는 program 쪽에 둔다), 프로그램의 활동 `GET /v1/programs/{id}/activities`(#95, 컨트롤러는 activity 쪽에 둔다).
- 종류 이름으로 가리키는 자기 자원은 `/{리소스}/{종류}`로 쓰고 토큰의 사용자로 찾는다: `DELETE /v1/identities/{provider}`, `POST·PATCH·DELETE /v1/social-links/github`, `GET·POST /v1/social-links/github/repositories`, `POST /v1/social-links/github/contributions`, 시험 알림 `POST /v1/notifications/test`. 사용자마다 하나인 설정도 `/me`로 가리킨다: 알림 설정 `GET·PATCH /v1/notification-settings/me`(#110), 캘린더 구독 주소 `GET·POST /v1/calendar-feeds/me`(#105, POST는 새로 만들기). 활동 id로 가리키는 내 "열리면 알림"은 `GET·PUT·DELETE /v1/recruitment-alerts/{activityId}`다. 조직 · 프로그램 id로 가리키는 내 팔로우도 같다: `PUT·DELETE /v1/organization-follows/{organizationId}` · `/v1/program-follows/{programId}`, 내 목록 `GET /v1/follows/me`. 내 알림 목록 `GET /v1/notifications/me`와 알림 하나 `PATCH /v1/notifications/{notificationId}`처럼 자기 자원과 특정 자원이 같은 리소스 아래에 함께 있을 수 있다. 다른 자원의 id로 가리키는 자기 자원도 같다: 활동 id로 가리키는 내 참가 기록 `GET·PUT·DELETE /v1/my-activities/{activityId}`, 일정 id로 가리키는 내 단계 기록 `PUT·DELETE /v1/stage-records/{scheduleId}`(#104). 시간표 항목 id로 가리키는 내 담은 항목 `PUT·DELETE /v1/timetable-picks/{itemId}`, 내 시간표 `GET /v1/timetables/me`와 오늘 카드 `GET /v1/timetables/me/today`도 같다(#109).
- 기록에 남기지 않을 값(FCM 기기 토큰)은 주소에 넣지 않는다. 본문으로 등록하고 서버가 준 id로 가리킨다: `POST /v1/push-tokens`, `DELETE /v1/push-tokens/{id}`(#53). 명함 교환의 일회용 코드도 같다: 교환은 본문으로 받고(`POST /v1/card-exchanges`) 만든 사람의 코드는 값이 아니라 `/current`로 가리킨다(`GET·DELETE /v1/card-exchange-codes/current`). 예외는 캘린더 구독 주소다: 캘린더 앱은 주소 하나만 받으므로 토큰이 경로에 든다(`GET /v1/calendar-feeds/{token}.ics`). 서버는 그 토큰을 저장하지도 로그에 남기지도 않는다([docs/api/calendar-feed.md](docs/api/calendar-feed.md) "구독 주소").
- 문자 그대로의 `/me`가 `/{id}`보다 먼저 맞는다. 그래도 헷갈리지 않게 `me`는 핸들 예약어다.
- 저장하지 않는 조회는 GET으로 받는다(`GET /v1/related-apps/preview?url=`).
- 로그인 주소는 동작 이름을 그대로 두고 애플 웹 방식만 `apple-web` 한 칸으로 묶는다(2026-11-09 사용자 결정): `/v1/auth/apple-web/start`·`/v1/auth/apple-web/callback`, 로그인 `POST /v1/auth/apple-web`, 연결 `POST /v1/identities/apple-web`.

## 마이그레이션

`src/main/resources/db/migration`에 `V{번호}__{설명}.sql`을 추가한다. 앱이 뜰 때 Flyway가 적용한다. DB 이름(테이블·컬럼)만 snake_case로 쓰고 JSON·쿼리·코드는 camelCase로 쓴다.

서버의 Kotlin 규칙으로 계산하는 값을 기존 행에 채울 때는 규칙을 SQL로 다시 짜지 않고 Flyway `JavaMigration` 빈으로 둔다(#228, `OrganizationRegionFill`이 버전 44, #106 `ActivityPlaceRegionFill`이 버전 49, 지역 색인 `ActivityPlaceCityFill`이 버전 89). jOOQ 코드 생성은 SQL 파일만 돌리므로 칸 · 색인은 앞 버전의 SQL이 더하고, 빈은 채우기만 한다. 버전 번호를 SQL 파일과 겹치지 않게 고른다: 버전 44 · 49 · 89는 이 빈들이 쓰므로 폴더에는 그 번호의 SQL 파일이 없다(V50부터는 SQL 파일이고 V89는 건너뛴다). 채우기가 끝나도 이 클래스는 SQL 파일처럼 지우지 않고 버전 · 설명도 바꾸지 않는다(지우면 적용된 버전을 찾지 못하고, 설명을 바꾸면 적용된 것과 달라 Flyway 검증이 기동을 막는다).
