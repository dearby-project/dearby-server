# 참가자 목록에서 공유 API

2026-11-17(dearby-contracts 02 "연락처 공유" · "참가자 목록에서 공유", 05-profile "명함 건네기", 01 `contactShareEnabled` · `ContactShare`). 같은 활동의 확정된 참가자끼리 보는 목록이다. 목록에 보이는 사람에게 명함을 건넨다. 건넨 기록은 [명함 건네기 API](card-exchange.md)의 기록과 같고 건넨 길(`source`)만 `PARTICIPANT_LIST`다. 규칙은 `domain/contactshare`, 서비스는 `ContactShareService`(activity · participation · card · profile · authority를 한 방향으로 부른다).

원칙(계약): 본인이 켠 사람만 보인다(기본은 꺼짐). 서로 켠 사람끼리만 본다([미정 D-7] 기본안). 호스트가 연락처 공유를 켠 활동에서만 쓴다. 활동이 끝난 뒤 30일이 지나면 닫는다([미정 D-9] 기본안).

## 엔드포인트

| 메서드 · 경로 | 판정 | 요청 | 성공 응답 |
| --- | --- | --- | --- |
| GET /v1/activities/{id}/contact-share | 토큰 없이(활동을 볼 수 있으면) | 없음 | 200 `{enabled, closesOn}` |
| PUT /v1/activities/{id}/contact-share | 운영자 또는 `activity.edit` | `{enabled}` | 200 `{enabled, closesOn}` |
| GET /v1/my-activities/{activityId}/contact-share | 로그인 | 없음 | 200 내 공유 상태 |
| PUT /v1/my-activities/{activityId}/contact-share | 로그인 | 없음 | 200 내 공유 상태(목록에 나 보이기 켬) |
| DELETE /v1/my-activities/{activityId}/contact-share | 로그인 | 없음 | 200 내 공유 상태(끔) |
| PATCH /v1/my-activities/{activityId}/contact-share | 로그인. 그 활동의 참가 기록이 있음 | `{asked: true}` | 200 내 공유 상태(물었다고 남김) |
| GET /v1/activities/{id}/contact-list | 로그인. 나도 켰거나 호스트(운영자, `participant.view`) | 없음 | 200 `{items: [목록 한 줄], totalCount}` |
| POST /v1/activities/{id}/card-gifts | 로그인. 나도 켰고 상대가 목록에 있음 | `{handle, cardId?}` | 200 그 상대의 목록 한 줄 |

## 호스트의 켜기

* `enabled`(계약 `contactShareEnabled`)는 활동 본문(`PUT /v1/activities/{id}`)에 넣지 않고 이 주소로만 바꾼다(그 칸을 모르는 관리 화면의 고치기가 끄지 않게). 설정하지 않은 활동은 꺼짐이다.
* 끄면 목록 · 켜기 · 건네기가 409 `CONTACT_SHARE_DISABLED`다. 참가자가 켠 기록은 남아 다시 켜면 그대로 보인다.
* `closesOn`: 이날부터 목록이 닫힌다(서울 날짜). 활동 기간의 끝과 구분 항목이 덮어쓴 기간의 끝 가운데 가장 늦은 날 + 31일(끝난 뒤 30일 동안 열림). 끝을 모르면 null이고 닫지 않는다. 닫히면 목록 · 켜기 · 건네기가 409 `CONTACT_LIST_CLOSED`다. 끄기는 언제나 된다.

## 내 공유 상태

```json
{"enabled": true, "participant": true, "shown": true, "closesOn": "2027-04-10", "closed": false, "asked": true}
```

| 칸 | 뜻 |
| --- | --- |
| `enabled` | 호스트가 켰는지 |
| `participant` | 내가 확정된 참가자인지. 앱에서 신청받는 활동은 승인(`APPROVED`), 바깥 신청 활동은 본인 기록의 참가자([참가 기록 API](participation.md) "참가자") |
| `shown` | 목록에 나 보이기를 켰는지 |
| `closed` | 목록이 닫혔는지 |
| `asked` | "처음 들어가면 묻기"를 이미 물었는지(2026-11-17 더함, 아래) |

* 켜기(PUT)는 확정된 참가자만이다(409 `NOT_PARTICIPANT`). 이미 켰으면 그대로다. 화면은 켜기 전에 "이미 상대가 받아 간 명함은 거둘 수 있지만 사본이 남을 수 있어요"를 알린다(계약 "켤 때 이 사실을 알립니다").
* 끄기(DELETE)는 그 즉시 목록에서 사라진다. 이미 건넨 명함은 그대로다(거두기는 `DELETE /v1/given-cards/{id}`).
* 신청을 취소하면(`DELETE /v1/my-activities/{activityId}`, 참가 기록을 지움) 켠 기록도 함께 지워진다. 거절 · 내보내기로 참가자가 아니게 되면 켠 기록은 남지만 목록에서 빠진다(다시 승인되면 다시 보인다).

### 처음 들어가면 묻기

화면은 활동에 처음 들어간 확정된 참가자에게 "참가자 목록에 나를 보일까요?"를 한 번 묻는다. 물었는지를 기기가 아니라 서버에 남겨 기기를 바꾸거나 웹 · 앱을 오가도 다시 묻지 않는다.

* 물을지: `enabled`이고 `participant`이고 `closed`가 아니고 `shown`도 `asked`도 아니면 묻는다. 이 판단은 화면이 한다.
* 켜기(PUT) · 끄기(DELETE)는 답한 것이라 `asked`를 함께 남긴다. "나중에"처럼 켜지도 끄지도 않고 닫으면 `PATCH …/contact-share` `{"asked": true}`로 남긴다.
* `PATCH`는 그 활동의 참가 기록(내 활동에 담음)이 있어야 한다(없으면 404 `MY_ACTIVITY_NOT_FOUND`, 내 활동의 한 건 조회와 같다). 호스트가 켰는지 · 목록이 닫혔는지 · 확정된 참가자인지는 보지 않는다. 이미 남겼으면 그대로 200이다. `asked`가 빠졌거나 `false`면 400이다(되돌리는 화면이 없다. 필요하면 `false`를 받게 넓혀도 기존 요청은 그대로다).
* 참가 기록을 지우면(신청 취소 · 빼기 · 탈퇴 파기) 물은 기록도 지워진다. 다시 담으면 다시 묻는다. 거절 · 탈락으로 참가자가 아니게 돼도 물은 기록은 남는다.
* 주소를 `PATCH`로 둔 까닭: 내 공유 상태의 칸 하나를 바꾸는 것이라 알림 읽음(`PATCH /v1/notifications/{id}` `{read: true}`)과 같은 꼴로 두었다. `PUT`의 본문에 넣으면 본문 없는 `PUT`(켜기)과 뜻이 섞인다.

## 목록

```json
{"items": [{"handle": "user_4", "name": "넷", "imageUrl": null, "selfRecorded": false,
            "givenCardId": "8a99…", "receivedCardId": null,
            "bio": "iOS를 만들어요", "employmentStatus": "EMPLOYED",
            "currentJobs": [{"organization": {…}, "job": {…}, "rank": null}], "desiredJobs": [], "jobSeeking": false,
            "givenCardName": "업무용"}], "totalCount": 1}
```

| 칸 | 뜻 |
| --- | --- |
| `handle` · `name` · `imageUrl` | 늘 보이는 것(핸들, 닉네임, 사진). 명함의 항목은 싣지 않는다(계약 "누가 어떤 명함을 냈는지는 나오지 않습니다") |
| `selfRecorded` | 바깥 신청 활동이라 참가가 본인 기록이다(D-24 기본안 "검증되지 않았음을 알림") |
| `givenCardId` | 내가 그 사람에게 지금 건넨 기록 id(거뒀거나 없으면 null). 있으면 "건넨 명함 · 바꾸기 · 거두기"(`PATCH` · `DELETE /v1/given-cards/{id}`) |
| `receivedCardId` | 그 사람에게서 받은 기록 id. 있으면 받은 명함(`GET /v1/received-cards/{id}`)으로 간다 |
| `bio` · `employmentStatus` · `currentJobs` · `desiredJobs` · `jobSeeking` | 그 사람의 공개 프로필 요약(2026-11-17 더함). [프로필 API](profile.md) "공개용 프로필"의 같은 이름 칸과 같은 값 · 모양이다: 주인이 공개로 켰을 때만 실리고 아니면 null · 빈 배열 · `false`. 직무 · 직급 이름은 `Accept-Language`로 고른다. 명함으로 건넨 항목은 그 사람의 명함을 받았어도 싣지 않는다(위 "늘 보이는 것"과 같은 까닭) |
| `givenCardName` | 내가 그 사람에게 지금 건넨 내 명함의 이름(2026-11-17 더함). 명함 이름은 본인만 보는 것이고 이 값도 건넨 사람인 나에게만 간다. `givenCardId`가 null이면 null |

* 줄마다 프로필을 따로 부르지 않아도 된다: 직업 · 소개는 위 칸으로, 건넨 명함의 이름은 `givenCardName`으로 그린다(`GET /v1/profiles/{handle}` · `GET /v1/given-cards`를 줄마다 부르지 않는다). 소셜 링크 · 링크 · 연락처 같은 나머지 공개 항목은 싣지 않는다. 줄을 누르면 지금처럼 프로필(`GET /v1/profiles/{handle}`)을 연다.
* `POST …/card-gifts`의 응답(그 상대의 목록 한 줄)도 같은 모양이다.
* 목록에 나 보이기를 켰고 지금 확정된 참가자인 사람만, 켠 순이다. 나는 빠진다. 탈퇴한 사람은 빠진다. 쪽은 없다.
* 나와 어느 쪽으로든 차단한 사이인 사람과 나를 프로필로 신고한 사람은 빠진다(V72, 계약 "신고 · 차단한 상대에게는 내 카드가 보이지 않습니다", [회원 차단 API](block.md)). 그 사람에게 건네기는 404 `CONTACT_NOT_IN_LIST`다. 호스트가 볼 때도 같다.
* 나도 켜야 본다(409 `CONTACT_SHARE_OFF`). 호스트(운영자, 그 활동의 `participant.view`)는 켜지 않아도 본다(계약 "공개 대상은 같은 활동의 확정된 게스트와 호스트"). 그 밖의 사람은 409 `CONTACT_SHARE_OFF`다.

## 목록에서 명함 건네기

`POST /v1/activities/{id}/card-gifts` `{"handle": "user_4", "cardId": "…"}`

* 나와 상대가 모두 목록에 보여야 한다. 상대가 목록에 없거나(끔, 참가자 아님, 없는 핸들, 나 자신) 404 `CONTACT_NOT_IN_LIST`, 내가 켜지 않았으면 409 `CONTACT_SHARE_OFF`.
* `cardId`를 빼면 먼저 골라 둘 명함이다(이 활동에서 마지막으로 건넨 명함 → 마지막으로 건넨 명함 → 기본 명함, [명함 건네기 API](card-exchange.md) "먼저 골라 둘 명함").
* 건넨 적이 없거나 거뒀던 상대면 건넨다: `source` `PARTICIPANT_LIST`, 활동은 이 활동이다. 처음 건넬 때 받은 사람의 만난 시각은 지금, 만난 활동은 이 활동이다(뒤의 교환이 덮지 않는 것은 QR과 같다). 받은 사람에게 알림 `CARD_EXCHANGED`(`data.kind: GIVEN`, "○○님이 명함을 줬어요")을 남긴다.
* 이미 건넨 상태면 `cardId`가 있을 때만 그 명함으로 바꾸고(알림 없음) 없으면 그대로다.
* 횟수 제한은 나도 명함 주기와 같은 창이다(429 `CARD_EXCHANGE_RATE_LIMITED`). 없는 명함 404 `CARD_NOT_FOUND`, 남의 명함 403.
* 받은 사람은 지금처럼 받은 명함의 페이지에서 "나도 명함 주기"(`PUT /v1/received-cards/{id}/given-card`)로 돌려줄 수 있다. 그 기록의 `source`는 지금 규칙대로 `QR`이다.

## 저장(V65 · V68)

* `activity_contact_share_settings`: 활동마다 `enabled`(행이 없으면 꺼짐), 바꾼 사람 · 시각. 활동을 지우면 함께.
* `activity_contact_shares`: `(user_id, activity_id)` 켠 사람. 참가 기록(`activity_participations`)을 외래 키로 가리켜 참가 기록을 지우면 함께 지워진다.
* `activity_contact_share_asks`(V68): `(user_id, activity_id)` "처음 들어가면 묻기"를 물은 사람과 시각. 참가 기록을 외래 키로 가리켜 함께 지워진다. 새 표만 더해 이전 서버도 그대로 뜬다(그 서버는 `asked`를 모른다).
* 건넨 기록은 `card_grants` 그대로다(`source`의 check에 `PARTICIPANT_LIST`가 V52부터 있다).

## 계약과 다르게 정한 것 · 빈 곳

* 계약 원칙 2 "연락처 카드에서 이 활동에 보여 줄 항목을 고릅니다": 켜는 것만으로 명함이 모두에게 나가지 않고, 목록에서 상대마다 명함을 골라 건넨다(QR과 같은 "내 명함은 내가 고를 때만 나갑니다"). 목록 자체에는 늘 보이는 것만 나온다.
* 호스트는 목록을 보기만 한다. 호스트에게는 참가 기록이 없어 목록에 보이거나 목록에서 건넬 수 없다(호스트도 참가자처럼 명함을 건네려면 QR을 쓴다).
* 프로그램은 프로그램 전체가 한 단위다(일정마다 따로 켜지 않는다). 계약 그대로다.
* 기기 연락처 앱에 저장은 출시 뒤다.
