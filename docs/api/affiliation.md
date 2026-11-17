# 소속 인증과 활동 등록 API

2026-11-17(dearby-contracts 02 "조직"의 "소속" · "활동 등록" · "동아리", DECISIONS "회원은 자기가 소속된 최하위 조직에만 활동을 등록할 수 있음" · "동아리는 회원이 등록을 요청하고 Dearby 운영자가 확인해 만듦", [미정 D-16] 기본안 "기관 이메일 인증", [미정 D-19] 1년, [미정 D-49]). 규칙은 `domain/affiliation`, 서비스는 `AffiliationService`(contactverification · organization · program · participation · authority를 한 방향으로 부른다).

## 엔드포인트

| 메서드 · 경로 | 판정 | 요청 | 성공 응답 |
| --- | --- | --- | --- |
| GET /v1/affiliations/me | 로그인 | 없음 | 200 `{verified: [소속], clubs: [동아리 소속]}` |
| POST /v1/affiliations | 로그인 | `{organizationId, idToken}` | 200 소속(새로 또는 다시 인증) |
| DELETE /v1/affiliations/{id} | 로그인(내 것) | 없음 | 204 |
| GET /v1/programs/{id}/registration | 토큰 없이(프로그램을 볼 수 있으면) | 없음 | 200 `{organization, registeredAt}`, 없으면 204 |
| PUT /v1/programs/{id}/registration | 운영자 또는 `program.edit` + 그 조직의 소속 | `{organizationId}` | 200 같은 모양 |
| DELETE /v1/programs/{id}/registration | 같다(소속은 보지 않는다) | 없음 | 204 |
| GET /v1/organizations/{id}/registered-programs | 토큰 없이 | 없음 | 200 `{items: [프로그램], totalCount}` |
| POST /v1/club-requests | 로그인 | `{name, description?, officialUrl, parentOrganizationId?}` | 201 요청 |
| GET /v1/club-requests/me | 로그인 | 없음 | 200 `{items}` |
| GET /v1/club-requests?status= | 운영자 | 없음 | 200 `{items}`(최근 순, 500개까지) |
| PUT /v1/club-requests/{id}/decision | 운영자 | `{approved, organizationId?, reason?}` | 200 요청 |

## 소속(기관 이메일 인증)

**메일 발송 수단**: 서버에는 메일 서버 설정이 없다. 프로필 이메일 인증([이메일 인증 API](email-verification.md))과 같은 Firebase 이메일 링크 로그인을 쓴다: 클라이언트가 기관 주소로 Firebase 링크를 보내고, 링크를 연 뒤 받은 ID 토큰을 `idToken`으로 보낸다. 토큰 확인 · 같은 토큰 다시 쓰기 막기 · 하루 5번(프로필 이메일 인증과 함께 센다)은 그 문서와 같다(`ContactVerificationService.withVerifiedEmail`). 프로필의 이메일 연락처는 바꾸지 않는다.

```json
{"id": "f3c6…", "organization": {"id": "0d25…", "name": "컴퓨터공학과", "ancestorNames": ["테스트대학교"], "…": "조직 요약"},
 "emailDomain": "testuniv.ac.kr", "verifiedAt": "2026-11-17T02:09:03Z", "expiresAt": "2027-11-17T02:09:03Z", "expired": false}
```

* 조직은 확인된 **최하위 조직**(하위 조직이 없음)이어야 한다(400 `ORGANIZATION_NOT_LEAF`). 동아리는 이메일로 인증하지 않는다(400 `CLUB_USES_PARTICIPATION`, 아래 "동아리의 소속").
* 인증한 주소의 도메인이 그 조직이나 상위 조직의 홈페이지 도메인(`homepageDomain`)과 같거나 그 하위 도메인이어야 한다(`mail.testuniv.ac.kr`은 `testuniv.ac.kr`에 맞는다, 아니면 400 `EMAIL_DOMAIN_MISMATCH`). 그 조직과 상위 조직 어디에도 도메인이 없으면 409 `ORGANIZATION_HAS_NO_DOMAIN`(이메일로 확인할 수 없는 경우, D-16 미정).
* 학과처럼 아래 조직은 대학 주소로 인증한다: 서버는 그 주소가 그 대학의 것인지만 확인하고 학과는 본인이 고른 것이다.
* 회원과 조직마다 하나다. 같은 조직을 다시 인증하면 기한이 그때부터 1년 뒤로 바뀐다. 기한이 지나면 `expired: true`이고 소속이 아니다(활동 등록에 쓰지 못한다). 지우지는 않는다.
* 주소는 저장하지 않고 도메인만 둔다. 계정 · 조직을 지우면 함께 지워진다.
* 토큰 오류는 이메일 인증과 같다(400 `EMAIL_TOKEN_INVALID` · `EMAIL_TOKEN_ALREADY_USED`, 429, 503 `EMAIL_VERIFICATION_DISABLED`). 도메인이 맞지 않으면 토큰을 쓰지 않은 것으로 남는다.

## 동아리의 소속

`clubs`의 항목: `{"organization": 동아리 요약, "activity": 활동 요약(회차, "○○ 동아리 26기"), "selfRecorded": false}`.

* 동아리(`kind: CLUB`) 조직의 프로그램(조직이 연 프로그램이거나 그 동아리에 등록된 사용자 프로그램)에 참가 중이거나 수료한 기록마다 하나다. 참가는 [참가 기록 API](participation.md)의 "참가자", 수료는 `completion`.
* 앱 참여 신청이 승인된 기록이 아니면(수집한 활동의 본인 기록) `selfRecorded: true`("본인이 기록함"). 기한은 없고 기록이 지워지면 사라진다.

## 활동 등록

* 사용자가 연 프로그램(`organizationId: null`)만 등록한다(조직이 연 프로그램은 409 `ORGANIZATION_PROGRAM`). 프로그램 하나에 조직 하나, 다시 PUT하면 바꾼다.
* 조직은 최하위 조직(400 `ORGANIZATION_NOT_LEAF`)이고, 운영자가 아니면 부르는 사람이 지금 그 조직의 소속이어야 한다(403 `NOT_AFFILIATED`): 이메일로 인증하고 기한이 남은 소속. 동아리는 [미정 D-49] 그 동아리 프로그램의 참가자 · 수료자이거나, 그 동아리의 등록을 요청해 승인받은 회원(첫 활동)이다. 참가자 · 수료자에는 본인 기록(수집한 활동의 "참여했어요" · 단계 결과 · 수료 본인 기록)도 든다(2026-11-17 사용자 결정, 계약 DECISIONS "본인 기록 … 동아리 등록 자격(D-49 바꿈)에 인정" · 05 "지난 활동 추가". 그 전에는 호스트가 확정한 기록만이었다). 호스트의 확인을 기다리는 참여 확인 요청과 목록에 없는 활동의 개인 기록은 들지 않는다.
* 바꾸기 · 떼기는 그 프로그램의 활동에 참가 기록(지원함 · 찜 · 신청)이 생기기 전까지다(409 `REGISTRATION_LOCKED`, 계약 "공개 전까지만"을 이렇게 읽었다). 운영자는 언제든 뗀다(계약 "운영자가 등록을 해제").
* 호스트의 소속이 나중에 사라져도 등록은 남는다(계약).
* 조직 페이지의 "소속 회원이 연 활동"은 `GET /v1/organizations/{id}/registered-programs`다: 그 조직과 모든 하위 조직에 등록된 프로그램 가운데 공개 범위가 `PUBLIC`이고 열리는 것(숨김 · 연 사람 탈퇴 제외), 등록 순. 프로그램 응답 모양은 [프로그램 API](program.md)와 같다. 조직이 연 프로그램 목록(`GET /v1/organizations/{id}/programs`)은 그대로이고 여기에 섞지 않는다.

## 동아리 등록 요청

요청(응답 · 목록의 항목):

```json
{"id": "…", "name": "코딩 동아리", "description": null, "officialUrl": "https://…", "parentOrganizationId": "…",
 "status": "PENDING", "organizationId": null, "reason": null, "createdAt": "…", "decidedAt": null,
 "requester": {"id": "…", "handle": "doyun", "name": "도윤"}}
```

* `requester`(2026-11-17 더함): 요청한 회원. `id`는 계정 id, `handle` · `name`은 지금 프로필의 핸들 · 닉네임이다. 프로필이 없거나 탈퇴했으면 `handle` · `name`이 null이다. 모든 요청 응답(만들기 · 내 목록 · 운영자 목록 · 결정)에 같다.
* 이름(한 줄 100자), 소개(1000자, 선택), 공식 링크(홈페이지나 SNS, https 500자), 교내 동아리면 대학(`parentOrganizationId`, 없는 조직은 404). 어기면 400(`name` · `description` · `officialUrl`).
* 운영자 결정: `approved: true`면 동아리 조직(`kind: CLUB`, 상위는 요청의 대학, 확인됨)을 만들어 `organizationId`에 단다. 이미 등록된 동아리와 같으면 `organizationId`로 그 동아리(종류가 CLUB이어야 한다, 아니면 400)를 단다. `approved: false`면 `reason`(500자)을 남긴다. 이미 결정한 요청은 409 `CLUB_REQUEST_DECIDED`.
* 결정하면 요청한 회원에게 알림 `CLUB_REQUEST_RESULT`를 남긴다(2026-11-17, [알림 API](notification.md) "종류"). 글은 승인이면 "{이름} 등록 요청이 승인됐어요"(동아리 이름에 "동아리"가 흔히 들어 있어 겹치지 않게 뺐다)(시스템 알림 본문 "동아리에 첫 활동을 등록할 수 있어요"), 거절이면 "{이름} 등록 요청이 거절됐어요: {사유}"(사유가 없으면 ": {사유}" 없이, 시스템 알림 본문은 사유나 "자세한 것은 요청 목록에서 볼 수 있어요")다. `subject`는 요청한 동아리 이름, `activityId`는 null이다. `data`: `clubRequestId`, `result`(`APPROVED` · `REJECTED`), `organizationId`(승인일 때 단 동아리). 화면은 승인이면 그 동아리 조직 페이지를, 거절이면 내 요청 목록을 연다. 끄는 설정은 없다(늘 푸시).

## 저장(V67)

* `organization_affiliations`: `(user_id, organization_id)` 유일, `email_domain`, `verified_at`, `expires_at`. 계정 · 조직 cascade.
* `program_registrations`: 프로그램마다 한 행, 조직 · 프로그램 cascade, `registered_by`(set null).
* `club_requests`: 요청과 결정(`status` `PENDING` · `APPROVED` · `REJECTED`, `organization_id`, `reason`, `decided_by` · `decided_at`).
* V70: 알림 종류 check 제약(`notifications_type_check`)에 `CLUB_REQUEST_RESULT`를 더한다(값을 더하기만 한다).

## 계약과 다르게 정한 것 · 빈 곳

* 이메일로 확인할 수 없는 조직(도메인이 없는 조직, 개인 메일을 쓰는 곳)의 인증은 없다(D-16 미정).
* 기한이 지난 소속은 지우지 않고 `expired`로 둔다(다시 인증하면 이어진다). 기한이 다가올 때 알림은 없다.
* 동아리의 이름 · 소개 고치기 요청, 동아리 쪽 요청으로 내리기는 지금처럼 운영자가 조직 API로 한다(요청 흐름은 없다). 동아리 조직에 소개 · 공식 링크 칸이 없어 요청에만 남는다.
* 프로그램 응답에 등록한 조직을 싣지 않았다(따로 `GET /v1/programs/{id}/registration`). 화면은 등록된 프로그램에 "소속 회원이 연 활동"을 적는다.
* 원본 데이터에서 없어진 조직의 새 소속 · 등록 막기(D-18)는 조직에 그 상태가 없어 하지 않는다.
