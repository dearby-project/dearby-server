# 팔로우 API

조직 · 시리즈(프로그램) 팔로우다. 기준은 dearby-contracts `product/02-states-policies.md`의 "팔로우"(2026-11-17 사용자 결정)다. 계약의 "시리즈"는 이 서버의 프로그램이다.

- 도메인은 `follow`다(`application/follow`, adaptor의 저장소 · 컨트롤러). organization · program(팔로우할 곳 읽기), activity(알림에 쓸 활동 읽기), notification(새 모집 알림)을 한 방향으로 부르고 그쪽은 이 도메인을 모른다. recommendation이 팔로우한 곳을 읽으려고 이 도메인을 부른다(한 방향).
- 누가 팔로우했는지는 아무에게도(호스트 · 운영자 API에도) 주지 않는다. 수만 준다.
- 찜(예전 맞춤 대기열의 "관심 있어요"와 하나, [참가 기록 API](participation.md) "찜")은 팔로우와 따로다.

## 엔드포인트

| 메서드와 경로 | 인가 | 응답 |
| --- | --- | --- |
| PUT /v1/organization-follows/{organizationId} | 로그인 | 200 `{followerCount, following: true}` |
| DELETE /v1/organization-follows/{organizationId} | 로그인 | 204 |
| PUT /v1/program-follows/{programId} | 로그인 | 200 `{followerCount, following: true}` |
| DELETE /v1/program-follows/{programId} | 로그인 | 204 |
| GET /v1/follows/me | 로그인 | 200 내 팔로우 |
| GET /v1/organizations/{id} | 누구나 | 200 조직 + `followerCount` · `following` |
| GET /v1/programs/{id} | 누구나 | 200 프로그램 + `followerCount` · `following` |

- 주소는 "열리면 알림"(`/v1/recruitment-alerts/{activityId}`)처럼 다른 자원의 id로 가리키는 자기 자원이다(README "주소"). 내 목록은 조직과 시리즈를 한 화면(프로필 설정)에서 보므로 하나로 묶어 `/v1/follows/me`에 두었다.
- `PUT`은 이미 팔로우했어도 200이다(팔로우한 시각은 처음 것을 둔다). `DELETE`는 하지 않았어도 204다.
- 조직은 확인된 조직만 팔로우된다(없는 · 미확인 조직 404). 시리즈는 그 회원에게 열리는 프로그램이면 된다(링크로만 여는 시리즈 포함. 없거나 숨김 · 연 사람 탈퇴 404).
- 비로그인 401, UUID가 아닌 id 400.

## 조직 · 시리즈 페이지의 칸

`GET /v1/organizations/{id}`와 `GET /v1/programs/{id}`의 응답 끝에 두 칸을 더했다. 다른 칸은 그대로다.

```json
{"id": "…", "name": "테스트재단", "…": "…", "followerCount": 3, "following": true}
```

| 칸 | 뜻 |
| --- | --- |
| `followerCount` | 팔로워 수. 탈퇴한 회원은 세지 않는다 |
| `following` | 내가 팔로우했는지. 비로그인이면 `null` |

- 목록 · 하위 조직 · 활동 안의 프로그램 · 맞춤 대기열 · 만들기 · 고치기 응답에는 붙이지 않는다(페이지 한 건에만 보인다).
- 팔로우 단추를 누른 뒤에는 `PUT`의 응답(`followerCount`)으로 수를 바꾸면 된다. `DELETE`는 본문이 없으니 화면이 1을 빼거나 페이지를 다시 읽는다.

## 내 팔로우: GET /v1/follows/me

```json
{
  "organizations": [{"organization": {"id": "…", "name": "테스트재단", "…": "조직 요약"}, "followedAt": "2026-11-17T14:51:46+09:00"}],
  "programs": [{"program": {"id": "…", "name": "테스트 부트캠프", "…": "프로그램 응답"}, "followedAt": "2026-11-17T14:51:46+09:00"}]
}
```

- 각각 팔로우한 최근 순, 쪽 없이 전부다.
- `organization`은 조직 목록의 요약(`OrganizationSummaryResponse`), `program`은 프로그램 응답과 같은 모양이다.
- 지금 열리지 않는 곳(숨긴 시리즈 · 연 사람이 탈퇴한 시리즈)은 빠진다. 팔로우 행은 남아 다시 열리면 다시 보인다.

## 새 모집 알림

팔로우한 조직 · 시리즈에 새 활동 · 새 회차의 모집이 시작되면 팔로워에게 `NEW_RECRUITMENT` 알림을 한 번 남긴다([알림 API](notification.md) "종류").

| | 규칙 |
| --- | --- |
| 대상 활동 | 모집 중(`OPEN`)이 된 활동. 모집이 열린 때 = 모집 시작(시각이 없으면 00:00)과 활동을 만든 때 가운데 늦은 쪽(서울). 그래서 모집 예정이던 활동은 시작한 분에, 이미 모집 중인 채로 만든 활동은 만든 뒤 처음 도는 분에 나간다 |
| 받는 사람 | 그 시리즈의 팔로워. 공개(`PUBLIC`) 시리즈면 여는 조직과 그 시리즈를 등록한 조직([소속 API](affiliation.md))의 팔로워도. 하위 조직의 활동은 넣지 않는다(상위 조직을 팔로우해도 하위 조직이 연 활동은 오지 않는다) |
| 빼는 사람 | 탈퇴한 회원, 그 활동에 "열리면 알림"을 건 회원(그 회원에게는 `RECRUITMENT_OPENED` 하나만 간다) |
| 횟수 | 활동마다 한 번. 시리즈와 조직을 함께 팔로우했어도 회원마다 하나다. 모집 기간을 바꿔 다시 열려도 다시 보내지 않는다 |
| 열리지 않는 시리즈 | 숨겼거나 연 사람이 탈퇴한 프로그램의 활동은 보내지 않는다 |
| 늦은 것 | 모집이 열린 지 24시간이 지난 활동은 보내지 않는다(배포 · 장애 뒤에 옛 활동을 몰아 보내지 않게) |
| 끄기 | 알림 설정 `newRecruitment`가 꺼져 있으면 푸시가 나가지 않는다. 알림 목록에는 남는다 |

글:

| 팔로우한 곳 | `subject` | `message` | 시스템 알림 |
| --- | --- | --- | --- |
| 시리즈(조직도 함께 팔로우한 경우 포함) | 시리즈 이름 | `{시리즈}의 새 모집이 시작됐어요: {활동}` | `{시리즈}` / `{활동} 모집이 시작됐어요` |
| 조직만 | 조직 이름 | `{조직}에서 {활동} 모집을 시작했어요` | `{조직}` / `{활동} 모집이 시작됐어요` |

- `activityId`는 그 활동(누르면 활동 상세), `iconUrl`은 여는 쪽 로고, `thumbnailUrl`은 프로그램 커버다(열리면 알림과 같다).
- `data`: `followed`(`PROGRAM` · `ORGANIZATION`, 글을 지은 쪽), `programId`(그 시리즈), `organizationId`(팔로우한 조직. 조직을 팔로우하지 않았으면 없다. 여는 조직과 등록한 조직을 둘 다 팔로우했으면 여는 조직).
- 때: "열리면 알림"과 같은 1분 작업(`RecruitmentAlertScheduler`, `dearby.recruitment-alert.cron`, advisory lock 220_002)이 "열리면 알림"보다 먼저 `FollowService.sendDue`를 부른다. 열리면 알림을 건 회원을 빼려면 그 행이 거둬지기 전에 봐야 해서다. 이 작업이 실패해도 열리면 알림은 돈다.
- 보낸 기록(`follow_recruitment_notices`)을 먼저 넣고(넣은 쪽만) 보낸다. 넣은 뒤 보내기 전에 서버가 죽으면 그 활동의 알림은 나가지 않는다(두 번 보내지 않는 쪽).

## 추천

맞춤 대기열에서 팔로우한 조직 · 시리즈의 활동을 위로 올린다([맞춤 대기열 API](recommendation.md) "조직 · 시리즈 관심"). 팔로우한 시리즈는 시리즈 관심 1.0, 팔로우한 조직(여는 조직이나 등록한 조직이 그 조직)은 소속(같은 조직)과 같은 1.0이다. 이유는 `팔로우한 {시리즈 이름}` · `팔로우한 {조직 이름}`이다.

## 정한 기본값

계약에 없어 이 작업에서 정한 것이다.

- 주소(`organization-follows` · `program-follows` · `follows/me`)와 `PUT`이 수를 돌려주는 것.
- 페이지 한 건에만 `followerCount` · `following`을 붙이고, 비로그인의 `following`은 `null`.
- 링크로만 여는 시리즈도 팔로우할 수 있고, 그 시리즈의 새 모집은 시리즈 팔로워에게만 간다(조직 팔로워에게는 공개 시리즈만).
- 새 알림 종류를 더하지 않고 처음부터 있던 `NEW_RECRUITMENT`("팔로우한 곳의 새 모집", 설정 `newRecruitment`)를 썼다.
- 이미 모집 중인 채로 만든 활동도 "새 활동의 모집 시작"으로 보고 보낸다. 늦은 것을 버리는 창 24시간.
- 알림 글(위 표)과 시리즈 · 조직을 모두 팔로우한 회원에게 시리즈 쪽 글을 쓰는 것.
- 팔로우마다 알림 수준(전체 · 없음)은 두지 않았다(계약에 없다). 끄는 것은 알림 설정 `newRecruitment` 하나다.
- 내 활동에 이미 담은 활동이어도 보낸다.

## 클라이언트 안내

- 조직 페이지 · 시리즈 페이지: `following`으로 단추를 그리고(`null`이면 비로그인, 누르면 로그인), 누르면 `PUT`, 다시 누르면 `DELETE`. 팔로워 수는 `followerCount`. 누가 팔로우했는지 보이는 곳은 없다.
- 프로필 설정의 "팔로우" 목록: `GET /v1/follows/me`. 취소는 같은 `DELETE`.
- 알림 목록: `NEW_RECRUITMENT`는 누르면 `activityId`의 활동 상세. 배지 · 아이콘을 팔로우한 곳에 따라 고르려면 `data.followed`를 본다.
- 맞춤 대기열의 하트는 팔로우가 아니다. 하트로 팔로우를 걸지 않는다.

## 저장

마이그레이션 V78(`V78__follows.sql`). 새 표 셋만 더한다(이전 서버는 이 표를 모른다).

- `organization_follows`: `(user_id, organization_id)` 기본 키, `created_at`. 계정 · 조직을 지우면(합치기로 지울 때 포함) 함께 지워진다. `organization_id` 색인.
- `program_follows`: `(user_id, program_id)` 기본 키, `created_at`. 계정 · 프로그램을 지우면 함께 지워진다. `program_id` 색인.
- `follow_recruitment_notices`: `activity_id` 기본 키, `notified_at`. 새 모집 알림을 보낸 활동. 활동을 지우면 함께 지워진다.
- 탈퇴한 계정의 팔로우는 탈퇴 30일 뒤 하루 한 번 파기 작업이 지운다([로그인 API](auth.md) "보관과 파기"). 그 전에도 수에서는 뺀다.
