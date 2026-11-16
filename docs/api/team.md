# 팀 API

2026-11-17(dearby-contracts product/01-domain.md "### 팀", 02-states-policies.md "## 팀", DECISIONS 2026-11-16 팀 결정들, D-38 · D-39 · D-45). 연락처를 나눈 회원끼리 활동 하나에 대해 지원 전에 팀을 꾸리고 팀으로 지원하며(팀 지원은 다음 PR), 활동 안에서 팀을 꾸리고 호스트가 팀을 나눈다(그다음 PR).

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
| `inActivity` | 활동 안 팀 꾸리기(다음 PR에서 쓴다) |
| `formation` | 활동 안 팀 꾸리기 기간. 비운 쪽은 활동 기간의 그 끝이다(계약 "기간의 기본값은 활동 시작부터 종료까지") |
| `formationPeriod` · `formationOpen` | 응답만. 비운 쪽을 채운 기간과 지금 그 기간인지 |

* 활동 본문(`PUT /v1/activities/{id}`)에 넣지 않았다(그 칸을 모르는 관리 화면의 고치기가 지우지 않게, 트랙 설정 · 결과를 알리는 방식과 같다). 통째로 바꾸기이고 빼면 기본값이다.
* 팀을 받거나 활동 안 팀 꾸리기를 켜는 것은 앱에서 신청받는 활동(`INSTANT` · `APPROVAL`)만이다(바깥 신청 활동은 409 `NOT_APP_JOIN`). 수집한 활동의 팀(계약 "수집한 활동의 팀")은 아직 없다.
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

* 이름은 앞뒤 공백을 지운 한 줄 30자, 소개는 300자(빈 글은 null).
* 지원 전 팀의 팀원끼리는 서로 연락처를 이미 나눈 사이라 연락처는 팀 화면이 아니라 받은 명함 · 프로필에서 본다(팀 응답에는 연락처를 싣지 않는다).

### 지원 전 팀 만들기

`POST /v1/activities/{id}/teams` `{"name": "알파", "intro": "…"}` → 201 팀(`origin: PRE_APPLY`)

* 만든 회원이 팀장이자 첫 팀원이다(계약 "만든 회원이 팀장입니다").
* 팀을 받는 활동(`applyMode` `TEAM` · `EITHER`)만이다(아니면 409 `TEAMS_NOT_ACCEPTED`). 모집이 시작되지 않은 활동에도 꾸린다. 모집 마감이 지나면 409 `TEAM_LOCKED`.
* 한 회원은 한 활동에서 팀 하나에만 든다(409 `ALREADY_IN_TEAM`). 그 활동에 개인으로 지원(대기 · 확정)했으면 409 `ALREADY_APPLIED`(계약 "지원 단계에서는 개인 지원과 팀 지원을 함께 할 수 없습니다").

### 고칠 수 있는 때

계약 "지원한 뒤의 변경": 팀을 고치는 것(이름 · 소개, 팀장 넘기기, 초대 · 수락, 내보내기)은 **모집 마감 전**까지다. 모집 마감이 따로 없는 활동은 활동 시작 일시가 마감이고(계약), 개설자가 모집을 닫았으면(`closedAt`) 마감이 지난 것이다. 시각 없는 마감은 그날 23:59까지다(모집 상태와 같다). 호스트가 모집 마감을 늦추면 함께 늦춰진다(같은 값을 본다). 활동 안 팀 꾸리기 기간에도 고칠 수 있다(다음 PR). 그 밖에는 409 `TEAM_LOCKED`.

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
* 거절하면 팀원이 아니다(계약 "거절하거나 답하지 않으면 팀원이 아닙니다"). 답하지 않은 초대는 지원하는 순간 사라진다(다음 PR).

`DELETE /v1/team-invitations/{id}`: 보낸 사람이 거둔다(`CANCELLED`). 다른 사람이면 404, 이미 답했으면 409 `INVITATION_CLOSED`.

`GET /v1/team-invitations/me` → `{received: [초대], sent: [초대]}`: 나에게 온 기다리는 초대와 내가 팀장인 팀에 온 기다리는 합류 요청(최근 순), 내가 보낸 기다리는 초대 · 요청.

## 알림

| 종류 | 언제 · 누구에게 | 글 | `data` |
| --- | --- | --- | --- |
| `TEAM_INVITED` | 초대를 받음, 받은 사람에게 | "회원3님이 알파 팀에 초대했어요"(`subject`는 보낸 사람의 닉네임, 푸시 본문은 메시지) | `teamId`, `invitationId` |
| `TEAM_JOIN_REQUESTED` · `TEAM_ASSIGNED` · `TEAM_BELOW_MIN` | 다음 PR들 | | |

끄는 설정은 없다(늘). 누르면 `activityId`의 활동 상세를 열고 화면은 `data.invitationId`로 초대를 띄운다. V73이 네 종류를 알림 종류 check에 함께 더했다.

## 저장(V73)

새 표 넷과 알림 종류 check. 기존 표는 바꾸지 않는다(이전 서버는 이 표를 모른다).

* `activity_team_settings`: 활동마다 한 행(없으면 기본값), 설정 칸 규칙은 check로도 막는다. 활동을 지우면 함께.
* `teams`: `id`, `activity_id`(활동을 지우면 함께), `name`, `intro`, `leader_id`(계정 행이 지워지면 null), `origin`, `applied_at`, 시각. `(id, activity_id)` 유일(팀원 · 초대의 복합 외래 키).
* `team_members`: `(team_id, user_id)`, `activity_id`, `joined_at`. `(activity_id, user_id)` 유일이라 한 활동에 팀 하나가 DB로도 지켜진다(동시에 두 팀에 들면 하나만 남고 409 `ALREADY_IN_TEAM`).
* `team_invitations`: `kind`, `user_id`, `sender_id`, `message` · `reply`(300자), `status`, 시각. 같은 팀과 같은 사람 사이의 기다리는 것은 하나(부분 유일 색인).
* 쓰기는 활동 행을 key share로 잡고 팀 행을 잠근 뒤 한다(팀원 수 · 팀장을 보는 쓰기끼리 차례).
* 탈퇴한 사람은 팀원 목록 · 인원에서 빠진다. 행은 계정 행이 지워질 때 함께 지워진다.

## 계약에서 정한 것 · 기본값으로 둔 것

* D-38(정원은 사람 수), D-39(지원서는 팀장이 한 번 답함), D-45(팀장이 고른 트랙이 팀원 모두에게)를 기본안대로 따른다(뒤 두 개는 다음 PR).
* 정해 둔 것(계약에 없음): 팀 인원 한도 50명, 이름 30자, 팀을 받는 것은 앱에서 신청받는 활동만, 모집 마감 뒤에는 지원 전 팀을 새로 만들 수 없다, 혼자 남은 팀장이 나가면 해체, 차단당한 쪽에는 `NOT_CONNECTED`로 답한다.
