# 챕터와 과제 API

2026-11-17(dearby-contracts product/02-states-policies.md "챕터와 과제", 01-domain "과제", DECISIONS D-50 · D-51 · D-52 · D-53). 프로그램의 일정과 과제를 챕터로 묶고, 호스트가 과제를 내면 확정된 참가자가 링크와 메모로 낸다. 채점과 의견은 없고(D-52) 낸 것은 호스트만 본다(D-53). 과제는 사람마다 낸다(D-51).

`domain/assignment`(규칙), `application/assignment`(AssignmentService), adaptor의 저장소 · 컨트롤러 · 마감 알림 작업(`AssignmentReminderScheduler`). assignment는 activity(활동 읽기 · 잠금), participation(확정된 참가자와 그 트랙), authority(호스트 판정), notification(알림 남기기)을 한 방향으로 부르고 그쪽은 assignment를 모른다. calendar가 과제 마감을 내려고 assignment를 부른다(한 방향).

## 엔드포인트

| 메서드 · 경로 | 판정 | 요청 | 성공 응답 |
| --- | --- | --- | --- |
| GET /v1/activities/{activityId}/chapters | 없음(활동을 볼 수 있으면) | 없음 | 200 `{chapters}` |
| PUT /v1/activities/{activityId}/chapters | 운영자 또는 `activity.edit` | `{chapters: [{id?, name, scheduleIds}]}` | 200 `{chapters}` |
| GET /v1/activities/{activityId}/assignments | 호스트 또는 확정된 참가자 | 없음 | 200 `{host, items}` |
| POST /v1/activities/{activityId}/assignments | 운영자 또는 `assignment.manage` | 과제 본문 | 201 과제 |
| PUT /v1/assignments/{assignmentId} | 운영자 또는 `assignment.manage` | 과제 본문(통째로 바꾸기) | 200 과제 |
| DELETE /v1/assignments/{assignmentId} | 운영자 또는 `assignment.manage` | 없음 | 204(낸 것도 함께 지워진다) |
| GET /v1/assignments/{assignmentId}/submissions | 운영자 또는 `submission.evaluate` · `assignment.manage` | 없음 | 200 제출 현황 |
| PUT /v1/assignment-submissions/{assignmentId} | 그 과제의 대상인 확정된 참가자 | `{links, memo}` | 200 과제(내 상태 · 낸 것) |
| DELETE /v1/assignment-submissions/{assignmentId} | 같다 | 없음 | 200 과제 |

* 호스트는 운영자이거나 그 활동에서 `assignment.manage` · `submission.evaluate` · `activity.edit` 가운데 하나가 있는 사람이다(과제 목록의 판정). 만들기 · 고치기 · 지우기는 `assignment.manage`만이다([권한 · 역할 API](role.md)의 기존 권한).
* 내 제출은 과제 id로 가리키는 자기 자원이다(README "주소", `stage-records/{scheduleId}`와 같은 방식).
* 챕터와 과제는 프로그램에만 있다: 프로그램 종류가 이벤트(`ProgramMode.EVENT`)면 409 `NOT_PROGRAM`. 과제는 앱에서 신청받는 활동(`INSTANT` · `APPROVAL`)에만 있다(수집한 활동은 409 `NOT_APP_JOIN`, 계약 "수집한 활동에는 과제를 두지 않습니다"). 챕터는 수집한 활동에도 둘 수 있다.

## 챕터

```json
{"chapters": [
  {"id": "c851…", "name": "1주차 · 연결", "scheduleIds": ["2306…"], "assignmentIds": ["8216…"],
   "period": {"from": {"date": "2026-11-18", "time": "10:00"}, "to": {"date": "2026-11-18", "time": "12:00"}}}
]}
```

* `name` 필수, 한 줄 50자. 50개까지(D-50). 보낸 순서가 챕터 순서다. `id`가 있으면 그 챕터를 고친 것, 없으면 새 챕터, 본문에 없는 챕터는 지운다(그 일정과 과제는 챕터 없이 남는다).
* `scheduleIds`: 그 챕터에 속한 일정(이 활동의 일정 id, [활동 API](activity.md)). 일정은 챕터 하나에만 속한다. 이 활동에 없는 일정이나 두 챕터에 같은 일정은 400 `chapters.scheduleIds`. 일정을 지우면 그 연결만 사라진다.
* `assignmentIds`: 응답만. 그 챕터에 속한 과제(마감 순). 과제는 과제 본문의 `chapterId`로 챕터에 넣는다.
* `period`: 응답만. 기간은 저장하지 않고 속한 일정(시작 · 끝)과 과제(낼 수 있기 시작하는 때 · 마감) 가운데 가장 이른 것과 가장 늦은 것이다(계약 "챕터의 기간은 따로 적지 않습니다"). 없으면 두 칸이 null.
* "진행 중인 챕터"와 "주마다 챕터 만들기"는 화면이 정한다(서버는 기간을 준다).
* 일정을 챕터에 넣는 칸을 활동 본문(`schedules[].chapterId`)에 두지 않았다: 그 칸을 모르는 관리 화면의 고치기가 지우지 않게 챕터 쪽에 둔다.

다른 트랙의 일정 가리기(V71, [활동 API](activity.md) "트랙 설정"): 가리기를 켠 구분에서 확정된 참가자(호스트 제외)가 보는 챕터에는 다른 트랙의 일정 · 과제가 빠진다(`scheduleIds` · `assignmentIds` · 기간). 과제 목록은 원래 내가 대상인 과제만이다.

## 과제

```json
{
  "id": "8216…", "activityId": "a706…", "chapterId": "c851…",
  "title": "PR 올리기", "description": null, "howToSubmit": "저장소 PR 주소",
  "opensAt": null, "dueAt": {"date": "2026-11-17", "time": "21:00"}, "acceptLate": false,
  "trackIds": ["c501…"],
  "status": "NOT_SUBMITTED", "submission": null, "counts": null
}
```

| 칸 | 규칙 |
| --- | --- |
| `title` | 필수, 한 줄 100자 |
| `description` | 할 일. 선택, 5000자(여러 줄) |
| `howToSubmit` | 내는 방법(무엇의 링크를 낼지). 선택, 500자 |
| `opensAt` | 낼 수 있기 시작하는 때. 선택(없으면 바로). [활동 API](activity.md) "날짜와 시각"의 모양, 시각을 모르면 그날 00:00 |
| `dueAt` | 마감. 필수. 시각을 모르면 그날 23:59. `opensAt`보다 앞설 수 없다(400 `dueAt`) |
| `acceptLate` | 늦은 제출 받기. 빼면 false |
| `chapterId` | 선택. 이 활동의 챕터(아니면 400 `chapterId`) |
| `trackIds` | 대상 트랙. 빼면 모두. 참가자가 속하는 구분(지원할 때 고름 · 호스트가 배정)의 항목만(골라 담기 구분의 항목 · 다른 활동의 항목은 400 `trackIds`). 읽는 법은 일정그룹과 같다(다른 구분은 그리고, 같은 구분은 또는) |
| `status` · `submission` | 참가자로 본 목록 · 제출 응답에만. 아래 "낸 것" |
| `counts` | 호스트로 본 목록에만: `{targets, submitted, late}`(대상인 확정된 참가자 수, 마감 전에 낸 수, 늦게 낸 수) |

* 활동 하나에 200개까지. 목록은 마감 순(같으면 만든 순).
* 과제 목록(`GET …/assignments`)은 호스트면 `host: true`와 모든 과제(`counts`), 확정된 참가자면 `host: false`와 내가 대상인 과제(`status` · `submission`)다. 둘 다 아니면 409 `NOT_PARTICIPANT`(시간표 담기와 같다). 확정된 참가자는 앱 참여 신청이 승인(`APPROVED`)된 사람이다.
* 고치기는 통째로 바꾸기다. 마감을 바꿔도 이미 낸 것과 그 "늦게 냄"은 그대로다.

## 낸 것

`PUT /v1/assignment-submissions/{assignmentId}` `{"links": ["https://github.com/…/pull/1"], "memo": "첫 PR"}`

* 링크는 3개까지, https만(500자). 메모는 500자(여러 줄). 둘 다 비면 400. 파일은 받지 않는다.
* 마감 전에는 몇 번이든 다시 내고 마지막 것이 남는다(`submittedAt`이 바뀐다).
* 낼 수 있기 전이면 409 `ASSIGNMENT_NOT_OPEN`. 마감(분 단위, 마감 분까지는 마감 전) 뒤에는 409 `ASSIGNMENT_CLOSED`. `acceptLate`면 마감 뒤에도 내고 `late: true`가 붙는다.
* 거두기(`DELETE`)도 낼 수 있는 동안만이다(마감 뒤에 늦은 제출을 받지 않으면 409 `ASSIGNMENT_CLOSED`). 내지 않았어도 200.
* 대상이 아닌 과제는 없는 과제와 같은 404 `ASSIGNMENT_NOT_FOUND`, 확정된 참가자가 아니면 409 `NOT_PARTICIPANT`.
* 참가자에게 보이는 상태 `status`: `NOT_SUBMITTED`(아직 안 냄) · `SUBMITTED`(냈어요) · `LATE`(늦게 냈어요) · `MISSED`(내지 않았어요: 마감이 지났고 내지 않음. 늦은 제출을 받으면 그래도 낼 수 있다).
* `submission`: `{links, memo, submittedAt, late}`.
* 참가 신청을 취소하면(참가 기록 빼기) 낸 것도 함께 지워진다.

제출 현황(`GET /v1/assignments/{id}/submissions`, 호스트만):

```json
{"assignmentId": "8216…", "totalCount": 2, "items": [
  {"userId": "…", "handle": "guest1", "name": "지원자1", "imageUrl": null, "trackIds": ["c501…"], "status": "LATE",
   "submission": {"links": [], "memo": "늦음", "submittedAt": "2026-11-16T16:11:19Z", "late": true}},
  {"userId": "…", "handle": "guest2", "name": "지원자2", "imageUrl": null, "trackIds": ["56eb…"], "status": "MISSED", "submission": null}
]}
```

* 대상인 확정된 참가자 모두(신청 순)다. 낸 사람 · 안 낸 사람 · 늦게 낸 사람을 화면이 `status`로 가른다. 확정되지 않은 사람이나 대상이 아닌 사람의 옛 제출은 싣지 않는다.
* 점수와 의견은 없다(D-52). 수료와 자동으로 이어지지 않는다(호스트가 이것을 보고 수료를 표시한다, [참가 기록 API](participation.md) "수료").

## 알림

| `type` | 언제 | 받는 사람 | 글(예) | `data` |
| --- | --- | --- | --- | --- |
| `ASSIGNMENT_POSTED` | 과제를 만듦, 마감을 바꿈 | 대상인 확정된 참가자 | "과제반 새 과제가 있어요: PR 올리기", "과제반 PR 올리기 마감이 바뀌었어요" | `assignmentId`, `change`(`CREATED` · `DUE_CHANGED`) |
| `ASSIGNMENT_DUE` | 마감 24시간 전 한 번 | 대상인 확정된 참가자 가운데 아직 내지 않은 사람 | "과제반 PR 올리기 마감까지 하루 남았어요" | `assignmentId` |

* 끄는 설정은 없다(늘 푸시). 누르면 `activityId`의 활동 상세를 열고 화면이 `data.assignmentId`의 과제를 띄운다.
* 마감 알림은 1분마다 도는 작업(`dearby.assignment-reminder.cron`, `ASSIGNMENT_REMINDER_CRON`, 기본 매분 30초 서울 시각)이 마감까지 24시간 안에 든 과제(낼 수 있게 된 것)를 찾아 보낸다. 과제마다 보낸 때(`reminded_at`)를 먼저 찍고 보내므로 한 번만 나간다(서버가 여럿이어도 advisory lock과 조건부 갱신으로 한 곳). 마감을 바꾸면 비워져 새 마감의 24시간 전에 다시 나간다.
* 만들 때 마감이 이미 24시간 안이면 "새 과제" 알림 뒤 다음 실행에서 마감 알림도 나간다.
* 대상을 바꾸는 고치기(트랙만 바꿈)는 알리지 않는다(계약은 "생기거나 마감이 바뀌면").

## 캘린더

확정된 참가자의 구독 주소에 내가 대상인 과제의 마감이 들어간다([캘린더 내보내기 API](calendar-feed.md) "과제 마감").

## 저장

V62: `activity_chapters`, `activity_chapter_schedules`(일정 → 챕터, 일정 하나에 하나), `activity_assignments`(마감 · 시작은 날짜와 시각 칸, `reminded_at`), `activity_assignment_tracks`(대상 트랙, 트랙을 지우면 그 행만), `activity_assignment_submissions`(`(assignment_id, user_id)`, 참가 기록 cascade). 활동을 지우면 모두 함께 지워진다(참가 기록이 있는 활동은 지금처럼 지울 수 없다). 알림 종류 check에 `ASSIGNMENT_POSTED` · `ASSIGNMENT_DUE`를 더했다.

## 계약과 다르게 정한 것 · 아직 없는 것

* 챕터의 기간은 계약대로 계산한다(조율자 안내의 "기간"을 저장하지 않았다).
* 일정의 챕터는 활동 본문이 아니라 챕터 쪽(`scheduleIds`)에 둔다(위 "챕터").
* "다른 트랙의 일정 가리기"는 서버에 없다: 참가자는 늘 자기가 대상인 과제만 본다.
* 반복 일정에서 "주마다 챕터 만들기", 프로그램 페이지의 "지금 할 일"과 "과제 4개 마감" 묶음은 화면이 이 응답으로 만든다.
* 복제(챕터와 과제의 구성이 넘어옴)는 서버에 복제가 없어 하지 않았다.
