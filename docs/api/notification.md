# 알림 API

2026-11-09 사용자 결정(fixabley/dearby-server#53): 웹 알림은 브라우저 알림으로 받고, 보내기는 Firebase Cloud Messaging(FCM)으로 한다. Android(FCM 필수)·iOS(FCM이 APNs로 넘긴다)도 같은 보내기 길(FCM HTTP v1) 하나로 묶는다.

* 기기 토큰 등록·지우기(로그인 사용자, 기기마다 여러 개, 플랫폼 `WEB`·`ANDROID`·`IOS`), 시험 알림, FCM이 다시는 쓸 수 없다고 한 토큰 지우기(#53)
* 알림 기록과 내 알림 목록·안 읽은 수·읽음(하나·모두), 알림 설정, 플랫폼(Android·iOS·웹)마다의 푸시 페이로드, 다른 도메인이 부르는 알림 남기기(#110, 알림 1단계)
* 실제로 알림을 만들어 보내는 일(선발 결과 묻기 #112, 새 모집·마감·행사 #111, 명함 교환 요청, 후기 요청 #143, 공지 #146 …)은 보내는 쪽 이슈가 한다. 지금 알림을 남기는 곳은 명함 교환(`CARD_EXCHANGED`, [명함 건네기 API](card-exchange.md) "알림"), "열리면 알림"(`RECRUITMENT_OPENED`, [발견 API](discover.md) "열리면 알림"), 팔로우한 곳의 새 모집(`NEW_RECRUITMENT`, [팔로우 API](follow.md) "새 모집 알림"), 선발 결과(`SELECTION_RESULT`, [참가 기록 API](participation.md) "선발 결과 발표"), 과제(`ASSIGNMENT_POSTED` · `ASSIGNMENT_DUE`, [챕터와 과제 API](assignment.md)), 모집 마감 임박 · 시작 하루 전(`RECRUITMENT_DEADLINE` · `EVENT_REMINDER`, 아래 "모집 마감 · 시작 알림"), 선발 결과 묻기(`STAGE_QUESTION`, 아래 "선발 결과 묻기"), 동아리 등록 요청의 결과(`CLUB_REQUEST_RESULT`, [소속 인증과 활동 등록 API](affiliation.md)), 지난 활동 추가의 참여 확인 요청 · 결과와 등록 요청의 결과(`CONFIRMATION_REQUESTED` · `CONFIRMATION_RESULT` · `PAST_ACTIVITY_REQUEST_RESULT`, [참가 기록 API](participation.md) "지난 활동 추가")다.

화면 기준은 메인 시안의 ㉗-d · ㉗-d2(알림 설정), ㉗-g · ㉗-g2 · ㉗-gA(알림 목록), ㉘-f(받은 교환 요청 행), ㉖-a · ㉖-e(선발 결과 묻기의 잠금 화면 문구)와 둘째 시안의 ①-c(후기 요청 알림)다.

알림은 user와 따로 둔 도메인이고 사용자 id만 참조한다. 알림 기록은 누르면 열 활동의 id를 들고 있지만 활동 표·서비스를 읽지 않는다. 다른 도메인이 알림 남기기(`NotificationService.notify`)를 한 방향으로 부르고 알림은 그들을 모른다. 탈퇴한 계정의 기기 토큰은 보내기에서 빼고 다음 하루 한 번 작업이 지우며, 알림 기록·설정은 탈퇴 30일 뒤 지운다(#22, [로그인 API](auth.md) "보관과 파기"). 계정 행이 지워지면(탈퇴 2년 뒤) FK로도 지워진다.

## 공통

* 기본 경로·JSON 이름·오류 본문·인증은 [로그인 API](auth.md) "공통"과 같다.
* 모든 경로는 로그인 사용자용이다(`@RolesAllowed(UserRole.Name.USER)`). 토큰이 없으면 401이다.
* 열거 값은 대문자 이름 그대로 쓴다(`WEB`, `ANDROID`, `IOS`, `STAGE_QUESTION` …).

## 엔드포인트

| 메서드·경로 | 요청 | 성공 응답 |
| --- | --- | --- |
| GET /v1/notifications/me?page=&size= | 없음 | 200 `{items: [알림], totalCount}` |
| GET /v1/notifications/me/unread-count | 없음 | 200 `{unreadCount}` |
| PATCH /v1/notifications/{notificationId} | `{read: true}` | 204 |
| PATCH /v1/notifications/me | `{read: true}` | 204 |
| GET /v1/notification-settings/me | 없음 | 200 알림 설정 |
| PATCH /v1/notification-settings/me | 바꿀 칸만 | 200 알림 설정 |
| POST /v1/push-tokens | `{token, platform}` | 200 `{id, platform, registeredAt}` |
| DELETE /v1/push-tokens/{id} | 없음 | 204 |
| POST /v1/notifications/test | 없음 | 200 `{sent, removed, failed}` |

### 주소를 이렇게 정한 까닭

* 내 알림은 README "주소"의 자기 자원(`/{리소스}/me`)이다: 목록은 `GET /v1/notifications/me`, 종 배지의 수는 그 아래 `/me/unread-count`(깊이 3), 모두 읽음은 같은 자원을 고치는 `PATCH /v1/notifications/me`다. 알림 하나는 `/{리소스}/{id}`로 가리킨다. 문자 그대로의 `me`·`test`가 `{notificationId}`보다 먼저 맞고 id는 UUID라 겹치지 않는다.
* 읽음은 알림의 칸 하나를 바꾸는 것이라 동작 주소(`POST …/read`) 대신 `PATCH`와 본문 `{read: true}`로 둔다. 읽지 않음으로 되돌리는 화면이 없어 `true`만 받는다(나중에 `false`를 받게 넓혀도 기존 요청은 그대로다).
* 다른 사용자의 알림 id로 부르면 없는 id와 같은 404다. 프로젝트(`/v1/projects/{id}`)처럼 403으로 나누지 않는다: 알림이 있다는 것 자체가 그 사람에 관한 정보이고(누가 명함 교환을 요청받았는지 등) 받는 사람 말고는 다룰 일이 없다. 그래서 주인 조건을 함께 건 조회 하나로 찾는다.
* 설정은 사용자마다 하나라 `/v1/notification-settings/me`다. `/v1/notifications/settings`로 두면 `/v1/notifications/test`(종류 이름으로 가리키는 알림)와 같은 자리에서 뜻이 섞인다.
* 기기 토큰은 토큰 값을 주소에 넣지 않는다. 주소는 nginx 접근 기록 같은 곳에 남고, 이 서버는 토큰 값을 기록에 남기지 않기로 해 왔다(로그인·GitHub 연결도 같다). 그래서 등록은 본문으로 받고, 지우기는 등록이 돌려준 `id`(`/{리소스}/{id}`)로 가리킨다.
* 등록은 같은 토큰이면 덮어쓰기라 `PUT`도 생각할 수 있지만 그러면 토큰이 주소에 들어간다. 만들거나 덮어쓰는 `POST /v1/push-tokens`로 두고, 새로 만들었는지와 관계없이 200이다.
* 시험 알림은 README "주소"의 "종류 이름으로 가리키는 자기 자원"(`/v1/social-links/github`와 같은 방식)이다: 주소의 종류 이름 `test`가 토큰 사용자에게 보내는 그 종류의 알림을 가리킨다. 깊이 2다.
* 내 기기 목록(`GET /v1/push-tokens/me`)은 쓰는 화면이 없어 만들지 않았다.

## 알림 기록

알림 하나는 받는 사람에게 **보낸 때의 글**이다. 이메일이나 이미 뜬 시스템 알림처럼, 보낸 뒤 활동 이름이 바뀌거나 조직 로고를 바꿔도 옛 알림은 그대로다. 글은 보내는 도메인이 시안의 문구로 짓고(아래 "알림 남기기") 알림은 저장·푸시·읽음만 한다.

```json
{
  "id": "26d5b2c0-d5e9-4fd7-9576-e459ab8135ce",
  "type": "STAGE_QUESTION",
  "subject": "SSAFY 17기",
  "message": "SSAFY 17기 서류 발표일이에요. 결과를 남겨 주세요",
  "iconUrl": "https://…/logo.png",
  "thumbnailUrl": "https://…/cover.png",
  "activityId": "aaaaaaaa-0000-0000-0000-000000000001",
  "data": {"scheduleId": "bbbbbbbb-0000-0000-0000-000000000001"},
  "createdAt": "2026-11-13T19:58:49.84+09:00",
  "readAt": null
}
```

| 칸 | 뜻 |
| --- | --- |
| `type` | 알림 종류(아래 "종류"). 화면은 이것으로 배지와 행 안 버튼을 고른다 |
| `subject` | 한 줄에서 굵게 그릴 앞부분(활동·조직·사람 이름) |
| `message` | 목록 한 줄의 글. 늘 `subject`로 시작한다: 화면은 앞의 `subject` 길이만큼을 굵게 그린다(㉗-g "굵은 주어가 섞인 한 문장"). 띄어쓰기는 글에 들어 있다("카카오에서 …", "SSAFY 17기 서류 …") |
| `iconUrl` | 왼쪽 원형 그림(조직 로고 등). null이면 `subject`의 첫 글자로 그린다(㉘-f "요청한 사람 이니셜 원") |
| `thumbnailUrl` | 오른쪽 썸네일(프로그램 커버). null이면 그리지 않는다(㉗-g "있을 때만") |
| `activityId` | 누르면 열 활동. null이면 누를 곳이 없다 |
| `data` | 종류마다의 문자열 키·값(아래 "종류"). 없으면 `{}`. 푸시 `data`에도 그대로 싣는다 |
| `createdAt` | 보낸 시각. 화면은 이것으로 날짜 소제목과 시각을 그린다 |
| `readAt` | 읽은 시각. null이면 안 읽음(왼쪽 청록 점) |

### 보낸 때의 글로 둔 까닭과 한계

* 다른 안은 종류와 참조(활동 id, 조직 id …)만 두고 읽을 때 조인해 글을 짓는 것이었다. 그러면 알림이 종류마다 활동·프로그램·조직·프로필(명함 교환이면 명함) 표를 읽어야 하고, 보내는 기능이 아직 없는 종류의 문구를 알림 쪽에서 지어내야 한다. 푸시는 어차피 보낸 때의 글이라 목록도 같게 둔다.
* 그림 주소는 보낸 때의 공개 주소다. 조직 로고·프로그램 커버를 바꾸면 옛 파일은 저장이 끝난 직후 저장소에서 지워지므로([업로드 API](uploads.md) "공개 파일 지우기") 그 전 알림의 그림은 바로 깨진다. 화면은 그림을 받지 못하면 `iconUrl`이 null일 때처럼 그린다.
* `activityId`에 외래 키를 두지 않는다. 활동을 지워도 알림은 남고, 누르면 활동 상세가 404를 받는다. 화면은 "찾을 수 없는 활동"으로 알린다.
* "행사 D-13", "모집 마감 D-DAY 23:59" 같은 상대 문구는 보낸 날 기준이다. 목록의 날짜 소제목(보낸 날) 아래에 그대로 읽힌다.
* 다른 사람의 이름(명함 교환을 요청한 사람)도 보낸 때의 것으로 남는다. 그 사람이 탈퇴해도 알림은 보관 기간(90일) 동안 남는다.

### 종류

`type`은 DB(`notifications.type`)·JSON·푸시 `data.type`에 같은 이름으로 쓴다. 종류를 더하면 마이그레이션의 check 제약도 함께 바꾼다. 배지는 화면이 정한다(#110 댓글: 목록 배지는 지금처럼 넷). 모르는 `type`이 오면(앱이 오래됐을 때) 배지·버튼 없이 그리고 `activityId`가 있으면 활동 상세를 연다.

| `type` | 무엇 | 보내는 이슈 | 행 안 버튼(화면) | 시스템 알림 행동 버튼 | 끄는 설정 | `data` |
| --- | --- | --- | --- | --- | --- | --- |
| `STAGE_QUESTION` | 선발 결과 묻기(㉖, ㉗-g). 아래 "선발 결과 묻기" | #112(V69) | 통과 · 탈락 · 아직 몰라요 | 통과 · 탈락 | `stageQuestion` | `scheduleId`(묻는 일정), `passedStatusOptionId`(통과 버튼이 남길 선택지), `failedStatusOptionId`(탈락 버튼이 남길 선택지. 그 일정에 탈락 선택지가 없으면 빠진다), `round`(`"1"` 첫 묻기 · `"2"` 다시 묻기) |
| `NEW_RECRUITMENT` | 팔로우한 조직 · 시리즈의 새 모집(㉗-g, [팔로우 API](follow.md) "새 모집 알림") | 팔로우(V78) | 없음(누르면 활동 상세) | 없음 | `newRecruitment` | `followed`(`PROGRAM` · `ORGANIZATION`), `programId`, `organizationId`(조직을 팔로우했을 때) |
| `RECRUITMENT_DEADLINE` | 모집 마감 임박(㉗-g). 아래 "모집 마감 · 시작 알림" | V63 | 없음 | 없음 | 없음(늘) | 없음 |
| `EVENT_REMINDER` | 시작 하루 전(㉗-g, ㉘-f). 아래 "모집 마감 · 시작 알림" | V63 | 없음 | 없음 | 없음(늘) | 없음 |
| `CARD_EXCHANGE_REQUEST` | 받은 명함 교환 요청(㉘-f) | 명함 교환 이슈 | 수락(돌려줄 명함 고르기 시트, ㉘-f2) | 없음(시트가 필요) | 없음(늘) | 요청 id 등은 그 이슈가 정한다 |
| `RECRUITMENT_OPENED` | "열리면 알림"을 건 활동의 모집이 시작됨([발견 API](discover.md) "열리면 알림") | 발견(V55) | 없음(누르면 활동 상세) | 없음 | 없음(늘) | 없음 |
| `CARD_EXCHANGED` | 명함을 주고받음([명함 건네기 API](card-exchange.md) "알림"). `data.kind`로 둘을 가른다: `RECEIVED`는 누가 내 QR을 찍어 내 명함을 받음(QR을 띄운 사람에게), `GIVEN`은 상대가 "나도 명함 주기"로 명함을 줌(받는 사람에게) | 명함 건네기(V53) | 없음(누르면 받은 명함, 없으면 상대 프로필) | 없음 | 없음(늘) | `kind`(`RECEIVED` · `GIVEN`) · `givenCardId`(내가 그 사람에게 건넨 명함의 id) · `receivedCardId`(내가 그 사람에게서 받은 명함의 id. `GIVEN`에는 늘, `RECEIVED`에는 전에 받은 것이 있을 때만) · `handle`(상대의 핸들) · `guest`(`"true"`: 가입하지 않은 사람이 받았다. 이때 `handle` · `receivedCardId` · `iconUrl`이 없고 글은 "가입하지 않은 사람이 내 명함을 받았어요"다) |
| `REVIEW_REQUEST` | 후기 요청(둘째 시안 ①-c) | #143 | 없음(누르면 후기 시트) | 없음 | 없음(정할 것 D33) | 그 이슈가 정한다 |
| `NOTICE` | 개설자의 공지(②-i) | #146 | 없음(누르면 그 공지) | 없음 | 없음(D33) | 공지 id는 그 이슈가 정한다 |
| `ASSIGNMENT_EVALUATED` | 과제 평가 | #150 | 없음 | 없음 | 없음(D33) | 그 이슈가 정한다 |
| `MIN_HEADCOUNT` | 최소 인원 미달, 개설자에게(②-g) | #144 | 없음(상세 첫 카드) | 없음 | 없음(늘) | 그 이슈가 정한다 |
| `OCCURRENCE_CANCELLED` | 회차 취소(②-g "이번 회차 닫기") | #144 | 없음 | 없음 | 없음(늘) | 그 이슈가 정한다 |
| `OCCURRENCE_SKIPPED` | 이 회차 쉬기(②-f) | #145 | 없음 | 없음 | 없음(늘) | 그 이슈가 정한다 |
| `TIMETABLE_MORNING` | 시간표 아침 알림(⑤절) | #154 | 없음 | 없음 | 없음(D33) | 그 이슈가 정한다 |
| `ASSIGNMENT_POSTED` | 과제가 생기거나 마감이 바뀜, 대상인 확정된 참가자에게([챕터와 과제 API](assignment.md) "알림") | 과제(V62) | 없음(누르면 활동 상세) | 없음 | 없음(늘) | `assignmentId`, `change`(`CREATED` · `DUE_CHANGED`) |
| `ASSIGNMENT_DUE` | 과제 마감 24시간 전, 아직 내지 않은 대상 참가자에게 | 과제(V62) | 없음 | 없음 | 없음(늘) | `assignmentId` |
| `SELECTION_RESULT` | 앱 참여 신청의 선발 결과: 단계 통과 · 확정 · 거절([참가 기록 API](participation.md) "선발 결과 발표") | 선발 결과 발표(V60) | 없음(누르면 활동 상세) | 없음 | 없음(늘) | `result`(`ADVANCED` · `CONFIRMED` · `REJECTED`), `stageId`(적은 단계일 때), `nextStageId`(`ADVANCED`일 때) |
| `CLUB_REQUEST_RESULT` | 동아리 등록 요청의 승인 · 거절, 요청한 회원에게([소속 인증과 활동 등록 API](affiliation.md) "동아리 등록 요청") | V70 | 없음(승인이면 그 동아리, 거절이면 내 요청 목록) | 없음 | 없음(늘) | `clubRequestId`, `result`(`APPROVED` · `REJECTED`), `organizationId`(승인일 때) |
| `CONFIRMATION_REQUESTED` | 호스트가 연 활동에 "참여했어요"로 참여 확인 요청이 새로 생김, 그 활동의 호스트(`participant.decide`)에게([참가 기록 API](participation.md) "지난 활동 추가"의 "알림") | V82 | 없음(누르면 그 활동의 참여 확인 요청 목록) | 없음 | 없음(늘) | `requesterId`, `requestedCompletion` |
| `CONFIRMATION_RESULT` | 참여 확인 요청의 확인 · 거절, 요청한 회원에게 | V82 | 없음(누르면 활동 상세) | 없음 | 없음(늘) | `result`(`APPROVED` · `REJECTED`), `completed` |
| `PAST_ACTIVITY_REQUEST_RESULT` | 지난 활동 등록 요청을 운영자가 활동에 이음 · 반려함, 요청한 회원에게 | V82 | 없음(이으면 활동 상세, 반려면 내 등록 요청 목록) | 없음 | 없음(늘) | `pastActivityRequestId`, `result`(`LINKED` · `REJECTED`), `confirmationRequested`(이을 때) |
| `ACTIVITY_SPACE_APPROVAL` | 활동 공간 승인 결과, 개설자에게(⑥-c) | #157 | 없음 | 없음 | 없음(늘) | 승인 · 거절은 그 이슈가 정한다 |

* `CARD_EXCHANGED`는 누르면 활동 상세가 아니라 받은 명함(`GET /v1/received-cards/{data.receivedCardId}`)을 연다. `data.kind`가 `RECEIVED`이고 `receivedCardId`가 없으면(상대가 아직 명함을 주지 않았다) 상대의 프로필(`data.handle`)을 열거나 건넨 명함(`data.givenCardId`)을 거둘 수 있게 한다. `activityId`는 QR을 띄운 활동이고 없을 수 있다(활동 밖에서 건넴). `subject`는 상대(찍은 사람 · 명함을 준 사람)의 닉네임, `iconUrl`은 그 사람의 사진이다. 글은 `RECEIVED`가 "○○님이 내 명함을 받았어요", `GIVEN`이 "○○님이 명함을 줬어요"다. `data.kind`가 없는 알림은 찍으면 서로 교환되던 때(2026-11-16)에 남은 것이다("○○님과 명함을 교환했어요", `receivedCardId`가 늘 있다). 두 뜻을 종류 둘로 나누지 않은 것은 종류를 더하면 check 제약 마이그레이션이 들기 때문이다. 계약의 QR 교환에는 요청과 수락이 없어 `CARD_EXCHANGE_REQUEST`를 쓰지 않고 따로 두었다. `CARD_EXCHANGE_REQUEST`는 지금 보내는 곳이 없다.
* 새 종류도 누르면 그 활동 상세를 열고, 종류에 따라 상세 위에 시트(후기 요청은 후기 시트)나 그 공지를 바로 띄운다(#110 댓글, 화면 이슈가 같은 규칙을 쓴다).
* 이름: 선발 결과 묻기는 활동 컨텍스트의 `stageQuestion`(2026-11-11 결정)을 따라 `STAGE_QUESTION`, 활동 공간 승인은 정할 것 D17 추천안(값을 활동으로)을 따라 `ACTIVITY_SPACE_APPROVAL`이다.
* 시스템 알림의 행동 버튼은 지금 `STAGE_QUESTION`만 있다(㉖-a2 · ㉖-e: 통과 · 탈락, 고정 이름이고 각각 `PASSED`·`FAILED` 종류 상태로 기록). 명함 교환 수락은 돌려줄 명함을 골라야 해서 시스템 알림에서 끝낼 수 없다.

## 모집 마감 · 시작 알림

2026-11-17. 계약에 이 두 알림의 규칙이 없어(02에는 "열리면 알림"과 과제 알림만 있다) 가장 단순하게 정했다. `application/reminder/ReminderService`를 1분마다 `adaptor/scheduling/ReminderScheduler`가 부른다(`dearby.reminder.cron`, `REMINDER_CRON`, 기본 매분 45초 서울 시각, advisory lock 220_004).

| `type` | 언제 | 받는 사람 | 글 |
| --- | --- | --- | --- |
| `RECRUITMENT_DEADLINE` | 모집 마감(`recruitment.to`, 시각을 모르면 23:59)이 24시간 안으로 들어옴 | 그 활동을 찜(`BOOKMARKED`)하고 아직 지원하지 않은 사람. 모집 중(`OPEN`)이고 열린 프로그램의 활동만, 닫은 활동은 뺀다 | "{활동} 모집 마감까지 하루 남았어요" |
| `EVENT_REMINDER` | 그 사람의 구분으로 해석한 활동 기간의 시작(시각을 모르면 00:00)이 24시간 안으로 들어옴 | 참가가 정해졌고 아직 시작하지 않은 사람(내 활동 `status: WAITING`, 이벤트 · 프로그램 모두) | "{활동} 곧 시작해요" |

* 사람마다 그 마감 · 시작 시각에 한 번이다. 보낸 기록(`activity_reminders`, V63)을 먼저 남기고 보낸다. 마감 · 시작을 바꾸면 새 시각으로 다시 한 번 나간다. 끄는 설정은 없다(늘 푸시, 위 "알림 설정").
* `data`는 없다. 누르면 `activityId`의 활동 상세를 연다.
* 지원함(본인 기록)이나 앱 참여 신청을 한 사람, 캘린더에만 넣은 사람은 마감 알림을 받지 않는다. 시작 알림은 선발 중 · 찜에는 가지 않는다.
* 서버가 꺼져 있던 동안 24시간 창이 지나간 것은 보내지 않는다(지난 시각은 고르지 않는다).

## 선발 결과 묻기

2026-11-17(#112). 바깥 신청 활동을 본인 기록으로 담은 사람에게 선발 단계의 결과를 남겨 달라고 묻는다. 계약(dearby-contracts product)에는 이 알림의 때와 횟수가 없어 #112의 범위와 [참가 기록 API](participation.md) "뒤 이슈가 알아야 할 것"의 규칙을 따르고, 거기에 없는 것은 아래 "정한 기본값"으로 두었다. `application/reminder/StageQuestionService`를 모집 마감 · 시작 알림과 같은 1분 작업(`ReminderScheduler`, `dearby.reminder.cron`, advisory lock 220_004)이 이어서 부른다.

| | 규칙 |
| --- | --- |
| 받는 사람 | 지원함(`APPLIED`)으로 담았고 앱 참여 신청이 아닌(본인 기록) 사람. 탈퇴한 사람, 숨긴 프로그램의 활동은 뺀다 |
| 묻는 단계 | 내 활동이 선발 중(`status: SELECTING`)이고 지금 단계(`currentStageId`)가 결과를 묻는 일정(`PASSED` 선택지가 있음)이며 그 일정에 아직 기록이 없을 때. `PASSED` 선택지가 없는 일정(시험 날 · 면접)은 묻지 않는다. 글자 날짜만 있는 일정도 묻지 않는다 |
| 첫 묻기(`round` 1) | 그 일정의 발표 시각(`from`, 시각이 없으면 그날 18:00, 서울)이 지난 뒤 24시간 안. 고른 구분으로 해석한 일정이다 |
| 다시 묻기(`round` 2) | 첫 묻기를 보내고 24시간이 지났는데도 기록이 없으면 그 뒤 24시간 안에 한 번. 그 뒤로는 묻지 않는다 |
| 글 | 목록 "{활동} {단계} 결과가 나왔나요? 결과를 남겨 주세요", 시스템 알림 "{활동} · {단계} 결과가 나왔나요?" / "결과를 남겨 주세요"(iOS는 앞에 "꾹 눌러 "가 붙는다). 단계 이름은 선발 단계의 이름(따로 적은 단계면 그 이름, 아니면 첫 진행 일정이나 발표 일정의 제목)이다 |
| 그림 | `iconUrl`은 여는 쪽 로고, `thumbnailUrl`은 프로그램 커버(마감 · 시작 알림과 같다) |
| 끄기 | 알림 설정 `stageQuestion`이 꺼져 있으면 푸시가 나가지 않는다. 알림 목록에는 남는다(위 "알림 설정"의 규칙: 설정은 푸시만 켜고 끈다) |

* 답하기: 통과 · 탈락 버튼은 `PUT /v1/stage-records/{data.scheduleId}` `{"statusOptionId": data.passedStatusOptionId 또는 data.failedStatusOptionId}`를 부르고 읽음(`PATCH /v1/notifications/{id}`)을 부른다. "아직 몰라요"는 요청이 없다(기록이 없는 상태, [참가 기록 API](participation.md) "단계 기록"). 기록이 없으면 다음 날 다시 묻기가 간다.
* 보낸 기록(`stage_questions`, V69)을 먼저 남기고 보낸다(사람 · 일정 · 회차마다 한 번). 서버가 꺼져 있던 동안 창(24시간)이 지나간 묻기는 보내지 않는다.
* 단계가 지나간 뒤에 담았어도 발표 시각에서 24시간 안이면 묻는다. 그보다 늦게 담으면 묻지 않는다.
* 발표 시각이 지난 뒤 관리자가 발표 일정의 날짜를 뒤로 미루면 새 발표 시각까지 묻지 않는다. 이미 첫 묻기를 보낸 일정은 날짜를 바꿔도 다시 첫 묻기를 보내지 않는다(다시 묻기 하나만 남는다).

### 정한 기본값

계약에 없어 이 작업에서 정한 것이다. 바꾸려면 `StageQuestionService`의 상수와 이 표를 함께 고친다.

* 다시 묻기는 "아직 몰라요"를 눌렀는지와 관계없이 첫 묻기 뒤 24시간이 지나도 기록이 없으면 보낸다(#112 "아직 몰라요면 다음 날 한 번": "아직 몰라요"는 서버에 남는 요청이 없어 기록이 없는 것과 같게 본다).
* 다시 묻기의 때는 첫 묻기에서 24시간 뒤다(정해진 시각, 예: 다음 날 19:00이 아니다).
* ㉖-c "면접이 시작됐어요. 서류는 통과로 표시할까요?"(다음 단계가 시작됐는데 앞 단계가 대기)를 따로 묻지 않는다. 지금 단계가 앞 단계로 남아 있으므로 그 발표 시각의 묻기 두 번이 그 몫을 한다. 글이 다른 셋째 묻기가 필요하면 `round` 3을 더한다(V69의 check를 바꾸는 마이그레이션이 든다).
* 글은 시안 ㉖-a의 예("SSAFY 17기 서류 발표일이에요. 결과를 남겨 주세요")를 그대로 쓰지 않았다. 단계 이름이 "서류 발표"처럼 발표 일정의 제목일 때 "서류 발표 발표일이에요"가 되지 않게 "결과가 나왔나요?"로 두었다.
* 앱 참여 신청(호스트가 결과를 발표하는 활동)에는 묻지 않는다(선발 결과는 `SELECTION_RESULT`가 알린다).

## 내 알림

### 목록: GET /v1/notifications/me?page=&size=

* 최신순이다. 보낸 시각 내림차순이고 같으면 id 내림차순이다.
* `page`는 0부터(기본 0), `size`는 1~100(기본 20)이다. 범위 밖이거나 숫자가 아니면 400이고, 마지막 쪽을 넘긴 `page`는 빈 `items`다. `totalCount`는 쪽과 관계없이 내 알림 전체 수다.
* 쪽을 넘기는 사이에 새 알림이 오면 한 칸씩 밀려 앞 쪽의 마지막 알림이 다음 쪽에 다시 나올 수 있다. 화면은 `id`로 겹친 것을 거른다(다른 목록과 같은 한계).
* 읽음 처리는 목록을 부르는 것과 따로다. 목록을 열면 모두 읽음으로 할지, 누른 것만 읽음으로 할지는 화면이 정한다.

### 안 읽은 수: GET /v1/notifications/me/unread-count

```json
{"unreadCount": 3}
```

종 배지에 쓴다. 목록을 받지 않고 수만 센다.

### 하나 읽음: PATCH /v1/notifications/{notificationId}

```json
{"read": true}
```

* 204. 이미 읽었으면 그대로 204이고 처음 읽은 시각을 둔다.
* 없거나 다른 사용자의 알림이면 404, `read`가 `false`이거나 본문이 없으면 400, UUID가 아닌 id는 400이다.
* 행을 잠가 불러온 뒤 `Notification.read`로 바꾼다(README "규칙").

### 모두 읽음: PATCH /v1/notifications/me

* 본문은 하나 읽음과 같다. 204.
* 안 읽은 내 알림을 모두 읽음으로 한다. 같은 규칙(이미 읽은 것은 처음 읽은 시각을 둔다)을 안 읽은 것만 바꾸는 문장 하나로 한다(수백 건을 불러와 하나씩 바꾸지 않는다).
* 화면이 목록을 받은 뒤 부르기 전 사이에 온 알림도 읽음이 된다. 시안에 모두 읽음 버튼이 없고 그 사이가 짧아 막지 않았다. 필요하면 본문에 선택 칸(이 시각까지)을 더한다(기존 요청은 그대로).

## 알림 설정(사용자)

```json
{"newRecruitment": true, "stageQuestion": true, "eventInProgress": true}
```

| 칸 | 시안 ㉗-d의 행 | 서버가 쓰는 곳 |
| --- | --- | --- |
| `newRecruitment` | 모집 › 새 모집 알림 | `NEW_RECRUITMENT`의 푸시 |
| `stageQuestion` | 내 활동 › 선발 결과 묻기 | `STAGE_QUESTION`의 푸시 |
| `eventInProgress` | 행사 당일 › 행사 진행 중 표시 | 쓰지 않는다. Android 앱의 진행 중 알림 스위치를 기기마다 같게 두려고 저장한다(iOS 라이브 액티비티는 시스템 설정) |

* 바꾼 적이 없으면 모두 `true`다(시안의 기본값 켜짐). 행은 처음 바꿀 때 만든다.
* `PATCH`는 준 칸만 바꾸고 바꾼 뒤의 설정을 200으로 준다. 빠진 칸과 `null`은 그대로 둔다. `{}`는 바꾸지 않고 지금 값을 준다. 문장 하나라 두 기기에서 다른 칸을 동시에 바꿔도 둘 다 남는다.
* 설정은 **푸시만** 켜고 끈다(㉗-d "채널은 푸시뿐이라 켜짐 · 꺼짐"). 꺼도 알림 목록에는 남는다. 팔로우마다의 수준은 두지 않았다([팔로우 API](follow.md) "정한 기본값").
* 세션 이동 알림(행사 당일 › 세션 이동 알림)은 계약상 iOS 기기 로컬 알림이라 서버에 두지 않는다. 화면은 이 행을 기기에 저장한다.
* 설정이 없는 종류(마감 · 행사 · 열리면 알림 · 명함 교환 요청 · 명함 교환됨 · 개설자에게 가는 알림 · 회차 취소 · 회차 쉬기 · 활동 공간 승인)는 늘 푸시로 보낸다. 후기 요청 · 공지 · 시간표 아침 알림 · 과제 평가의 스위치(정할 것 D33 추천안)는 시안에 화면이 없고 보내는 기능도 아직 없어 그 이슈가 더한다(아래 "뒤 이슈가 알아야 할 것").
* 계정 행이 지워진 토큰으로 칸을 바꾸면 401이다. 바꿀 칸이 없는 `PATCH`(`{}`, 모두 `null`)와 `GET`은 행을 만들지 않아 기본값으로 200이다.
* 모르는 키는 무시한다(서버 기본). 칸 이름을 잘못 쓰면 바뀌지 않은 채 200이니 응답으로 확인한다.

## 알림 남기기(다른 도메인이 부름)

```kotlin
notificationService.notify(
    userId,
    NotificationDraft(
        type = NotificationType.STAGE_QUESTION,
        subject = "SSAFY 17기",
        message = "SSAFY 17기 서류 발표일이에요. 결과를 남겨 주세요",
        pushTitle = "SSAFY 17기 · 서류 발표일이에요",
        pushBody = "결과를 남겨 주세요",
        activityId = activityId,
        iconUrl = organizationLogoUrl,
        thumbnailUrl = programCoverUrl,
        data = mapOf("scheduleId" to scheduleId.toString()),
    ),
)
```

1. 받는 사람이 있고 탈퇴하지 않았으면 알림 기록을 넣는다(`insert … select` 한 문장). 탈퇴했거나 없는 사용자면 아무것도 하지 않는다.
2. 그 사람의 설정이 이 종류의 푸시를 끄지 않았으면 기기 모두에 보낸다(아래 "페이로드"). FCM이 다시는 쓸 수 없다고 한 토큰은 지운다.
3. 푸시가 꺼져 있거나(FCM 설정 없음), 보낼 권한을 받지 못하거나, 기기마다 보내지 못해도 기록은 남고 예외를 던지지 않는다. 부른 쪽의 흐름을 알림 때문에 깨지 않는다.

규칙:

* **트랜잭션 밖에서 부른다.** 안에서 부르면 커밋 전에 푸시가 나가고(되돌려지면 없는 알림의 푸시) 보내는 동안 DB 연결을 쥔다. 그래서 트랜잭션 안에서 부르면 `IllegalStateException`으로 바로 실패한다(코드 실수, 500). 쓰기와 함께라면 쓰기 트랜잭션을 끝낸 뒤 부른다.
* **글은 부르는 쪽이 짓는다.** `subject`·`message`는 목록 한 줄이고 `message`는 `subject`로 시작해야 한다. `pushTitle`·`pushBody`는 시스템 알림이고 목록 글과 다를 수 있다(㉖-a: 목록 "SSAFY 17기 서류 발표일이에요. 결과를 남겨 주세요", 잠금 화면 "SSAFY 17기 · 서류 발표일이에요 / 결과를 남겨 주세요"). 푸시 글은 저장하지 않는다.
* 행동 버튼이 있는 종류(`STAGE_QUESTION`)는 iOS에서 길게 눌러야 버튼이 보여 알림이 `pushBody` 앞에 "꾹 눌러 "를 붙인다(㉖-a "꾹 눌러 결과를 남겨 주세요", ㉖-e Android "결과를 남겨 주세요"). 부르는 쪽은 Android 글을 준다.
* `subject` 200자, `message` 500자 안이어야 한다. `data`는 문자열 키·값이고 알림이 채우는 키(`type`·`notificationId`·`activityId`·`title`·`body`)와 FCM 예약 키(`from`·`message_type`, `google.`·`gcm.`으로 시작하는 키, [Message.data](https://firebase.google.com/docs/reference/fcm/rest/v1/projects.messages))는 쓸 수 없다. 어기면 코드 실수라 500이다.
* **한 번만 보내기는 부르는 쪽이 지킨다.** 같은 일정의 결과 묻기, 같은 행사의 D-13처럼 두 번 남기지 않는 일은 보내는 쪽이 자기 상태로 막는다(정할 것 D11 추천안: 묻기 상태는 묻는 대상의 컨텍스트에 두고 알림은 보내기만).
* 지금은 받는 사람 하나씩 부른다. 새 모집처럼 많은 사람에게 보낼 때 빠르게 하는 일(여럿 한 번에 넣기, 보내기를 따로 돌리기)은 #111이 잰 뒤 정한다.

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

내 기기 모두에 같은 시험 알림을 한 번씩 보낸다. 기록은 남기지 않는다.

```json
{"sent": 1, "removed": 1, "failed": 0}
```

* `sent`: FCM이 받은 기기 수. 기기에 실제로 떴는지까지는 알 수 없다.
* `removed`: FCM이 다시는 쓸 수 없다고 해서 지운 토큰 수(아래 "토큰 지우기").
* `failed`: 그 밖의 이유로 보내지 못한 기기 수. 토큰은 남긴다.
* 등록한 기기가 없으면 모두 0으로 200이다.
* 보내기 전에 FCM 보낼 권한(OAuth access token)을 받지 못하면 어느 기기에도 보낼 수 없어 502다.
* 실패해도 다시 보내지 않는다. 사용자가 다시 누르면 된다.
* 페이로드는 아래와 같은 모양이고 `data`는 `{"type": "TEST"}`뿐이다(`notificationId`·`activityId` 없음). Android는 data만 받으므로 앱이 `TEST`도 그려야 한다.

## 보내기

FCM HTTP v1 `POST https://fcm.googleapis.com/v1/projects/{projectId}/messages:send`를 기기마다 한 번 부른다. HTTP v1은 요청 하나에 대상 하나다([projects.messages.send](https://firebase.google.com/docs/reference/fcm/rest/v1/projects.messages/send)). 기기마다 따로 보내므로 기기 토큰의 플랫폼에 맞춘 페이로드를 쓴다.

* 보낼 권한: 서비스 계정 키로 scope `https://www.googleapis.com/auth/firebase.messaging`의 OAuth access token을 받는다([Authorize send requests](https://firebase.google.com/docs/cloud-messaging/send/v1-api)). Google 인증 라이브러리(`com.google.auth:google-auth-library-oauth2-http`)가 받아 두고 만료가 가까울 때만 새로 받는다.
* `projectId`는 서비스 계정 키의 `project_id`다. 설정을 따로 두지 않는다.
* 기기 토큰·access token·FCM 응답 본문은 로그에 남기지 않는다. 상태 코드와 FCM 오류 이름만 남긴다.
* FCM 문서는 서비스 계정 키를 `GOOGLE_APPLICATION_CREDENTIALS`(Application Default Credentials)로 주라고 권한다. 이 서버는 키 경로를 `FCM_SERVICE_ACCOUNT_PATH`로 따로 받는다: ADC는 개발 Mac의 gcloud 사용자 자격 증명까지 찾아 쓰므로 키가 없을 때 꺼짐(503)이 분명하지 않고, 애플 키(`APPLE_PRIVATE_KEY_PATH`)와 같은 방식으로 두려는 것이다. 키 파일은 저장소에 넣지 않는다.

### 페이로드

모든 플랫폼의 `data`(값은 문자열만, [Message](https://firebase.google.com/docs/reference/fcm/rest/v1/projects.messages)):

| 키 | 값 |
| --- | --- |
| `type` | 알림 종류(`STAGE_QUESTION` …, 시험 알림은 `TEST`) |
| `notificationId` | 알림 기록의 `id`. 눌렀거나 행동 버튼을 눌렀을 때 읽음 처리(`PATCH /v1/notifications/{id}`)에 쓴다 |
| `activityId` | 누르면 열 활동(있을 때만) |
| 그 밖 | 알림 기록의 `data`(종류마다, 위 "종류") |

웹(`WEB`):

```json
{
  "message": {
    "token": "<기기 토큰>",
    "notification": {"title": "SSAFY 17기 · 서류 발표일이에요", "body": "결과를 남겨 주세요"},
    "data": {"type": "STAGE_QUESTION", "notificationId": "…", "activityId": "…", "scheduleId": "…"},
    "webpush": {"fcm_options": {"link": "<FCM_WEB_ORIGIN>"}}
  }
}
```

iOS(`IOS`):

```json
{
  "message": {
    "token": "<기기 토큰>",
    "data": {"type": "STAGE_QUESTION", "notificationId": "…", "activityId": "…", "scheduleId": "…"},
    "apns": {"payload": {"aps": {
      "alert": {"title": "SSAFY 17기 · 서류 발표일이에요", "body": "꾹 눌러 결과를 남겨 주세요"},
      "sound": "default",
      "category": "STAGE_QUESTION"
    }}}
  }
}
```

Android(`ANDROID`):

```json
{
  "message": {
    "token": "<기기 토큰>",
    "data": {"type": "STAGE_QUESTION", "notificationId": "…", "activityId": "…", "scheduleId": "…",
             "title": "SSAFY 17기 · 서류 발표일이에요", "body": "결과를 남겨 주세요"},
    "android": {"priority": "HIGH"}
  }
}
```

* 웹은 `notification`과 `data`를 함께 싣는다. 웹이 화면 안 알림과 시스템 알림을 둘 다 그릴 수 있게 하려는 것이다. 근거는 FCM 웹 수신 문서의 표다([js/receive](https://firebase.google.com/docs/cloud-messaging/js/receive)): 페이지가 앞에 있으면 notification·data·둘 다 모두 `onMessage`로 오고, 뒤에 있으면 `notification`이 있는 메시지는 SDK 서비스 워커가 시스템 알림을 자동으로 띄운다(`data`만 있으면 `onBackgroundMessage`에서 직접 그려야 한다).
* `webpush.fcm_options.link`는 시스템 알림을 눌렀을 때 열 주소다. FCM 문서는 https 주소만 된다고 적었다(Message, js/receive). 그래서 `FCM_WEB_ORIGIN`이 비었거나 https가 아니면(로컬 `http://localhost`) 이 칸을 빼고 보낸다. 2026-11-09 실제 호출에서는 http 링크를 넣어도 FCM이 요청을 거절하지는 않았다(본문 검사는 토큰 조회보다 먼저 한다: 아래 "토큰 지우기"의 본문 오류). 지금은 웹 주소의 첫 화면을 연다. 활동 상세 주소로 열려면 웹의 경로가 정해진 뒤 `activityId`로 링크를 만든다(아래 "나중에 할 것").
* iOS는 제목·본문을 `apns.payload.aps.alert`에 둔다. FCM 레퍼런스는 `ApnsConfig.payload`가 있으면 `notification`의 제목·본문을 덮는다고 적었다. 카테고리를 넣으려면 `apns.payload`가 있어야 하므로 두 군데에 나눠 쓰지 않고 `aps.alert` 하나로 둔다. iOS는 Android와 달리 시스템이 띄우는 알림(alert)으로 보낸다: 시스템 알림에 카테고리의 행동 버튼이 붙고, 앱이 꺼져 있어도 뜬다.
* iOS `aps.sound`는 `default`다. `aps`에 `sound`가 없으면 iOS는 소리 없이 띄운다(APNs 페이로드 키). 행동 버튼이 있는 종류는 `aps.category`에 종류 이름을 넣고, 앱이 같은 이름의 `UNNotificationCategory`를 등록해 둔다.
* Android는 **data만** 보낸다. FCM Android 수신 문서의 표([android/receive](https://firebase.google.com/docs/cloud-messaging/android/receive))는 앱이 뒤에 있을 때 notification 메시지는 시스템 트레이로 가고(notification + data면 data는 누른 뒤의 intent extras로만 온다) data 메시지만 `onMessageReceived`로 온다고 적었다. 레퍼런스의 `AndroidNotification`에는 행동 버튼 칸이 없어 `STAGE_QUESTION`의 통과 · 탈락은 앱이 그려야 한다. 행동 버튼이 있는 종류만 data로 보내면 앱이 그리는 길과 시스템이 그리는 길이 둘이 되므로, 앱이 모든 알림을 `onMessageReceived`에서 그리는 한 길로 둔다(채널도 앱이 고른다. 서버는 `channel_id`를 보내지 않는다).
* Android `priority`는 `HIGH`다. FCM 문서는 data 메시지의 기본이 보통 우선순위라고 적었고, 높은 우선순위는 사용자에게 보이는 알림이 되어야 하며 그렇지 않은 패턴이 보이면 보통으로 낮출 수 있다고 적었다([android/message-priority](https://firebase.google.com/docs/cloud-messaging/android/message-priority)). 이 서버가 보내는 data 메시지는 모두 앱이 알림으로 그린다.
* 한계: 앱이 강제 종료됐거나 제조사 배터리 제한이 걸린 기기는 어느 방식이든 받지 못할 수 있다. 알림 권한이 거절된 기기는 앱이 토큰을 지워(`DELETE /v1/push-tokens/{id}`) 보이지 않는 data 메시지가 쌓이지 않게 한다.
* JSON 이름은 FCM 문서대로 snake_case(`fcm_options`)다. 이 서버의 다른 JSON(camelCase)과 다르다.
* 레퍼런스는 `token` 칸을 `fid`(Firebase Installation ID)로 옮기라고 적고, 옮기는 동안 `token`도 FID를 받는다고 적었다(2026-11-09 확인). SDK `getToken()`이 주는 값은 등록 토큰이라 `token`으로 보낸다.
* 그림(썸네일)은 푸시에 싣지 않는다. iOS는 Notification Service Extension, Android는 앱이 그려야 해서 앱이 붙을 때 정한다.
* 근거 문서는 2026-11-13 다시 읽었다. FCM 메시지 유형 개요 페이지(concept-options)는 그날 404였다.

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

다시 보내기는 하지 않는다. FCM 문서는 429·5xx를 기다렸다가 다시 보내라고 권하지만([scale-fcm](https://firebase.google.com/docs/cloud-messaging/scale-fcm)) 지금은 알림 기록이 목록에 남으므로 푸시 하나를 놓쳐도 앱 안에서는 볼 수 있다. 서버가 스스로 많이 보내기 시작할 때(#111) 정한다.

## 클라이언트가 할 일

공통:

* 종 배지는 `GET /v1/notifications/me/unread-count`, 목록은 `GET /v1/notifications/me`(쪽 넘김, `id`로 겹친 것 거르기)로 그린다. 날짜 소제목·시각은 `createdAt`, 굵은 앞부분은 `message`의 `subject` 길이만큼, 안 읽음 점은 `readAt == null`이다.
* 누르면 `activityId`의 활동 상세를 열고 `PATCH /v1/notifications/{id} {read: true}`를 부른다. **행 안 버튼(통과 · 탈락 · 아직 몰라요, 수락)으로 답했을 때와 시스템 알림을 누르거나 그 행동 버튼을 눌렀을 때도 읽음을 부른다.** 서버는 답한 것을 알림 쪽 상태로 쓰지 않으므로(정할 것 D11) 점과 배지를 지우는 것은 클라이언트 몫이다. 푸시 `data.notificationId`가 이 id다.
* 모르는 `type`은 배지 · 버튼 없이 그리고 누르면 `activityId`로 간다.
* 알림 설정 화면은 `GET·PATCH /v1/notification-settings/me`로 그린다. 세션 이동 알림은 기기에 저장한다. 시스템 알림 권한이 꺼져 있으면 맨 위 "알림이 꺼져 있어요 · 설정 열기"(㉗-d3)는 화면이 판단한다.

웹:

* Firebase 웹 앱 설정(apiKey·projectId·messagingSenderId·appId)과 웹 푸시 인증서의 공개 키(VAPID)로 `getToken({vapidKey, serviceWorkerRegistration})`을 부르고, 받은 토큰을 `POST /v1/push-tokens {token, platform: "WEB"}`로 올린다. 응답의 `id`는 지우기에 쓰도록 보관한다.
* 서비스 워커 `firebase-messaging-sw.js`가 있어야 `onMessage`도 받는다(js/receive).
* 페이지가 앞에 있을 때는 시스템 알림이 자동으로 뜨지 않는다. `onMessage(payload)`에서 `payload.notification.title`·`body`로 화면 안 알림을 그린다. 종류는 `payload.data.type`으로 가른다.
* 페이지가 뒤에 있으면 SDK가 `notification`으로 시스템 알림을 띄운다. 누르면 `FCM_WEB_ORIGIN`을 연다(https일 때만). 같은 주소가 열린 탭이 있으면 그 탭을 앞으로 가져온다(js/receive).
* 로그아웃·알림 끄기 때 `DELETE /v1/push-tokens/{id}`를 부른다. `getToken()`이 새 토큰을 주면 다시 올린다(옛 토큰은 FCM이 거절할 때 서버가 지운다).
* 서버가 503 `PROVIDER_DISABLED`를 주면 알림 켜기를 숨긴다.

iOS:

* FCM iOS SDK의 등록 토큰을 `POST /v1/push-tokens {token, platform: "IOS"}`로 올린다(시작할 때마다, 알림 권한이 있으면).
* `UNNotificationCategory` `STAGE_QUESTION`에 행동 `PASSED`(통과) · `FAILED`(탈락)를 등록한다(㉖-a2). 행동을 받으면 단계 기록을 남기고(#112가 정하는 요청) 읽음을 부른다.
* 받는 것은 `aps.alert`(제목 · 본문)와 `data` 키다. 본문의 "꾹 눌러 "는 서버가 붙인다.
* iOS로 실제로 보내려면 Firebase 프로젝트에 APNs 인증 키를 올려야 한다(아래 "설정", 막힘 #100).

Android:

* FCM 등록 토큰을 `POST /v1/push-tokens {token, platform: "ANDROID"}`로 올린다.
* 모든 알림이 data 메시지다. `FirebaseMessagingService.onMessageReceived`에서 `data.title`·`data.body`로 알림을 그리고, `data.type`으로 채널과 행동 버튼(`STAGE_QUESTION`은 통과 · 탈락, ㉖-e)을 고른다. 시험 알림(`TEST`)도 그린다.
* 알림 권한(Android 13 이상)이 거절되면 토큰을 지운다(`DELETE /v1/push-tokens/{id}`).

## 오류

| 상태 | 언제 |
| --- | --- |
| 400 | 읽을 수 없는 본문(`token`·`platform`·`read`가 빠짐, 모르는 `platform`), `read: false`, 비었거나 1024자를 넘거나 공백이 든 토큰, 범위 밖이거나 숫자가 아닌 `page`·`size`, UUID가 아닌 `id`·`notificationId` |
| 401 | access token 없음·잘못됨·만료, 지워진 계정으로 기기 토큰 등록 · 설정의 칸 바꾸기 |
| 403 | 역할(USER)이 없는 토큰 |
| 404 | 없거나 다른 사용자의 알림을 읽음으로 |
| 502 | 시험 알림에서 FCM 보낼 권한(OAuth access token)을 받지 못함 |
| 503 `PROVIDER_DISABLED` | 알림 설정이 꺼져 있을 때의 기기 토큰 등록·시험 알림. 목록·읽음·사용자 알림 설정은 꺼져 있어도 된다 |

## 설정

| 키 | 뜻 |
| --- | --- |
| `FCM_SERVICE_ACCOUNT_PATH` | Firebase 서비스 계정 키(JSON) 파일 경로. 비었거나 읽지 못하면(파일 없음, 서비스 계정 키가 아님, `project_id` 없음) 기동은 되고 등록·시험 알림이 503 `PROVIDER_DISABLED`다. 알림 남기기는 기록만 남기고 푸시를 건너뛴다. 읽지 못하면 기동할 때 경고를 남긴다 |
| `FCM_WEB_ORIGIN` | 브라우저 시스템 알림을 누르면 열 웹 주소(예: `https://dearby.wid.io.kr`). https가 아니면 링크 없이 보낸다 |

* 로컬: `.env.local`의 `FCM_SERVICE_ACCOUNT_PATH`에 키 파일의 절대 경로를 넣는다. 키 파일은 저장소 밖(또는 Git에서 빠진 `secrets/`)에 둔다.
* 운영: 배포 폴더의 `secrets/push/fcm-sender.json`에 두고 `FCM_SERVICE_ACCOUNT_PATH=/secrets/push/fcm-sender.json`(컨테이너 안 경로)로 채운다.
* 서비스 계정에는 보낼 권한(IAM `cloudmessaging.messages.create`)이 있어야 한다.

Firebase 콘솔에서 사용자가 할 일(같은 Firebase 프로젝트):

* 웹 앱을 추가해 웹 설정 값을 받는다(웹이 쓴다).
* Cloud Messaging > 웹 푸시 인증서에서 키 쌍을 만들어 공개 키(VAPID)를 받는다(웹이 쓴다).
* iOS로 보내려면 APNs 인증 키를 올린다(막힘 fixabley/dearby-server#100). 키가 없으면 iOS 기기 토큰으로 보낸 것은 FCM이 거절해 `failed`로 센다.

## 저장

`V13__push_tokens.sql`·`V47__notifications.sql`이 만든다. `V55__recruitment_alerts.sql`이 종류 check에 `RECRUITMENT_OPENED`를 더했다. `V53__card_exchange_first_met.sql`이 종류 check(`notifications_type_check`)에 `CARD_EXCHANGED`를 더했다(기존 행은 그대로다. 이 종류의 행이 생긴 뒤 이전 서버로 되돌릴 때의 주의는 [명함 건네기 API](card-exchange.md) "저장"의 배포 메모(V53)).

* `push_tokens`: `id`(지우기 주소에 쓴다), `token`(유일), `user_id`(사용자를 지우면 함께 지워진다), `platform`, `registered_at`(마지막으로 올린 시각). 등록은 `insert … on conflict (token) do update` 문장 하나다. 같은 토큰을 동시에 올려도 행은 하나이고 마지막 요청의 사용자에게 간다.
* `notifications`: 위 "알림 기록"의 칸(`data`는 jsonb 객체). 색인은 내 목록용 `(user_id, created_at desc, id desc)`(안 읽은 수도 이것으로 한 사람의 행을 좁혀 센다)와 하루 파기용 `(created_at)`이다. 넣기는 탈퇴하지 않은 사용자일 때만 하는 `insert … select from users` 문장 하나다.
* `notification_settings`: 사용자마다 한 행(`user_id` 기본 키), 칸마다 `boolean not null default true`. 바꾸기는 준 칸만 넣거나 덮어쓰는 `insert … on conflict (user_id) do update` 문장 하나다.

## 보관

| 무엇 | 언제 | 어떻게 |
| --- | --- | --- |
| 탈퇴한 계정의 기기 토큰 | 탈퇴 뒤 다음 하루 작업 | 지운다. 그 사이 보내기에서 빠진다 |
| 탈퇴한 계정의 알림 기록·알림 설정 | 탈퇴 30일 뒤 | 지운다(탈퇴한 계정의 내용과 같은 기간) |
| 알림 기록 | 만든 지 90일 뒤 | 지운다. 탈퇴 여부와 관계없다 |

* 90일은 2026-11-13 추천안이다(`Retention.NOTIFICATION`). 지난 알림을 다시 볼 일은 드물고, 새 모집처럼 많이 보내는 알림이 쌓여 목록·표가 끝없이 늘지 않게 한다. 운영에 알림이 쌓이기 전이라 첫 파기 전에 바꿀 수 있다.
* 하루 한 번 작업(`RetentionService`)이 `NotificationService.destroyExpired`로 한 트랜잭션에서 지운다.

## 뒤 이슈가 알아야 할 것

* 보내는 이슈(#111 · #112 · #143 · #144 · #145 · #146 · #150 · #154 · #157 · 명함 교환): 위 "알림 남기기"를 트랜잭션 밖에서 부른다. 목록 글(`subject`로 시작하는 `message`)과 푸시 글은 시안 문구로 짓고, 문구가 시안에 없으면 그 이슈에서 정한다. `data` 키는 위 "종류" 표에 적어 둔다.
* 끄는 스위치를 더하는 종류(정할 것 D33: 후기 요청 · 공지 · 시간표 아침 알림 · 과제 평가): `notification_settings`에 `boolean not null default true` 칸 하나(기존 행을 바꾸지 않는 마이그레이션), `NotificationSettings`의 칸과 `pushes`의 가지 하나, 요청 · 응답 칸 하나를 더한다.
* 한 번만 보내기는 보내는 쪽이 자기 상태로 지킨다(위 "알림 남기기"). 결과 묻기의 다시 묻기도 보내는 쪽의 상태(`stage_questions`, 위 "선발 결과 묻기")다(2026-11-11 결정, [참가 기록 API](participation.md) "뒤 이슈가 알아야 할 것").
* 새 종류: `NotificationType`과 check 제약(`notifications_type_check`, V53이 이름을 붙여 다시 만들었다)을 함께 바꾸는 마이그레이션을 더한다.

## 나중에 할 것

* 오래된 토큰 정리: FCM은 Android 토큰이 270일 동안 연결되지 않으면 만료로 보고, 한 달 넘게 연결되지 않은 토큰을 오래된 것으로 본다(manage-tokens). `registered_at`을 기준으로 정리하는 일은 서버가 스스로 많이 보내기 시작할 때(#111) 정한다. 지금은 사용자마다 토큰 수에 상한이 없다.
* 실패한 보내기 다시 하기(429·5xx), 많은 사람에게 보내기(#111)
* 웹 시스템 알림을 누르면 활동 상세 열기(`webpush.fcm_options.link`를 웹의 활동 주소로)
* 푸시의 그림(썸네일), iOS 앱 아이콘 배지 수(`aps.badge`)
* `token`에서 `fid`로 옮기기(클라이언트 SDK가 FID를 줄 때)
