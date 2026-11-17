# 팀 API

2026-11-17(dearby-contracts product/01-domain.md "### 팀", 02-states-policies.md "## 팀", DECISIONS 2026-11-16 팀 결정들, D-38 · D-39 · D-45). 연락처를 나눈 회원끼리 활동 하나에 대해 지원 전에 팀을 꾸리고 팀으로 지원하며, 활동 안에서 팀을 꾸리고 호스트가 팀을 나눈다.

`domain/team`(규칙), `application/team`(`TeamService`), adaptor의 저장소 · 컨트롤러. team은 activity · participation · profile · card(서로 건넨 명함) · contactshare(같은 활동의 참가자 목록) · block · authority · notification을 한 방향으로 부르고 그쪽은 team을 모른다.

## 엔드포인트

| 메서드 · 경로 | 인가 | 요청 | 성공 응답 |
| --- | --- | --- | --- |
| GET /v1/activities/{id}/team-settings | 토큰 없이(활동을 볼 수 있으면) | 없음 | 200 팀 설정 |
| PUT /v1/activities/{id}/team-settings | 운영자 또는 `activity.edit` | 팀 설정 | 200 팀 설정 |
| POST /v1/activities/{id}/teams | 로그인 | `{name, intro?}` | 201 팀 |
| GET /v1/my-teams/{activityId} | 로그인 | 없음 | 200 팀(그 활동에서 내가 든 팀) |
| GET /v1/teams/{teamId} | 팀원, 기다리는 초대를 받은 사람, 호스트 | 없음 | 200 팀 |
| PUT /v1/teams/{teamId} | 팀장 | `{name, intro?}` | 200 팀 |
| DELETE /v1/teams/{teamId} | 팀장(지원하지 않은 팀) | 없음 | 204 |
| PUT /v1/teams/{teamId}/leader | 팀장 | `{userId}` | 200 팀 |
| DELETE /v1/teams/{teamId}/members/{userId}?successor= | 본인(나가기) · 팀장(내보내기) | 없음 | 204 |
| POST /v1/teams/{teamId}/invitations | 팀장 | `{handle 또는 userId, message?}` | 201 초대 |
| GET /v1/team-invitations/me | 로그인 | 없음 | 200 `{received, sent}` |
| PUT /v1/team-invitations/{id} | 받은 사람(초대) · 팀장(합류 요청) | `{status: ACCEPTED · DECLINED, reply?}` | 200 초대 |
| DELETE /v1/team-invitations/{id} | 보낸 사람 | 없음 | 204 |
| POST /v1/teams/{teamId}/application | 팀장 | `{trackIds?, answers?}`(개인 신청과 같은 본문) | 200 팀 |
| DELETE /v1/teams/{teamId}/application | 팀장(활동 시작 전) | 없음 | 200 팀 |
| PUT /v1/teams/{teamId}/approval | 운영자 또는 `participant.decide` | `{status: APPROVED · REJECTED}` | 200 `{items: [신청자], totalCount}` |
| GET /v1/activities/{id}/teams | 호스트(운영자, `participant.view` · `participant.decide`), 활동 안 팀 꾸리기 기간의 확정된 참가자 | 없음 | 200 `{items: [팀], totalCount}` |
| POST /v1/teams/{teamId}/join-requests | 기간 안의 팀이 없는 확정된 참가자 | `{message?}` | 201 초대(`kind: JOIN_REQUEST`) |
| GET · PUT · DELETE /v1/team-opt-outs/{activityId} | 로그인 | 없음 | 200 `{activityId, optedOut}` |
| GET /v1/activities/{id}/team-candidates | 기간 안의 확정된 참가자, 호스트 | 없음 | 200 `{items: [사람], totalCount}` |
| POST /v1/activities/{id}/host-teams | 운영자 또는 `participant.decide` | `{name, intro?, leaderId?, memberIds}` | 201 팀 |
| PUT /v1/teams/{teamId}/members/{userId} | 운영자 또는 `participant.decide` | 없음 | 200 팀 |
| PUT /v1/teams/{teamId}/record | 팀장(수집한 활동의 팀) | `{trackIds?}` | 200 팀 기록 결과 |
| PUT /v1/teams/{teamId}/stage-records | 팀장(수집한 활동의 팀) | `{scheduleId, statusOptionId}` | 200 팀 기록 결과 |
| DELETE /v1/teams/{teamId}/stage-records?scheduleId= | 팀장(수집한 활동의 팀) | 없음 | 200 팀 기록 결과 |

* 주소: 팀 하나는 `/v1/teams/{teamId}`, 그 활동에서 내가 든 팀은 활동 id로 가리키는 내 자원 `/v1/my-teams/{activityId}`(README "주소", `/v1/activities/{id}/teams/me`는 깊이 4라 피했다).
* 팀원 · 팀장은 사용자 id(`userId`)로 가리킨다(신청자 목록 · 역할 부여와 같다). 초대는 연락처함 · 참가자 목록이 아는 `handle`로도 보낸다(둘 다 오면 `userId`).
* 토큰이 없으면 401, 볼 수 없는 팀 · 초대는 없는 것과 같은 404다.

## 팀 설정

```json
{"applyMode": "EITHER", "minMembers": 2, "maxMembers": 4, "inActivity": false,
 "formation": {"from": null, "to": null},
 "formationPeriod": {"from": {"date": "2027-01-05", "time": null}, "to": {"date": "2027-02-01", "time": null}},
 "formationOpen": false}
```

| 칸 | 뜻 |
| --- | --- |
| `applyMode` | 지원 방식: `INDIVIDUAL`(개인, 기본) · `TEAM`(팀으로만) · `EITHER`(개인 또는 팀) |
| `minMembers` · `maxMembers` | 팀 인원의 최소 · 최대(1~50, 최소 ≤ 최대). 팀을 받거나(`TEAM` · `EITHER`) 활동 안 팀 꾸리기를 켜면 꼭 둔다. 하나만 두면 400 |
| `inActivity` | 활동 안 팀 꾸리기(아래 "활동 안에서 팀 꾸리기"). 지원 방식이 무엇이든 켤 수 있다 |
| `formation` | 활동 안 팀 꾸리기 기간. 비운 쪽은 활동 기간의 그 끝이다(계약 "기간의 기본값은 활동 시작부터 종료까지") |
| `formationPeriod` · `formationOpen` | 응답만. 비운 쪽을 채운 기간과 지금 그 기간인지 |

* 활동 본문(`PUT /v1/activities/{id}`)에 넣지 않았다(그 칸을 모르는 관리 화면의 고치기가 지우지 않게, 트랙 설정 · 결과를 알리는 방식과 같다). 통째로 바꾸기이고 빼면 기본값이다.
* 팀을 받거나 활동 안 팀 꾸리기를 켜는 것은 앱에서 신청받는 활동(`INSTANT` · `APPROVAL`)만이다(바깥 신청 활동은 409 `NOT_APP_JOIN`). 바깥 신청 활동(수집한 활동)의 팀은 팀 설정 없이 꾸린다(아래 "수집한 활동의 팀").
* 정원은 사람 수로 센다(D-38, 활동의 `capacity`가 그대로 사람 수다).

## 팀

```json
{"id": "92ac…", "activityId": "0211…", "name": "알파", "intro": "소개", "origin": "PRE_APPLY", "status": "FORMING",
 "leaderId": "…0003",
 "members": [{"userId": "…0003", "handle": "user3", "name": "회원3", "imageUrl": null, "leader": true, "joinedAt": "2026-11-16T18:36:39Z"}],
 "invitations": [{"초대": "아래 모양"}],
 "minMembers": 2, "maxMembers": 3, "editable": true, "appliedAt": null, "createdAt": "2026-11-16T18:36:39Z"}
```

| 칸 | 뜻 |
| --- | --- |
| `origin` | 꾸린 쪽(계약 `formedBy`): `PRE_APPLY`(지원 전에 참가자가) · `IN_ACTIVITY`(활동 안에서 참가자가) · `HOST`(호스트가) |
| `status` | `FORMING`(꾸리는 중) · `APPLIED`(지원함, 지원 전 팀만) · `ACTIVE`(활동 중). 해체한 팀은 지워진다(계약의 "해체됨"은 응답에 없다) |
| `leaderId` | 팀장. 호스트가 나눈 팀은 null일 수 있다. 탈퇴했으면 null |
| `members` | 수락한 팀원(들어온 순, 탈퇴한 사람은 빠진다). 초대받은 사람은 `invitations`에 있다(계약의 "초대됨") |
| `invitations` | 그 팀의 기다리는 초대 · 합류 요청. 팀원과 호스트에게만 실리고 초대받은 사람이 볼 때는 빈 목록 |
| `editable` | 지금 팀원이 팀을 고칠 수 있는지(아래 "고칠 수 있는 때") |
| `sizeWarning` | 팀원 수가 인원 범위 밖이면 `BELOW_MIN` · `ABOVE_MAX`, 아니면 null(호스트 배정의 경고, 계약 "알려 주되 막지는 않습니다") |
| `selfRecorded` | 바깥에서 지원하는 활동(`joinMode: EXTERNAL`, 수집한 활동)의 팀인지. true면 앱으로 지원하지 않고 팀장이 팀의 기록을 남긴다(아래 "수집한 활동의 팀"). 2026-11-17 더함 |

* 이름은 앞뒤 공백을 지운 한 줄 30자, 소개는 300자(빈 글은 null).
* 팀원 줄의 `contacts` · `receivedCardId`는 아래 "팀원의 연락처"다(2026-11-17 더함).

### 팀원의 연락처

계약 02 "팀 꾸리기": "지원 전에 꾸린 팀은 연락처가 이미 공개된 사이이므로 팀 화면에서 서로의 연락처를 봅니다." 팀원 줄에 두 칸을 더했다.

```json
{"userId": "…0003", "handle": "user3", "name": "회원3", "imageUrl": null, "leader": false, "joinedAt": "…",
 "contacts": [{"type": "email", "value": "u3@example.com", "externalId": null, "verified": false}],
 "receivedCardId": "1c41…"}
```

| 칸 | 뜻 |
| --- | --- |
| `contacts` | 내게 보이는 그 팀원의 연락처. 모양은 공개용 프로필의 `contacts`와 같다([프로필 API](profile.md) "공개용 프로필"). 실리지 않는 경우는 null, 실리지만 보이는 것이 없으면 빈 배열 |
| `receivedCardId` | 그 팀원이 내게 건넨 명함(`GET /v1/received-cards/{id}`로 연다). 건네지 않았거나 거뒀거나 그 팀원이 나를 차단했으면 null |

* 싣는 때: **지원 전 팀**(`origin: PRE_APPLY`)을 **그 팀의 팀원**이 볼 때, **나를 뺀 팀원**마다. 활동 안 팀 · 호스트가 나눈 팀(계약 "팀 화면에는 표시 이름만"), 호스트, 초대받은 사람, 나 자신의 줄은 null이다(호스트에게는 명함이 가지 않는다, 계약 05 "호스트에게 가는 것").
* 범위: 그 팀원의 **공개로 켠 연락처**와 **그 팀원이 내게 건넨(거두지 않은) 명함에 담은 연락처**다. 받은 명함 · 프로필 페이지(`GET /v1/profiles/{handle}`)에서 이미 보이는 것과 같고 더 넓히지 않는다(계약 05 "내 명함은 내가 고를 때만 나갑니다"). 명함의 다른 항목(실명, 직업, 링크 등)은 싣지 않는다. 그것은 `receivedCardId`로 받은 명함을 연다.
* 볼 때마다 지금 프로필과 지금 건넨 명함으로 만든다: 그 팀원이 명함을 거두거나 덜 담은 명함으로 바꾸면 다음 조회부터 빠진다. 그 팀원이 나를 차단했으면 공개 연락처만 남는다(받은 명함과 같다).
* 참가자 목록에서 서로 켜서 초대한 사이는 그 목록에서 명함을 건네기 전이면 공개 연락처만 보인다(목록에서 켠 것만으로는 명함이 건네지지 않는다, [참가자 목록에서 공유 API](contact-share.md)). 화면은 `receivedCardId`가 null이면 명함 주고받기를 권한다.

### 지원 전 팀 만들기

`POST /v1/activities/{id}/teams` `{"name": "알파", "intro": "…"}` → 201 팀(`origin: PRE_APPLY`)

* 만든 회원이 팀장이자 첫 팀원이다(계약 "만든 회원이 팀장입니다").
* 팀을 받는 활동(`applyMode` `TEAM` · `EITHER`)만이다(아니면 409 `TEAMS_NOT_ACCEPTED`). 모집이 시작되지 않은 활동에도 꾸린다. 모집 마감이 지나면 409 `TEAM_LOCKED`.
* 한 회원은 한 활동에서 팀 하나에만 든다(409 `ALREADY_IN_TEAM`). 그 활동에 개인으로 지원(대기 · 확정)했으면 409 `ALREADY_APPLIED`(계약 "지원 단계에서는 개인 지원과 팀 지원을 함께 할 수 없습니다").

### 고칠 수 있는 때

계약 "지원한 뒤의 변경": 팀을 고치는 것(이름 · 소개, 팀장 넘기기, 초대 · 수락, 내보내기)은 **모집 마감 전**까지다. 모집 마감이 따로 없는 활동은 활동 시작 일시가 마감이고(계약), 개설자가 모집을 닫았으면(`closedAt`) 마감이 지난 것이다. 시각 없는 마감은 그날 23:59까지다(모집 상태와 같다). 호스트가 모집 마감을 늦추면 함께 늦춰진다(같은 값을 본다). 활동 안 팀 꾸리기 기간에도 고칠 수 있다(아래 "활동 안에서 팀 꾸리기"). 그 밖에는 409 `TEAM_LOCKED`.

* 스스로 나가기는 언제나 된다.
* 팀장 넘기기는 고칠 수 있는 때만이다. 마감 뒤에는 팀장이 나가면서 넘긴다(`DELETE …/members/{내 id}?successor={팀원 id}`, 계약 "팀장이 나가려 할 때만").
* 팀장은 넘길 사람 없이 나갈 수 없다(409 `LEADER_MUST_TRANSFER`). 혼자 남은 팀장이 나가면 팀이 해체된다.
* 해체(`DELETE /v1/teams/{id}`)는 지원하지 않은 팀의 팀장만(지원한 팀은 409 `TEAM_APPLIED`).
* 팀장이 아닌 사람이 팀장의 일을 하면 403 `NOT_TEAM_LEADER`. 팀원이 아닌 사람을 내보내면 404 `TEAM_MEMBER_NOT_FOUND`.

## 초대와 합류 요청

`POST /v1/teams/{teamId}/invitations` `{"handle": "user4", "message": "같이 해요"}` → 201 초대

```json
{"id": "5b92…", "kind": "INVITE", "status": "PENDING",
 "team": {"id": "92ac…", "activityId": "0211…", "name": "알파", "origin": "PRE_APPLY"},
 "user": {"userId": "…0004", "handle": "user4", "name": "회원4", "imageUrl": null},
 "sender": {"userId": "…0003", "handle": "user3", "name": "회원3", "imageUrl": null},
 "message": "같이 해요", "reply": null, "createdAt": "…", "answeredAt": null}
```

* `kind`: `INVITE`(팀장이 회원을) · `JOIN_REQUEST`(팀이 없는 참가자가 팀에, 활동 안 팀 꾸리기에서). `user`는 팀원이 될 사람, `sender`는 보낸 사람. `status`: `PENDING` · `ACCEPTED` · `DECLINED` · `CANCELLED`.
* 메시지와 답은 300자, 한 번씩이다(계약 "한 번 주고받는 것으로 끝납니다").
* **지원 전 팀의 초대 조건**(계약 "서로 연락처가 공개된 회원만"): 서로 명함을 건넨 사이(두 방향 모두 거두지 않음)이거나, 같은 활동의 참가자 목록에서 서로 켠 사이(호스트가 켰고 닫히지 않은 활동, 둘 다 확정된 참가자). 아니면 409 `NOT_CONNECTED`.
* 차단: 내가 차단한 사람은 409 `USER_BLOCKED`, 나를 차단한 사람은 `NOT_CONNECTED`와 같다(차단 사실을 드러내지 않는다, [회원 차단 API](block.md)). 받은 초대에 답할 때 차단한 사이가 됐으면 그 초대는 거둬지고 409 `INVITATION_CLOSED`. 내 초대 목록에서도 빠진다.
* 그 밖의 409: 이미 그 활동의 팀에 든 사람 `ALREADY_IN_TEAM`, 그 활동에 지원한 사람 `ALREADY_APPLIED`, 팀원이 최대 인원 `TEAM_FULL`, 그 사람에게 기다리는 초대가 이미 있음 `ALREADY_INVITED`, 내가 답을 기다리는 초대 · 요청이 10건 `TOO_MANY_INVITATIONS`(계약 "10건까지"), 고칠 수 없는 때 `TEAM_LOCKED`. 나 자신은 400.
* 받은 사람에게 알림 `TEAM_INVITED`를 남긴다(아래 "알림").

`PUT /v1/team-invitations/{id}` `{"status": "ACCEPTED", "reply": "좋아요"}` → 200 초대

* 초대는 받은 사람이, 합류 요청은 그 팀의 팀장이 답한다. 그 밖의 사람은 404 `INVITATION_NOT_FOUND`. 이미 답했거나 거둔 것은 409 `INVITATION_CLOSED`.
* 수락하면 팀원이 된다. 그때 다시 본다: 고칠 수 있는 때, 다른 팀에 들지 않음, 지원하지 않음, 최대 인원이 아님(위의 409와 같다). 걸리면 초대는 그대로 기다린다.
* 거절하면 팀원이 아니다(계약 "거절하거나 답하지 않으면 팀원이 아닙니다"). 답하지 않은 초대는 지원하는 순간 사라진다(아래 "팀으로 지원하기").

`DELETE /v1/team-invitations/{id}`: 보낸 사람이 거둔다(`CANCELLED`). 다른 사람이면 404, 이미 답했으면 409 `INVITATION_CLOSED`.

`GET /v1/team-invitations/me` → `{received: [초대], sent: [초대]}`: 나에게 온 기다리는 초대와 내가 팀장인 팀에 온 기다리는 합류 요청(최근 순), 내가 보낸 기다리는 초대 · 요청.

## 팀으로 지원하기

`POST /v1/teams/{teamId}/application` `{"trackIds": ["…"], "answers": [...]}` → 200 팀(`status: APPLIED`, `appliedAt`)

* 팀장이 한다(403 `NOT_TEAM_LEADER`). 지원 전 팀만, 팀을 받는 활동만(409 `TEAMS_NOT_ACCEPTED`). 수락한 팀원이 최소 이상 최대 이하여야 한다(409 `TEAM_SIZE_OUT_OF_RANGE`). 고칠 수 있는 때(모집 마감 전)만이고 신청 규칙대로 모집 중이어야 한다(409 `RECRUITMENT_NOT_OPEN`).
* **팀원마다 신청이 하나씩 생기고 같은 팀에 묶인다**(계약). 그래서 내 활동 · 내 시간표 · 연락처 공유 · 수료는 개인 신청과 똑같이 사람마다 따진다. 내 활동(`GET /v1/my-activities…`)과 신청자 목록 · 한 사람의 줄에 `teamId`를 더했다(개인 신청은 null).
* 구분은 팀장이 고른 것이 팀원 모두에게 간다(D-45). 지원서 답은 팀장이 팀을 대표해 한 번 낸다(D-39, 팀장의 신청에 붙는다. 호스트는 팀장의 신청자 한 사람 화면에서 본다).
* 바로 참여(`INSTANT`)면 팀원 모두가 바로 승인된다. 정원은 사람 수다(D-38): 이 팀원을 뺀 확정된 수에 한 사람씩 더해 활동 정원 · 트랙 정원을 넘으면 409 `FULL` · `TRACK_FULL`이고 아무도 신청되지 않는다. 승인 방식이면 모두 대기다.
* 팀원 가운데 이미 대기 · 확정인 신청이 있으면 409 `MEMBER_ALREADY_APPLIED`(거절된 신청은 다시 낸다). 이미 이 팀으로 지원했으면 다시 부르는 것은 구분 · 답 바꾸기다(확정된 팀의 답은 409 `APPLICATION_DECIDED`).
* 아직 답하지 않은 초대는 사라진다(`CANCELLED`, 계약).
* **개인 신청**(`POST /v1/activities/{id}/applications`): 팀으로만 받는 활동은 409 `TEAM_ONLY`, 지원 전 팀에 든 사람은 409 `IN_TEAM`(계약 "개인 지원과 팀 지원을 함께 할 수 없습니다"), 팀으로 지원한 신청을 혼자 바꾸면 409 `TEAM_APPLICATION`.

## 팀의 선발

* 호스트는 팀 단위로 승인 · 거절한다: `PUT /v1/teams/{teamId}/approval` `{"status": "APPROVED"}`. 그 팀으로 낸 신청이 모두 바뀌고(정원은 사람 수, 넘으면 409 `FULL` · `TRACK_FULL`로 아무것도 바뀌지 않는다) 바뀐 팀원마다 `SELECTION_RESULT`를 알린다. 지원하지 않은 팀은 409 `TEAM_NOT_APPLIED`.
* 기존 한 사람 결정(`PUT …/participants/{userId}/approval`)으로 팀의 **대기 중인** 신청을 바꾸면 409 `DECIDE_AS_TEAM`이다. 확정된 팀원 한 명을 거절(취소)하거나 거절된 한 명을 되살리는 것은 된다(계약 "호스트는 팀원 한 명만 따로 취소할 수 있습니다").
* 선발 단계의 표시(`PUT …/selection-marks`)는 팀원 한 명에게 해도 그 팀의 대기 중인 팀원 모두에게 같은 표시가 붙는다(응답에 모두 실린다). 발표는 지금처럼 사람마다 반영되므로 팀이 함께 넘어가고 함께 확정 · 거절된다.
* 지원자 목록은 줄마다 `teamId`가 있어 화면이 팀을 한 줄로 묶고 펼친다. 팀 이름과 팀원은 `GET /v1/activities/{id}/teams`(호스트)로 받는다. 활동 안의 팀으로 묶어 볼 때는 `currentTeamId`를 쓴다(아래 "신청자 목록의 팀").
* 신청자 목록(`GET …/participants`)에 `trackCounts`를 더했다: 골라 담기가 아닌 구분의 항목마다 `{trackId, name, capacity, confirmedCount}`(지금 확정된 수와 트랙 정원). 409 `TRACK_FULL` 본문에는 `trackId` · `trackName` 칸이 더 실린다(2026-11-17 어드민 요청).
* 안내 보내기(계약 "안내 보내기는 팀원 모두에게")는 서버에 안내 기능이 아직 없다.

### 지원한 뒤

| 변경 | 모집 마감 전 | 모집 마감 뒤 |
| --- | --- | --- |
| 팀원 추가(초대 → 수락) | 된다. 새 팀원의 신청이 같은 팀의 신청을 따라 생긴다(대기면 대기, 확정이면 정원을 보고 확정) | 409 `TEAM_LOCKED` |
| 팀원 내보내기 | 된다. 그 사람의 신청이 취소된다 | 409 `TEAM_LOCKED` |
| 이름 · 소개, 지원서 답(`POST …/application` 다시) | 된다 | 409 `TEAM_LOCKED` |
| 팀장 넘기기 | 된다 | 나가면서만(`?successor=`) |
| 팀원이 스스로 나감(`DELETE …/members/{내 id}` 또는 `DELETE /v1/my-activities/{activityId}`) | 된다. 본인의 신청만 취소되고 팀은 남는다 | 같다 |
| 팀 지원 취소(`DELETE …/application`) | 된다. 팀원 모두의 신청이 취소되고 팀은 꾸리는 중으로 | 활동 시작 전까지(뒤는 409 `ACTIVITY_STARTED`) |

* 팀장이 넘길 사람 없이 내 활동에서 빼면 409 `LEADER_MUST_TRANSFER`다.
* 팀원이 나가 최소 인원보다 적어져도 취소하지 않고 호스트에게 `TEAM_BELOW_MIN`을 알린다(그 활동 범위와 위쪽에서 `participant.decide`가 든 역할을 받은 사람들. 운영자 계정은 받지 않는다).
* 팀장이 나가면 팀장이 낸 지원서 답도 그 신청과 함께 지워진다(답은 신청에 붙는다). 새 팀장이 마감 전에 다시 낸다.
* 활동 안 팀 꾸리기 기간에는 팀원이 참가를 유지한 채 나가고 옮긴다(아래).

## 신청자 목록의 팀

2026-11-17. 신청자 줄(`GET /v1/activities/{id}/participants`와 신청자를 내는 다른 응답, 한 사람 보기)에 두 칸이 있다.

| 칸 | 뜻 | 쓰는 곳 |
| --- | --- | --- |
| `teamId` | 팀으로 지원한 묶음: 이 신청이 그 팀의 팀 단위 결정(`PUT /v1/teams/{id}/approval`) · 선발 표시 · 팀 지원 취소를 따르는지 | 선발(지원자 목록에서 팀을 한 줄로) |
| `currentTeamId` | 지금 든 팀(지원한 팀, 활동 안에서 꾸린 팀, 호스트가 나눈 팀). 없으면 null | 활동 중의 팀 묶음(호스트 · 참가자끼리 꾸린 팀으로 묶어 보기, 아직 팀이 없는 참가자 찾기) |

* 화면은 선발 화면에서는 `teamId`로, 활동이 시작한 뒤의 참가자 화면에서는 `currentTeamId`로 묶는다. 팀 이름 · 팀원은 `GET /v1/activities/{id}/teams`에서 id로 찾는다.
* 둘이 다른 때: 개인으로 지원했다가 활동 안 팀에 든 사람(`teamId` null), 지원한 팀에서 빠져 다른 팀으로 옮긴 사람(`teamId` null, 아래).

### 지원한 팀에서 빠질 때

지원한 팀(`origin: PRE_APPLY`, 지원함)에서 팀원이 **신청을 둔 채** 빠지면 그 사람의 신청 `teamId`를 비운다(신청 상태 · 구분 · 답은 그대로).

| 경우 | 신청 | `teamId` |
| --- | --- | --- |
| 호스트가 다른 팀으로 옮김(`PUT /v1/teams/{id}/members/{userId}`, `POST …/host-teams`) | 그대로 | 비움 |
| 호스트가 팀에서 뺌(`DELETE /v1/teams/{id}/members/{userId}`) | 그대로 | 비움 |
| 활동 안 팀 꾸리기 기간에 스스로 나감 · 다른 팀으로 옮김 | 그대로 | 비움 |
| 그 밖에 스스로 나감 · 팀장이 내보냄 | 취소(지금과 같다) | (신청이 없어진다) |

* 그래서 팀 단위 승인 · 거절, 선발 표시의 팀 전파, 팀 지원 취소는 **지금도 그 팀에 있는 팀원**의 신청에만 간다. 옮긴 사람은 개인 신청처럼 한 사람씩 결정한다(`DECIDE_AS_TEAM`에 걸리지 않는다). 구분도 혼자 바꿀 수 있다(`TEAM_APPLICATION`에 걸리지 않는다. 모집 마감 뒤에는 호스트만).
* 같은 팀에 다시 들어와도 `teamId`는 돌아오지 않는다(`currentTeamId`로 보인다).
* 팀장을 옮기면 팀장이 낸 지원서 답(D-39)은 옮긴 팀장의 신청에 남는다. 지원한 팀에는 답이 없게 된다(호스트는 옮기기 전에 본다).
* 이전에는 "활동 안에서 팀을 옮겨도 지원한 팀 그대로"였다. 그러면 팀 단위 거절 · 팀 지원 취소가 이미 다른 팀으로 간 사람의 신청까지 바꾸어 이렇게 정했다.

## 활동 안에서 팀 꾸리기

계약 02 "활동 안에서 팀 꾸리기". 팀 설정의 `inActivity`를 켜고 그 기간(`formation`, 비운 쪽은 활동 기간) 안일 때다(`formationOpen`). 시각 없는 시작은 그날 00:00, 끝은 그날 23:59까지다.

* **확정된 참가자**(앱 참여 신청이 승인된 사람)만 팀을 만들고 든다. 기간 안의 확정된 참가자가 `POST /v1/activities/{id}/teams`를 부르면 활동 안 팀(`origin: IN_ACTIVITY`)이 생긴다(그 밖에는 지원 전 팀 규칙). 확정되지 않은 사람은 409 `NOT_PARTICIPANT`(지원 전 팀도 받지 않으면 `TEAMS_NOT_ACCEPTED`).
* **초대**: 같은 활동의 확정된 참가자면 누구나다. 연락처를 나눈 사이가 아니어도 된다. 확정되지 않은 사람 409 `NOT_PARTICIPANT`, "초대 받지 않기"를 켰거나 나를 차단한 사람 409 `CANNOT_INVITE`(차단 사실을 드러내지 않는다), 내가 차단한 사람 409 `USER_BLOCKED`. 메시지 · 답 300자, 기다리는 초대 · 요청 10건(지원 전과 같다).
* **합류 요청**: `POST /v1/teams/{teamId}/join-requests` `{"message": "…"}`. 팀이 없는 확정된 참가자가 보내고 그 팀의 팀장이 `PUT /v1/team-invitations/{id}`로 답한다. 팀장이 없는 팀(호스트가 나눈 팀)은 409 `NO_TEAM_LEADER`, 이미 요청함 409 `ALREADY_REQUESTED`, 팀장을 내가 차단함 409 `USER_BLOCKED`, 팀장이 나를 차단함 409 `CANNOT_REQUEST`, 기간 밖 409 `TEAM_LOCKED`, 최대 인원 409 `TEAM_FULL`. 팀장에게 `TEAM_JOIN_REQUESTED`.
* 수락하면 팀원이 되고 **신청은 그대로다**(계약 "이미 확정된 신청에 팀이 붙을 뿐입니다"). 신청의 `teamId`는 팀으로 지원한 팀일 때만 있고 활동 안에서 든 팀은 `GET /v1/my-teams/{activityId}`(본인), 신청자 줄의 `currentTeamId`(호스트)로 본다.
* 기간 동안에는 모든 팀(지원해 들어온 팀 포함)이 팀원 추가 · 내보내기 · 팀장 넘기기 · 이름 고치기를 하고(`editable` true), 팀원은 나와서 다른 팀에 든다. 팀을 나와도 참가는 유지된다(지원해 들어온 팀원도. 그 신청의 `teamId`는 비워진다, 위 "지원한 팀에서 빠질 때"). 기간이 끝나면 팀은 고정되고 스스로 나가기만 된다.
* **팀 찾기 목록**: `GET /v1/activities/{id}/team-candidates` → `{items: [{userId, handle, name, imageUrl, bio, teamId, teamName, optedOut}], totalCount}`. 확정된 참가자(신청 순)의 늘 보이는 것과 한 줄 소개(`bio`, 프로필에서 공개로 켰을 때만), 든 팀. 연락처는 없다. 참가자는 기간 안에만 보고(아니면 403) 나 · "초대 받지 않기"를 켠 사람 · 차단한 사이(어느 쪽이든)와 나를 신고한 사람은 빠진다. 호스트는 언제나 모두를 보고 `optedOut`이 실린다(참가자에게는 null). 아직 팀이 없는 참가자는 `teamId`가 null인 사람이다.
* **팀 목록**: `GET /v1/activities/{id}/teams`를 기간 안의 확정된 참가자도 본다(합류 요청할 팀 찾기). 기다리는 초대는 그 팀의 팀원 · 호스트에게만 실린다.
* **초대 받지 않기**: `PUT /v1/team-opt-outs/{activityId}`(켜기), `DELETE`(끄기), `GET`(지금 값). 켜려면 그 활동의 참가 기록이 있어야 한다(404 `MY_ACTIVITY_NOT_FOUND`). 켜면 팀 찾기 목록에서 빠지고 초대를 받지 않는다(합류 요청은 스스로 보낼 수 있다). 참가 기록을 지우면 함께 지워진다.
* 초대 메시지 신고(계약 "초대 메시지는 신고할 수 있습니다"): `POST /v1/reports/team-invitations` `{"invitationId", "reason", "detail?"}`. 받은 쪽(초대는 받은 사람, 합류 요청은 팀장)만 한다([신고 API](report.md) "팀 초대").

## 호스트가 팀을 나누기

계약 02 "호스트가 팀을 나누기". 운영자 또는 그 활동의 `participant.decide`. 연락처 조건과 참가자의 수락이 없고 기간의 제한도 받지 않는다(활동 안 팀 꾸리기를 켜지 않아도 된다).

* 만들기: `POST /v1/activities/{id}/host-teams` `{"name": "1조", "leaderId": null, "memberIds": ["…"]}` → 201 팀(`origin: HOST`). 팀원은 확정된 참가자여야 하고(409 `NOT_PARTICIPANT`) 다른 팀에 있었으면 옮겨진다(빈 팀은 지워지고, 팀장이 빠지면 그 팀은 팀장이 없다). 팀장은 팀원 가운데 하나이거나 없다(400).
* 넣기 · 옮기기: `PUT /v1/teams/{teamId}/members/{userId}` → 200 팀. 이미 그 팀원이면 그대로.
* 빼기: `DELETE /v1/teams/{teamId}/members/{userId}`(호스트가 부르면 언제나 되고 신청은 그대로다. 지원한 팀에서 빼거나 옮기면 신청의 `teamId`를 비운다, 위 "지원한 팀에서 빠질 때").
* 팀장 정하기 · 비우기: `PUT /v1/teams/{teamId}/leader` `{"userId": …}` · `{}`. 이름 고치기 `PUT /v1/teams/{teamId}`, 해체 `DELETE /v1/teams/{teamId}`(지원한 팀은 409 `TEAM_APPLIED`)도 호스트가 언제나 한다. 참가자끼리 꾸린 팀도 고친다.
* 배정되거나 옮겨진 사람에게 `TEAM_ASSIGNED`를 알린다. 인원 범위를 벗어나도 막지 않고 팀 응답의 `sizeWarning`으로 알린다.
* 팀장이 없는 팀은 팀원 추가 · 내보내기를 호스트만 한다(팀장의 일이라 403 `NOT_TEAM_LEADER`).
* 활동 안 팀 꾸리기가 꺼져 있으면 참가자는 호스트가 나눈 팀에서 스스로 나올 수 없다(409 `TEAM_LOCKED`, 계약 "바꾸려면 호스트에게 요청합니다").
* 호스트가 배정한 팀원끼리는 연락처가 자동으로 공개되지 않는다. 팀 응답에는 늘 보이는 것만 있다(`contacts` · `receivedCardId`는 null, 화면이 연락처 공유를 권한다).

## 수집한 활동의 팀

2026-11-17. 계약 02 "### 수집한 활동의 팀": "수집한 활동에도 팀을 꾸릴 수 있습니다. 실제 지원은 외부 사이트에서 합니다. 지원함, 합격, 불합격은 팀장이 팀의 기록으로 남기고, 팀원 모두의 본인 기록에 똑같이 적용됩니다. 팀원은 자기 기록을 따로 고칠 수 있습니다." 출시 범위다(README "외부에서 수집한 활동과 본인 기록", "팀").

* **꾸리기**: 바깥에서 지원하는 활동(`joinMode: EXTERNAL`)에는 팀 설정 없이 `POST /v1/activities/{id}/teams`로 지원 전 팀(`origin: PRE_APPLY`, `selfRecorded: true`)을 만든다. 초대 조건(서로 연락처를 나눈 사이), 한 활동에 팀 하나, 고칠 수 있는 때(모집 마감 전), 나가기 · 내보내기 · 해체는 지원 전 팀과 같다. 인원 범위가 없어 팀 인원 한도(50명)까지 든다.
* 앱으로 지원하지 않는다: `POST /v1/teams/{id}/application`은 409 `NOT_APP_JOIN`. 팀의 `status`는 늘 `FORMING`이다(지원 여부는 아래 기록이 나타낸다). 팀 설정(`PUT …/team-settings`)은 지금처럼 바깥 신청 활동에 팀을 받게 할 수 없다(409 `NOT_APP_JOIN`).
* **팀의 지원함**: `PUT /v1/teams/{teamId}/record` `{"trackIds": [...]}`. 팀장이 부르면 팀장과 지금 팀원 모두의 기록이 지원함과 그 구분으로 담긴다(`PUT /v1/my-activities/{activityId}` `{saveType: APPLIED}`를 사람마다 한 것과 같다. 없으면 만들고 찜이었으면 바꾼다).
* **팀의 단계 결과(합격 · 불합격)**: `PUT /v1/teams/{teamId}/stage-records` `{"scheduleId", "statusOptionId"}`, 지우기(대기로) `DELETE /v1/teams/{teamId}/stage-records?scheduleId=`. 내 단계 기록(`PUT · DELETE /v1/stage-records/{scheduleId}`)을 팀장과 지금 팀원마다 한 것과 같다.
* 응답(팀 기록 결과):

```json
{"myActivity": {"내 활동": "팀장 자신의 것"}, "appliedUserIds": ["…0001", "…0004"], "skippedUserIds": []}
```

* 팀장 것을 먼저 남긴다. 팀장에게 남길 수 없으면 그 오류(내 활동 · 단계 기록과 같다: 409 `NOT_APPLIED` · `STAGE_NOT_IN_MY_SCHEDULES`, 404 `MY_ACTIVITY_NOT_FOUND`, 400)로 끝나고 팀원에게는 남기지 않는다. 팀의 활동 일정이 아니면 404.
* 팀원마다 따로 남긴다: 그 팀원에게 남길 수 없으면(지원함이 아님 · 그 일정이 그 사람의 구분에 없음 · 담지 않음) 그 사람만 건너뛰고 `skippedUserIds`에 싣는다. 그래서 내 활동에서 뺀 팀원(혼자 그만둠)은 단계 결과를 받지 않는다(지원함을 다시 남기면 다시 담긴다).
* **팀원이 따로 고치기**: 사본이므로 팀원은 남겨진 기록을 내 활동 · 단계 기록 API로 고친다(예: 혼자 불합격, 그만둠). 팀장이 같은 일정에 다시 남기면 그때 팀원 모두에게 다시 덮어쓴다.
* 팀장만(403 `NOT_TEAM_LEADER`), 그 팀의 팀원이 아니면 404 `TEAM_NOT_FOUND`, 앱에서 신청받는 활동의 팀은 409 `APP_JOIN_ACTIVITY`. 고칠 수 있는 때(모집 마감)와 관계없이 언제나 남긴다(결과는 마감 뒤에 나온다).
* 알림은 남기지 않는다. 팀원은 내 활동에서 바뀐 상태를 본다.
* 계약 02 "제출물과 수상 · 수집한 활동"의 "팀이 있으면 팀장이 팀의 기록으로 적고"(제출물 · 수상의 본인 기록)는 서버에 그 기록 자체가 아직 없어 여기에 없다. 수료의 본인 기록(`PUT /v1/my-activities/{id}/completion`)은 사람마다 남긴다(계약이 팀으로 적용한다고 정하지 않았다).

## 알림

| 종류 | 언제 · 누구에게 | 글 | `data` |
| --- | --- | --- | --- |
| `TEAM_INVITED` | 초대를 받음, 받은 사람에게 | "회원3님이 알파 팀에 초대했어요"(`subject`는 보낸 사람의 닉네임, 푸시 본문은 메시지) | `teamId`, `invitationId` |
| `TEAM_BELOW_MIN` | 지원한 팀의 팀원이 나가 최소 인원보다 적어짐, 호스트에게 | "알파 팀이 최소 인원(2명)보다 적어졌어요"(`subject`는 팀 이름) | `teamId`, `memberCount` |
| `TEAM_JOIN_REQUESTED` | 내가 팀장인 팀에 합류 요청이 옴 | "회원8님이 인팀 팀에 합류를 요청했어요"(`subject`는 요청한 사람, 푸시 본문은 메시지) | `teamId`, `invitationId` |
| `TEAM_ASSIGNED` | 호스트가 나를 팀에 넣거나 옮김 | "호스트팀 팀에 배정됐어요"(`subject`는 팀 이름) | `teamId` |

끄는 설정은 없다(늘). 누르면 `activityId`의 활동 상세를 열고 화면은 `data.invitationId`로 초대를 띄운다. V73이 네 종류를 알림 종류 check에 함께 더했다.

## 저장(V73)

새 표 넷과 알림 종류 check. 기존 표는 바꾸지 않는다(이전 서버는 이 표를 모른다).

* `activity_team_settings`: 활동마다 한 행(없으면 기본값), 설정 칸 규칙은 check로도 막는다. 활동을 지우면 함께.
* `teams`: `id`, `activity_id`(활동을 지우면 함께), `name`, `intro`, `leader_id`(계정 행이 지워지면 null), `origin`, `applied_at`, 시각. `(id, activity_id)` 유일(팀원 · 초대의 복합 외래 키).
* `team_members`: `(team_id, user_id)`, `activity_id`, `joined_at`. `(activity_id, user_id)` 유일이라 한 활동에 팀 하나가 DB로도 지켜진다(동시에 두 팀에 들면 하나만 남고 409 `ALREADY_IN_TEAM`).
* `team_invitations`: `kind`, `user_id`, `sender_id`, `message` · `reply`(300자), `status`, 시각. 같은 팀과 같은 사람 사이의 기다리는 것은 하나(부분 유일 색인).
* 쓰기는 활동 행을 key share로 잡고 팀 행을 잠근 뒤 한다(팀원 수 · 팀장을 보는 쓰기끼리 차례).
* 탈퇴한 사람은 팀원 목록 · 인원에서 빠진다. 행은 계정 행이 지워질 때 함께 지워진다.

## 저장(V74)

`activity_participations.team_id`(팀을 가리키는 외래 키, 팀이 지워지면 null, check: 신청에만). 기존 행은 null(개인 신청). 지원한 팀은 지원 취소 전에 해체할 수 없다.

## 저장(V75)

`team_opt_outs`: `(user_id, activity_id)` "초대 받지 않기"를 켠 사람과 시각. 참가 기록을 외래 키로 가리켜 신청 취소 · 빼기와 함께 지워진다. 새 표만 더한다.

## 저장(V76)

신고(`reports`)의 도메인 check에 `TEAM_INVITATION`을 더하고 신고한 글의 사본 칸 `target_content`(300자, 기존 행은 null)를 더했다([신고 API](report.md) "팀 초대").

## 빈 곳

* 신청 자격(팀원 모두가 자격을 갖춰야 함): 하지 않는다. 계약 README "호스트 계약 뒤": "신청 자격(참가 중, 수료자). 출시 때는 '제한 없음'만 씁니다"(DECISIONS 2026-11-16 "신청 자격(참가 중, 수료자)은 호스트 계약 뒤"). 출시에는 모두 "제한 없음"이라 막을 사람이 없다.
* 안내 보내기(팀원 모두에게): 서버에 안내 기능이 없다.

## 계약에서 정한 것 · 기본값으로 둔 것

* D-38(정원은 사람 수), D-39(지원서는 팀장이 한 번 답함), D-45(팀장이 고른 트랙이 팀원 모두에게)를 기본안대로 따른다.
* 팀원의 연락처(2026-11-17): 계약은 "팀 화면에서 서로의 연락처를 봅니다"까지만 정했다. 범위는 가장 좁게 이미 보이는 것(공개 연락처 + 내게 건넨 명함의 연락처)으로 두었다. 팀이 되었다고 명함에 담지 않은 연락처를 새로 열지 않는다.
* 신청자 목록의 팀(2026-11-17): 계약은 "호스트의 지원자 목록에는 팀이 한 줄로"까지다. 지금 든 팀(`currentTeamId`)을 따로 두고, 지원한 팀에서 신청을 둔 채 빠지면 신청의 `teamId`를 비우는 것으로 정했다.
* 수집한 활동의 팀(2026-11-17): 팀의 기록은 사본으로 남기고 팀장이 다시 남길 때 덮어쓴다, 남길 수 없는 팀원은 건너뛴다, 팀 설정 없이 꾸리고 인원 한도 50명, 기록에는 마감이 없다는 기본값으로 두었다.
* 정해 둔 것(계약에 없음): 팀 인원 한도 50명, 이름 30자, 팀 설정으로 팀을 받는 것은 앱에서 신청받는 활동만(바깥 신청 활동은 설정 없이 "수집한 활동의 팀"), 모집 마감 뒤에는 지원 전 팀을 새로 만들 수 없다, 혼자 남은 팀장이 나가면 해체, 차단당한 쪽에는 `NOT_CONNECTED`로 답한다.
