# 신고 API

2026-11-09 사용자 결정: "사칭 핸들은 어쩔 수 없어. 단 신고할 수 있게 하자." 사칭하는 핸들을 미리 막을 수는 없으니 신고를 받는다. 같은 날 사용자 결정으로 신고 주소는 `/v1/reports/{도메인}` 하나로 통일하고, 대상 식별자·사유·자세한 내용은 클라이언트가 폼으로 받아 본문으로 보낸다.

신고는 user·profile과 따로 둔 도메인이다(`domain/report`, `application/report`, adaptor의 저장소·컨트롤러). report가 user·profile을 한 방향으로 참조하고 user·profile은 report를 모른다.

1단계(fixabley/dearby-server#19)는 프로필 신고, 관리자의 목록과 처리 표시까지다. 처리 표시는 기록일 뿐이라 프로필·핸들을 바꾸지 않는다. 프로필 숨기기·핸들 회수 같은 조치와 신고 알림은 다음 단계다.

## 공통

* 기본 경로·JSON 이름·오류 본문은 [로그인 API](auth.md) "공통"과 같다.
* `{도메인}`은 무엇을 신고하는지를 다른 주소처럼 복수형 자원 이름으로 쓴다. 지금은 `profiles`와 `team-invitations`(2026-11-17, 아래 "팀 초대")다. 모르는 도메인(`PROFILES`·`profile` 포함)은 400이고 인가보다 먼저 확인한다.
* 열거 값(`reason`·`status`)은 대문자 이름 그대로 쓴다([프로젝트 API](project.md)와 같다). 소문자는 받지 않는다.
* 신고하기는 로그인 사용자(USER), 목록과 처리 표시는 관리자(ADMIN)만 한다. 토큰이 없으면 401이고 `WWW-Authenticate: Bearer` 헤더가 붙는다. 역할이 없는 토큰이면 403이다. 관리자 지정은 [조직 API](organization.md) "공통"과 같다.
* 본문은 인가보다 먼저 읽으므로 읽을 수 없는 본문(빠진 칸, 모르는 열거 값 포함)은 토큰이 없어도 400이다. 읽을 수 있는 본문이어야 401·403이 나온다.

## 엔드포인트

| 메서드·경로 | 인가 | 요청 | 성공 응답 |
| --- | --- | --- | --- |
| POST /v1/reports/{도메인} | USER | 대상 식별자와 `reason`·`detail?` | 201 `{id, createdAt}` |
| GET /v1/reports/{도메인}?status=&page=&size= | ADMIN | 없음 | 200 `{items: [신고], totalCount}` |
| PATCH /v1/reports/{도메인}/{reportId} | ADMIN | `{status}` | 200 신고 |

## 도메인

| `{도메인}` | 대상 | 본문의 대상 식별자 | 대상 id(`targetId`) | 표시 이름(`targetDisplayName`) |
| --- | --- | --- | --- | --- |
| `profiles` | 프로필 | `handle` | 그 사용자 id | 신고할 때 찾은 프로필의 지금 핸들 |
| `team-invitations` | 팀 초대 · 합류 요청의 메시지 | `invitationId` | 그 초대 id | `{보낸 사람의 지금 핸들} · {팀 이름}`(100자에서 자름) |

도메인마다 대상을 찾는 방법이 달라 서버는 도메인마다 대상 찾기 구현(`ReportTargetResolver`)을 하나씩 두고 `ReportTargetResolvers`가 도메인으로 고른다. 구현이 빠지거나 겹치면 서버가 뜨지 않는다. 도메인을 더할 때 바꿀 곳은 `ReportDomain`의 주석에 있다.

## 신고하기: POST /v1/reports/profiles

```json
{"handle": "harin_j", "reason": "IMPERSONATION", "detail": "제 이름과 사진을 쓰고 있어요"}
```

| `reason` | 뜻 |
| --- | --- |
| `IMPERSONATION` | 사칭 |
| `SPAM` | 스팸 |
| `INAPPROPRIATE` | 부적절한 내용 |
| `OTHER` | 기타(`detail` 필수) |

* `handle`은 꼭 넣는다. 빠졌거나 비면 400이다. 대상은 [프로필 API](profile.md)의 다른 사람 프로필 찾기와 같은 규칙으로 찾는다. 대소문자를 가리지 않고 지금 그 핸들을 쓰는 프로필을 신고한다. 그 핸들의 프로필이 없으면(바꾸기 전의 옛 핸들 포함) 404 `PROFILE_NOT_FOUND`다.
* `reason`은 꼭 넣는다. 빠졌거나 위 넷이 아니면 400이다(읽을 수 없는 본문).
* `detail`은 선택이다. 앞뒤 공백을 지우고 500자까지 받으며 비우면 null이다. 글자 수는 유니코드 문자 단위다(프로필 항목과 같다). 줄바꿈·탭은 받고 그 밖의 제어 문자는 400이다.
* `reason`이 `OTHER`(기타)면 `detail`을 꼭 넣는다(2026-11-09 사용자 결정, #31). 빠졌거나 공백뿐이면 400이다.
* 자기 자신은 신고할 수 없다(400).
* 신고에는 대상 id(사용자 id)와 신고 시점의 표시 이름(찾은 프로필의 핸들)을 남긴다. 대상이 그 뒤에 핸들을 바꿔도 남긴 이름은 그대로다.
* 같은 대상에 대한 내 신고가 아직 처리 전이면 409 `REPORT_ALREADY_PENDING`이다. 동시에 두 번 보내도 하나만 남는다(DB 유일 인덱스). 관리자가 처리하거나 기각한 뒤에는 다시 신고할 수 있다.
* 신고한 사람이 자기 신고를 보거나 취소하는 경로는 없다.

성공하면 201과 신고 id·접수 시각을 준다.

```json
{"id": "28d0ad59-02cd-42bc-bb7c-3c38ce4df93c", "createdAt": "2026-11-09T11:05:54.904809+09:00"}
```

## 신고하기: POST /v1/reports/team-invitations

2026-11-17. 계약 02 "활동 안에서 팀 꾸리기": "초대 메시지는 신고할 수 있습니다." 팀 초대(팀장이 회원에게)와 합류 요청(참가자가 팀에)에 딸린 메시지를 신고한다([팀 API](team.md) "초대와 합류 요청").

```json
{"invitationId": "bdeb…", "reason": "SPAM", "detail": "광고예요"}
```

* `invitationId`는 받은 초대 · 요청의 `id`(`GET /v1/team-invitations/me`의 `received[].id`, 알림의 `data.invitationId`)다. 빠지면 400.
* 받은 쪽만 신고한다: 초대는 받은 사람(`user`), 합류 요청은 지금 그 팀의 팀장. 그 밖(보낸 사람, 다른 회원)과 없는 초대는 404 `INVITATION_NOT_FOUND`다. 답했거나 거둔 초대도 행이 있으면 된다(팀이 해체되면 초대도 지워져 404).
* 메시지가 없는 초대는 400(신고할 글이 없다. 보낸 사람은 프로필로 신고한다). 답 메시지(`reply`)는 신고 대상이 아니다.
* `reason` · `detail`, 같은 대상의 처리 전 신고(409 `REPORT_ALREADY_PENDING`), 응답은 프로필 신고와 같다.
* 운영자는 `GET /v1/reports/team-invitations`로 본다. 신고에는 신고 시점의 메시지 사본이 `targetContent`로 남는다(아래 "신고"). 대상의 주인은 보낸 사람이다(자기 신고 400은 생기지 않는다).
* 신고해도 초대는 그대로다. 차단은 따로 한다([회원 차단 API](block.md)). 참가자 목록 · 팀 찾기의 "나를 신고한 사람 숨기기"는 프로필 신고만 센다.

## 관리자

### 신고

목록과 처리 표시가 주는 신고 하나다. 도메인은 주소에 있으니 싣지 않는다.

```json
{"id": "28d0ad59-02cd-42bc-bb7c-3c38ce4df93c", "targetId": "0b7e…", "targetDisplayName": "harin_j", "reporterId": "6f1c…", "reason": "IMPERSONATION", "detail": "제 이름과 사진을 쓰고 있어요", "status": "PENDING", "createdAt": "2026-11-09T11:05:54.904809+09:00", "reviewerId": null, "reviewedAt": null}
```

| 칸 | 뜻 |
| --- | --- |
| `targetId` | 대상 id(`profiles`는 사용자 id). 대상이 탈퇴해도 남는다 |
| `targetContent` | 신고 시점에 신고한 글의 사본(`team-invitations`는 그 메시지, 300자). `profiles`는 null. 2026-11-17 더함(V76) |
| `targetDisplayName` | 신고 시점의 표시 이름(`profiles`는 핸들). 지금 핸들과 다를 수 있고 그 핸들을 지금은 다른 사람이 쓸 수도 있으니 사람은 `targetId`로 가린다 |
| `reporterId` | 신고한 사용자. 그 사용자 행이 지워지면 null |
| `reason`·`detail` | 사유와 내용(비었으면 null) |
| `status` | `PENDING`(처리 전)·`RESOLVED`(처리함)·`DISMISSED`(기각) |
| `createdAt` | 접수 시각 |
| `reviewerId`·`reviewedAt` | 마지막으로 처리(처리함·기각)한 관리자와 시각. 다른 상태로 고치면 고친 관리자와 시각으로 바뀐다. 처리 전이면 둘 다 null이고, 처리한 관리자의 사용자 행이 지워지면 `reviewerId`만 null |

### 목록: GET /v1/reports/{도메인}?status=&page=&size=

* 그 도메인의 신고만 준다. 최신순이다. 접수 시각 내림차순이고 같으면 id 내림차순이라 쪽을 넘겨도 겹치거나 빠지지 않는다.
* `status`로 거른다. 빼면 모든 상태다. 모르는 값(소문자 포함)은 400이다.
* `page`·`size`는 [조직 API](organization.md)의 목록과 같다. `page`는 0부터(기본 0), `size`는 1~100(기본 20)이다. 범위 밖이거나 숫자가 아니면 400이고, 마지막 쪽을 넘긴 `page`는 빈 `items`다.
* `totalCount`는 그 도메인에서 같은 `status` 조건의 전체 신고 수다(쪽과 관계없다).

### 처리 표시: PATCH /v1/reports/{도메인}/{reportId}

```json
{"status": "RESOLVED"}
```

* 신고를 `RESOLVED`(처리함)나 `DISMISSED`(기각)로 표시한다. 처리한 관리자는 토큰의 사용자이고 시각은 지금이다. 200과 그 신고를 준다.
* 2026-11-09 사용자 결정(#31): 처리한 신고도 다른 상태로 고칠 수 있다(`RESOLVED`와 `DISMISSED` 사이). 처리한 관리자와 시각은 고친 관리자와 지금으로 바뀐다.
* 이미 그 상태인 신고에 같은 상태를 보내면 아무것도 바꾸지 않고 200과 그 신고를 준다. 처리한 관리자와 시각도 그대로다.
* `PENDING`을 보내면 400이고(처리 전으로 되돌리지 않는다) 모르는 값도 400이다(읽을 수 없는 본문).
* 두 관리자가 동시에 고치면 차례로 보낸 것과 같다. 둘 다 200이다.
    * 같은 상태를 보냈으면 먼저 적용된 관리자와 시각이 남고, 나중 요청은 바꾸지 않고 그 신고를 받는다.
    * 다른 상태를 보냈으면 나중에 적용된 쪽이 남는다. 먼저 적용된 쪽의 응답은 덮어쓰이기 전의 신고라서, 다른 관리자가 고친 것을 모르고 지나칠 수 있다. 막으려면 고치기 전 상태를 함께 보내 다르면 거절하는 방식이 필요하고 지금은 두지 않는다.
* 그 도메인에 없는 신고는 404, `{reportId}`가 UUID 모양이 아니면 400이다.

## 보관과 계정 삭제

* 신고 기록은 만든 날부터 2년 보관한다(2026-11-09 사용자 결정, #22). 하루 한 번 작업이 만든 지 2년 지난 신고를 지운다([로그인 API](auth.md) "보관과 파기").
* 신고한 사람이나 대상이 탈퇴해도 신고 행은 남는다.

| 누가 탈퇴 | 신고 | 이유 |
| --- | --- | --- |
| 대상 | 그대로 남는다(`target_id`에 외래 키가 없다) | `target_id`는 여러 도메인의 행을 가리켜 외래 키를 둘 수 없다. 신고 기록은 2년 보관이라 지우지 않고, 관리자 화면에는 신고 시점의 표시 이름으로 보인다 |
| 신고한 사람 | 행은 남고 사용자 행이 실제로 지워지면 `reporterId`만 null이 된다(on delete set null) | 처리할 대상과 신고 기록은 남아야 한다. 신고 내용(`detail`)도 그대로 남는다 |
| 처리한 관리자 | 행은 남고 `reviewerId`만 null이 된다(on delete set null) | 어떤 신고를 언제 처리했는지는 남아야 한다 |

* 탈퇴해도 사용자 행이 2년 남으므로(#22) `reporterId`·`reviewerId`는 그때까지 그대로이고, 계정 행이 지워질 때 null이 된다.
* 신고한 사람의 행이 지워져 `reporterId`가 null이 된 처리 전 신고는 같은 대상에 여럿 있어도 된다(유일 인덱스는 null을 서로 다른 값으로 본다).
* 대상이 탈퇴한 신고도 관리자가 처리할 수 있다. 탈퇴한 대상의 핸들로 새로 신고하면 프로필이 없어 404다.
* 탈퇴한 뒤에도 access token은 1분 동안 남는다. 사용자 행이 남아 있어 그 토큰으로 한 신고·처리 표시는 받는다.

## 오류

| 상태 | code | 언제 |
| --- | --- | --- |
| 400 | | 모르는 도메인, 읽을 수 없는 본문(빠진 `reason`·`status`, 모르는 열거 값 포함), 대상 식별자(`handle`) 없음, 신고 내용 규칙 위반(`OTHER`인데 `detail` 없음 포함), 자기 자신 신고, 처리 상태로 `PENDING`, 모르는 `status` 거르기 값, 범위 밖 `page`·`size`, UUID가 아닌 `{reportId}` |
| 401 | | 토큰 없음·잘못됨·만료, 지워진 계정의 토큰으로 신고·다른 상태로 처리 표시 |
| 403 | | 역할이 없는 토큰(신고하기는 USER, 목록·처리 표시는 ADMIN) |
| 404 | `PROFILE_NOT_FOUND` | `profiles`: 그 핸들의 프로필이 없음 |
| 404 | | 그 도메인에 없는 신고(처리 표시) |
| 409 | `REPORT_ALREADY_PENDING` | 같은 대상에 대한 내 신고가 아직 처리 전 |

## 저장

`reports`(V6). report가 쓴다.

| 칸 | 내용 |
| --- | --- |
| `id` | 기본 키 |
| `report_domain` | 신고 도메인 이름(`PROFILE`, check) |
| `target_id` | 대상 id(`PROFILE`은 사용자 id). 외래 키가 없다 |
| `target_display_name` | 신고 시점의 표시 이름(100자, `PROFILE`은 핸들) |
| `reporter_id` | 신고한 사용자(`users` 참조, on delete set null) |
| `reason`·`status` | 열거 값 이름(check) |
| `detail` | 신고 내용(500자) |
| `created_at` | 접수 시각 |
| `reviewer_id`·`reviewed_at` | 처리한 관리자(`users` 참조, on delete set null)와 시각 |

* `status`가 `PENDING`이면 `reviewed_at`이 비고 아니면 채워진다(check).
* 처리 표시는 그 신고 행을 잠가(select for update) 불러온 뒤 고쳐 쓴다. 두 관리자가 동시에 고쳐도 차례로 쓰는 까닭이다. 이미 그 상태라 바뀌는 것이 없으면 쓰지 않는다.
* 처리 전 신고의 중복은 부분 유일 인덱스 `reports_pending_key`(`reporter_id, report_domain, target_id`, 조건 `status = 'PENDING'`)가 막고, 저장소가 그 위반을 409 `REPORT_ALREADY_PENDING`으로 바꾼다.
* 사용자 행을 지울 때 외래 키 동작이 찾는 `reporter_id`에 인덱스를 둔다.
