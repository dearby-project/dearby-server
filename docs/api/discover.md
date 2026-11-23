# 발견 API

발견 탭과 홈의 "지금 모집 중"에 쓰는 API다. 기준은 dearby-contracts `product/02-states-policies.md`의 "발견"(한 줄의 단위, 열리면 알림)과 "홈의 오늘과 내 활동"의 "지금 모집 중"이다.

- 계약의 시리즈가 서버의 프로그램이고 회차가 활동이다. 서버의 활동은 모두 프로그램에 딸려 있으므로 발견의 한 줄은 늘 프로그램 하나다(한 번만 여는 활동도 활동이 하나인 프로그램이다).
- 공개 범위는 프로그램에 있다([프로그램 API](program.md) "공개 범위와 숨김"). 이 문서의 "공개"는 발견에 나오는 프로그램(`PUBLIC`이고 숨기지 않았고 여는 쪽이 살아 있다)의 활동이다. 링크 전용(`LINK_ONLY`)은 목록 · 분야 · 조직 · 검색 어디에도 나오지 않는다.
- 모집 상태(`OPEN` · `UPCOMING` · `CLOSED`)는 [활동 API](activity.md) "모집 상태" 그대로다. 개설자가 모집을 닫은 활동은 모집 중도 모집 예정도 아니다.
- 맞춤 대기열(`GET /v1/discover/queue`)과 그 반응 신호는 [맞춤 대기열 API](recommendation.md)에 있다.

## 공통

- 기본 경로 · JSON 이름 · 오류 본문은 [로그인 API](auth.md) "공통"과 같다.
- 목록 · 분야 · 조직 · 검색은 토큰 없이 부른다(`@PermitAll`). 발견 목록은 토큰이 있으면 줄마다 내가 "열리면 알림"을 걸었는지를 함께 준다.
- "열리면 알림" 걸기 · 풀기 · 보기는 로그인이 필요하다.

## 엔드포인트

| 메서드와 경로 | 인가 | 응답 |
| --- | --- | --- |
| GET /v1/discover/activities?recruitmentStatus=&fieldId=&size=&cursor=(&near=&nearOrganizationId=&radiusKm=&region=&online=&sort=) | 없음 | 200 `{items: [줄], nextCursor, totalCount}` |
| GET /v1/fields?recruiting=true | 없음 | 200 `{items: [분야], totalCount}` |
| GET /v1/discover/organizations?fieldId=&page=&size= | 없음 | 200 `{items: [조직], totalCount}` |
| GET /v1/activities?q= · GET /v1/programs?q= · GET /v1/organizations?q= | 없음 | 이름 검색(아래 "검색") |
| GET /v1/recruitment-alerts/{activityId} | 로그인 | 200 `{activityId, alerted}` |
| PUT /v1/recruitment-alerts/{activityId} | 로그인 | 200 `{activityId, alerted: true}` |
| DELETE /v1/recruitment-alerts/{activityId} | 로그인 | 204 |
| GET /v1/activities/{activityId}/recruitment-alerts | 운영자 또는 `activity.edit` | 200 `{count}` |

## 발견 목록

`GET /v1/discover/activities`

공개 프로그램마다 한 줄이고, 줄에는 대표 회차가 실린다.

- 대표 회차: 그 프로그램의 모집 중인 활동 가운데 마감이 가장 가까운 것. 모집 중인 활동이 없으면 모집 예정인 활동 가운데 시작이 가장 가까운 것. 그것도 없으면 **가장 최근 기수**(2026-11-24): 지난 활동 가운데 기준일(활동 기간의 끝 → 시작 → 모집 마감 → 모집 시작, `RecruitmentConditions.referenceDate`)이 가장 늦은 것, 기준일을 모르는 활동은 뒤, 같으면 활동 id 순. 맞춤 대기열의 대표 활동 고르기([맞춤 대기열 API](recommendation.md) "시리즈로 묶기" 3)와 같은 순서다.
- **지난 시리즈도 나온다**(2026-11-24, 계약 "지난 시리즈도 보입니다"): 모집 중 · 모집 예정인 활동이 없는 프로그램은 가장 최근 기수가 대표인 줄로 목록 맨 뒤에 나오고, 그 줄의 `recruitmentStatus`는 `CLOSED`다. 그 전에는 나오지 않았다.
- 후보 활동의 범위는 공개 목록과 같다([활동 API](activity.md) "모집 상태": 모집 중 · 모집 예정 · 기준일이 지난 3년 안이거나 날짜가 없는 지난 활동, `RecruitmentConditions.listed`). 그래서 3년보다 오래된 활동만 있는 프로그램과 활동이 하나도 없는 프로그램은 나오지 않는다(검색과 조직 화면에서는 찾을 수 있다).
- 순서: 모집 중인 줄을 마감이 가까운 순으로, 이어서 모집 예정인 줄을 시작이 가까운 순으로, 이어서 지난 시리즈의 줄을 대표(가장 최근 기수)의 기준일이 늦은 순(최근 것이 앞, 기준일을 모르면 끝)으로. 시각을 모르는 마감은 그날 23:59, 시작은 00:00으로 견준다. 같으면 활동 id 순이다.
- 한 프로그램은 한 줄뿐이다: 모집 중인 활동이 있는 프로그램은 모집 예정 · 지난 묶음에, 모집 예정인 활동이 있는 프로그램은 지난 묶음에 다시 나오지 않는다.

| 쿼리 | 뜻 |
| --- | --- |
| `recruitmentStatus` | `OPEN`(모집 중인 줄만) · `UPCOMING`(모집 예정인 줄만) · `CLOSED`(지난 시리즈의 줄만, 2026-11-24). 빼면 셋을 이어서 준다. 세 값으로 따로 받은 `totalCount`의 합이 빼고 받은 `totalCount`다 |
| `fieldId` | 분야(태그 id). 그 태그를 붙인 프로그램만. 없는 태그면 빈 목록이다 |
| `size` | 1~100(기본 20). 범위 밖이면 400 |
| `cursor` | 앞 쪽 응답의 `nextCursor`. 빼면 처음부터. 읽을 수 없는 값이면 400 |
| `near` · `nearOrganizationId` · `radiusKm` · `region` · `online` · `sort` | 위치 거르기 · 거리 순(2026-11-23 지역 색인). 공개 목록과 같은 규칙이다([지역 · 분야 API](region-field.md) "지역 색인"). 대표 회차는 조건에 맞는 회차 가운데서 고른다(그래서 지역 조건이 있으면 그 지역의 가장 최근 기수가 대표일 수 있다). 지역 색인 조건(`region` · `online=true`)이 있으면 좌표 · 반경 · 거리 순은 버린다(2026-11-24, [지역 · 분야 API](region-field.md) "조건이 겹칠 때": 400 없이 지역 조건만 준 것과 같은 응답). `sort=distance`면 모집 중 · 모집 예정인 줄을 한데 묶어 대표 회차의 거리 순으로 먼저 내고, **그 뒤에** 지난 시리즈의 줄을 거리 순으로 낸다(2026-11-24 고침: 순서 칸 (지난 시리즈인지, 거리, 묶음, 정렬 값, id)). 그래서 거리 순에서도 지난 줄이 한 번 나오면 그 뒤는 모두 지난 줄이다. 거리가 같으면 모집 중 → 모집 예정 순이다. 그 커서는 거리 순으로만 이어 받는다(섞으면 400) |

```json
{
  "items": [
    {
      "id": "248f…", "programId": "a61e…", "name": "개발 부트캠프 14기",
      "recruitment": {"from": {"date": "2026-11-14", "time": null}, "to": {"date": "2026-11-19", "time": null}},
      "period": {"from": null, "to": null},
      "place": null, "trackGroups": [],
      "recruitmentStatus": "OPEN",
      "program": {"id": "a61e…", "name": "개발 부트캠프", "activityCounts": {"open": 2, "upcoming": 1, "closed": 1}, "…": "…"},
      "joinMode": "EXTERNAL", "capacity": null, "closedAt": null,
      "recruitmentAlert": false
    }
  ],
  "nextCursor": "MHwyMDI2LTEx…",
  "totalCount": 5
}
```

- 줄의 칸은 공개 목록(`GET /v1/activities`)의 항목과 같고([활동 API](activity.md) "GET /v1/activities(공개 목록)") `recruitmentAlert` 하나를 더했다. 공개 목록을 받아 화면에서 묶던 클라이언트는 같은 타입으로 읽는다.
- `program`은 그 프로그램의 요약이다(이름, 여는 쪽 `host`, 태그, `activityCounts`). 시리즈 이름은 `program.name`, 대표 회차 이름은 `name`, 모집 중 · 모집 예정인 회차의 수는 `program.activityCounts`다.
- 지난 시리즈의 줄(`recruitmentStatus: "CLOSED"`): 화면은 "지난 기수"를 표시하고 D-n 대신 대표(가장 최근 기수)의 이름 `name`과 때(`period`, 없으면 `recruitment`)를 보인다. 단추는 시리즈 팔로우(`programId`, [팔로우 API](follow.md))다. `recruitment` · `period`의 `from` · `to`는 비어 있을 수 있고(둘 다 없을 수도 있다), `closedAt`은 개설자가 모집을 닫은 때만 있다. `program.activityCounts.open` · `upcoming`은 0이다. `recruitmentAlert`는 토큰이 있으면 보통 `false`다("열리면 알림"은 모집 예정에만 걸고, 모집 예정이 아니게 되면 1분 안에 지워진다).
- `recruitmentAlert`: 내가 그 대표 회차에 "열리면 알림"을 걸었는지. 토큰 없이 부르면 null이다.
- `nextCursor`: 다음 쪽이 있으면 그 쪽을 읽는 값, 마지막 쪽이면 null. 클라이언트는 뜻을 읽지 않고 그대로 돌려보낸다. 쪽을 넘기는 사이 모집이 시작되거나 끝난 줄은 다음 쪽에서 자리가 바뀔 수 있다(한 줄이 두 번 보이거나 빠질 수 있으니 id로 겹침을 거른다).
- `totalCount`: 조건(`recruitmentStatus` · `fieldId` · 위치)에 맞는 줄의 전체 수다. 조건이 없으면 지난 시리즈까지 센 공개 프로그램 수다.

쓰임새:

| 화면 | 부르는 것 |
| --- | --- |
| 홈 "지금 모집 중" | `?recruitmentStatus=OPEN&size=5`, "모두"는 같은 주소를 `cursor`로 이어 받는다 |
| 발견 "곧 모집해요" | `?recruitmentStatus=UPCOMING` |
| 발견에서 분야를 고름 | `?fieldId=…`(모집 중 먼저, 이어서 모집 예정, 그 뒤에 지난 시리즈) |
| 발견에서 지역 칩을 고름 | `?region=…` · `?online=true` · `?near=…&sort=distance`(지난 시리즈까지. 칩의 수는 [지역 · 분야 API](region-field.md) "지역 목록의 활동 수"의 `programCount`) |

- 2026-11-24부터 조건 없이 부르면 지난 시리즈까지 온다. 모집 중 · 예정만 보던 화면은 `recruitmentStatus`를 주거나 `CLOSED` 줄을 따로 그린다.

## 분야

`GET /v1/fields?recruiting=true`

- [지역 · 분야 API](region-field.md)의 분야 목록에 `recruiting`을 더했다. `true`면 발견의 분야 칩이다: **그 분야로 거른 발견 목록(`?fieldId=…`)이 비지 않는 태그만** 준다(2026-11-24 고침: 지난 시리즈만 있는 분야도 나온다. 전에는 모집 중 · 예정인 활동이 있는 분야만이라 지난 시리즈만 있는 분야는 볼 길이 없었다).
- `programCount`는 그 분야로 거른 발견 목록의 `totalCount`(지난 시리즈 포함)와 같다.
- `recruitingProgramCount`(2026-11-24 더함): 그 가운데 모집 중이거나 모집 예정인 활동이 있는 프로그램 수(`OPEN`과 `UPCOMING`의 `totalCount`를 더한 것). 0이면 지난 시리즈만 있는 분야다. `recruiting=true`일 때만 있고 아니면 null이다.
- 순서는 `recruitingProgramCount`가 많은 순, 같으면 `programCount`가 많은 순, 같으면 이름 순이다(모집 중 · 예정인 시리즈가 많은 분야가 앞). 분야를 따로 줄 세우는 필터 구성은 아직 없다.
- `recruiting`을 빼거나 `false`면 지금까지와 같다(모든 태그, 붙인 공개 프로그램 수).

## 조직

`GET /v1/discover/organizations`

공개 프로그램의 모집 중이거나 모집 예정인 활동이 있는 조직이다.

```json
{
  "items": [
    {"id": "6f1c…", "name": "가나 재단", "logoUrl": null, "brandColor": null, "initial": "가", "kind": null, "homepageDomain": null,
     "ancestorNames": [], "autoIconUrl": null, "region": null, "activityCount": 5, "programCount": 2}
  ],
  "totalCount": 3
}
```

- 조직의 칸은 조직 요약([조직 API](organization.md))과 같고 두 칸을 더했다: `activityCount`(모집 중이거나 모집 예정인 공개 활동 수, 화면의 "활동 n개")와 `programCount`(그 활동이 딸린 프로그램 수).
- 프로그램을 바로 여는 조직만 센다. 하위 조직의 활동을 상위 조직에 합치지 않는다. 사용자가 연 프로그램은 조직이 없어 여기에 나오지 않는다.
- 순서는 `activityCount`가 많은 순, 같으면 이름 순이다. `page`는 0부터, `size`는 1~100(기본 20)이고 범위 밖이면 400이다.
- `fieldId`를 주면 그 분야의 프로그램만 센다(분야를 고른 동안의 조직 묶음).

## 검색

검색어 하나로 세 목록을 부른다. 셋 다 토큰 없이 된다.

| 찾는 것 | 주소 | 결과 |
| --- | --- | --- |
| 활동 | `GET /v1/activities?q=` | 공개 프로그램의 활동 가운데 이름에 그 글자가 든 것. 모집 중 → 모집 예정 → 지난 3년의 지난 활동 순([활동 API](activity.md) 공개 목록의 순서). `recruitmentStatus` · `page` · `size`도 함께 쓴다 |
| 시리즈(프로그램) | `GET /v1/programs?q=` | 공개 프로그램 가운데 이름에 그 글자가 든 것, 이름 순 |
| 조직 | `GET /v1/organizations?q=` | [조직 API](organization.md)의 이름 검색 그대로(활동이 없는 조직도 나온다) |

- `q`는 대소문자를 가리지 않고 이름에 든 글자를 찾는다. 앞뒤 공백을 지우고 한글은 조합형으로 맞추며, 비면 검색하지 않는다. 100자를 넘으면 400이다.
- 활동과 프로그램의 `q`는 지금까지 운영자용 조건이었다. 이제 `q`만 보내면 누구나 쓴다(공개 범위 안에서만 찾는다). 다른 운영자용 조건(`includeHidden…` · `includeLinkOnly…` · `host` · `includeClosed`)을 함께 보내면 지금처럼 운영자만 쓴다.
- 링크 전용과 숨긴 프로그램, 그 활동은 나오지 않는다. 모집이 끝난 활동과 모집 중인 활동이 없는 프로그램은 나온다(발견 목록에는 없어도 검색으로는 찾는다).
- 활동 검색은 활동 이름만 본다. 프로그램 이름으로 그 활동들을 찾으려면 프로그램 검색 결과에서 프로그램 화면으로 간다.
- **끝난 활동까지 찾기** `includeEnded=true`(2026-11-17, "지난 활동 추가", [참가 기록 API](participation.md) "지난 활동 추가"): 누구나 쓴다. 지난 활동 묶음(`CLOSED`)의 "지난 3년" 한도를 풀어 오래전에 끝난 활동 · 지난 기수까지 넣고, `q`를 활동 이름과 그 활동이 딸린 프로그램(시리즈) 이름에서 찾는다(둘 가운데 하나에 들면 나온다). 공개 범위는 그대로다(링크 전용 · 숨긴 프로그램의 활동은 나오지 않는다). 순서 · 쪽은 공개 목록 그대로이고(모집 중 → 모집 예정 → 지난 활동 최근 순), `recruitmentStatus=CLOSED`로 끝난 것만 볼 수 있다. 시리즈의 지난 기수 목록은 `programId=…&recruitmentStatus=CLOSED&includeEnded=true`다. 예: `GET /v1/activities?q=SSAFY&includeEnded=true&recruitmentStatus=CLOSED`.
- 운영자용 조건과 함께 보내면 `includeEnded`는 `includeClosed`를 켜고 프로그램 이름 검색을 더한다.

## 열리면 알림

모집 예정인 활동에 걸어 두면 모집이 시작될 때 알림을 한 번 보낸다.

| 하는 일 | 요청 | 응답 |
| --- | --- | --- |
| 걸기 | `PUT /v1/recruitment-alerts/{activityId}` | 200 `{activityId, alerted: true}`. 이미 걸었어도 같다 |
| 풀기 | `DELETE /v1/recruitment-alerts/{activityId}` | 204. 걸지 않았어도 같다 |
| 내가 걸었는지 | `GET /v1/recruitment-alerts/{activityId}` | 200 `{activityId, alerted}`. 없는 활동이면 `alerted: false` |
| 몇 명이 걸었는지(호스트) | `GET /v1/activities/{activityId}/recruitment-alerts` | 200 `{count}` |

- 걸기는 모집 예정(`UPCOMING`)인 활동에만 된다. 아니면 409 `RECRUITMENT_NOT_UPCOMING`, 없는 활동이거나 그 회원에게 열리지 않는 활동(숨긴 프로그램)이면 404다. 링크 전용 프로그램의 활동에도 걸 수 있다(활동 페이지의 단추).
- 발견 목록의 줄에는 `recruitmentAlert`로 함께 온다. 활동 페이지는 `GET /v1/recruitment-alerts/{activityId}`로 본다.
- 호스트의 개수는 운영자이거나 그 활동에서 `activity.edit`이 있어야 한다(없으면 403, 없는 활동 404). 누가 걸었는지는 어떤 응답에도 없다. 탈퇴한 회원은 세지 않는다.

보내기:

- 서버가 1분마다 건 알림을 본다(`RecruitmentAlertScheduler`, 주기는 `RECRUITMENT_ALERT_CRON`). 그 활동이 모집 예정이 아니게 됐으면 그 행을 지우고, 모집 중이 됐으면 알림(`RECRUITMENT_OPENED`, [알림 API](notification.md) "종류")을 남긴다. 모집 시작 분이 지난 다음 실행에서 나가므로 길면 1분 늦다.
- 한 번만 보낸다: 행을 지운 쪽만 보낸다. 보낸 뒤에는 건 알림이 없다(`alerted: false`, 개수에서도 빠진다).
- 모집 시작일이 바뀌면 바뀐 날에 나간다. 건 행에 시작 시각을 두지 않고 그때그때 활동의 모집 기간을 보기 때문이다. 바뀌었다는 알림은 따로 없다. 시작일을 지난 날로 당기면 다음 실행에서 바로 나간다.
- 보내지 않고 지우는 경우: 개설자가 모집을 닫았다, 모집 기간이 없어졌다(시작과 마감을 모두 지나쳤거나 지웠다), 프로그램이 숨겨졌거나 연 사람이 탈퇴했다. 활동을 지우면 건 알림도 함께 지워진다.
- 알림의 글: 목록 한 줄은 "{활동 이름} 모집이 시작됐어요"(`subject`는 활동 이름), 시스템 알림은 제목이 활동 이름이고 본문이 "모집이 시작됐어요"다. `activityId`는 그 활동이고 누르면 활동 상세를 연다. `iconUrl`은 여는 쪽의 로고, `thumbnailUrl`은 프로그램 커버다.
- 이 종류에는 알림 설정의 스위치가 없어 늘 푸시로 보낸다(회원이 활동마다 직접 건 알림이다).
- 행을 지운 뒤 보내기 전에 서버가 죽으면 그 알림은 나가지 않는다(두 번 보내지 않는 쪽을 골랐다).

## 오류

| 상태 | code | 언제 |
| --- | --- | --- |
| 400 | | `size` · `page`가 범위 밖, 모르는 `recruitmentStatus`, 읽을 수 없는 `cursor`, UUID가 아닌 `fieldId` · `activityId`, 100자를 넘는 `q` |
| 401 | | "열리면 알림"과 호스트 개수에 access token 없음 · 잘못됨 · 만료 |
| 403 | | 호스트 개수: `activity.edit`이 없음 |
| 404 | | 걸기: 없는 활동, 열리지 않는 활동. 호스트 개수: 없는 활동 |
| 409 | `RECRUITMENT_NOT_UPCOMING` | 걸기: 모집 예정이 아닌 활동 |

## 저장

마이그레이션 V55(`V55__recruitment_alerts.sql`). 더하기만 한다.

- `recruitment_alerts`: `(user_id, activity_id)` 기본 키, `created_at`. `user_id`는 계정 행을 지우면, `activity_id`는 활동을 지우면 함께 지워진다(둘 다 on delete cascade). 탈퇴한 계정의 행은 탈퇴 30일 뒤 하루 한 번 파기 작업이 지운다.
- `notifications`의 종류 check에 `RECRUITMENT_OPENED`를 더했다.
- 발견 목록 · 분야 · 조직은 저장하는 것이 없다. 부를 때마다 `activities` · `programs`에서 센다(색인은 아직 더하지 않았다. [활동 API](activity.md) "모집 상태"의 색인 메모와 같다).

## 결정과 근거

- 발견 목록의 줄을 공개 목록의 활동 요약과 같은 모양으로 두었다. 웹이 `GET /v1/activities` 두 번을 받아 화면에서 묶던 것을 주소만 바꿔 쓸 수 있다.
- 지난 시리즈를 목록 맨 뒤에 붙였다(2026-11-24): 운영의 공개 시리즈 86개 가운데 모집 중 · 예정인 것이 12개뿐이라 분야 · 지역 목록이 종류마다 10개가 안 됐다. 따로 주소를 두지 않고 같은 목록의 세 번째 묶음으로 두어 커서 · `totalCount` · 위치 거르기를 그대로 쓴다. 세 묶음을 한 오름차순으로 견주려고 지난 묶음의 정렬 값은 기준일을 2000-01-01 축으로 뒤집은 날을 쓴다(커서 안에만 있다. 클라이언트는 뜻을 읽지 않는다). 대표 고르기 · 정렬은 질의 하나로 한다(프로그램마다 따로 돌지 않는다).
- 발견 목록만 커서로 넘긴다. 모집 상태가 시각에 따라 바뀌는 목록이라 offset으로 넘기면 줄이 밀린다. 조직은 개수 순이라 다른 목록처럼 `page` · `size`다.
- 호스트의 개수는 활동 응답에 넣지 않고 주소를 따로 두었다. 활동 응답은 누구나 받는 것이라 호스트만 보는 값을 섞지 않았고, activity는 이 도메인을 모른다.
- "활동이 취소된 뒤"는 서버에 활동 취소가 없어 개설자가 모집을 닫은 것(`closedAt`)과 활동 삭제로 옮겼다.
- 모집 시작을 알아채는 작업은 서버에 없던 것이라 가장 작게 더했다: 지금 있는 하루 한 번 파기 작업(`RetentionScheduler`)과 같은 방식(Spring `@Scheduled`와 PostgreSQL advisory lock)으로 1분마다 돈다.
