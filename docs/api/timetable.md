# 시간표 API

시간표는 전체 시간 안을 나눈 세부 순서다(dearby-contracts product/02-states-policies.md "일정과 시간표", product/01-domain.md "시간표 항목", fixabley/dearby-server#109). 전체 시간은 이벤트에서는 활동 기간이고 프로그램에서는 일정 하나다. 활동과 별개 도메인이고(`domain/timetable`, `application/timetable`, adaptor의 저장소 · 컨트롤러) [활동](activity.md)과 [참가 기록](participation.md), [권한](role.md)을 한 방향으로 참조한다. 그쪽은 시간표를 모른다.

지금 있는 것: 시간표 항목과 기본 보기를 호스트가 통째로 바꾸기, 누구나 보는 "전체" 보기. 아직 없는 것은 아래 "아직 없는 것"에 적었다(항목 담기와 "내 일정", 내 시간표, 홈의 오늘, 캘린더 내보내기의 담은 항목은 뒤 PR).

## 모델

| 것 | 뜻 |
| --- | --- |
| 전체 시간 | 항목이 딸린 곳. 일정 하나(`scheduleId`)이거나, `scheduleId`가 없으면 활동의 전체 시간(활동 기간 `period`)이다 |
| 시간표 항목 | 전체 시간 안의 한 칸(기조연설, 트랙별 발표, 점심) |
| 대상 | 항목에 붙인 구분 항목(`trackIds`). 읽는 법은 일정그룹과 같다([활동 API](activity.md) "붙인 항목을 읽는 법": 다른 구분은 "그리고", 같은 구분은 "또는", 비우면 모두) |
| 기본 보기 | 호스트가 고른 `GRID`(격자) · `LIST`(목록). 정하지 않았으면 `LIST` |

* **서버에는 이벤트와 프로그램의 구분이 없다.** 계약은 "일정은 프로그램에만 있고 이벤트는 일정 없이 바로 시간표를 가진다"고 적지만 서버의 활동은 하나라, 항목을 활동의 전체 시간에 바로 달거나(`scheduleId` 없음) 일정 하나에 단다. 한 활동에 둘이 함께 있어도 막지 않는다.
* **항목의 시각은 날짜가 아니라 "며칠째의 몇 시"다**(`{day, time}`): 전체 시간의 시작 날짜가 0일째다. 일정의 날짜를 바꿔도 시간표가 따라가고, 반복 일정에 적은 시간표는 한 번만 적어 모든 회차에 똑같이 적용된다(계약 "묶음의 시간표를 한 번 적습니다"). 특정 회차만 따로 고치기는 아직 없다(반복 일정의 회차 하나 고치기 자체가 서버에 없다).
* 자정을 넘기는 항목은 `end.day`가 `start.day`보다 크다(22:00 ~ 다음 날 06:00은 `{0, "22:00"}` ~ `{1, "06:00"}`).

### 항목

| 칸 | 뜻 | 규칙 |
| --- | --- | --- |
| `id` | 항목 id(UUID) | 서버가 정한다. 시간표를 고쳐도 그대로다(담은 기록이 이 id를 가리킨다). 주소에 써서 항목마다 따로 공유할 수 있다 |
| `scheduleId` | 딸린 일정 | 선택. 그 활동의 일정(어느 일정그룹의 것이든). 없으면 활동의 전체 시간에 딸린다. 일정을 지우면 그 항목도 지워진다 |
| `kind` | 종류 | `ITEM`(일반 항목, 기본값) · `BREAK`(쉬는 시간). 쉬는 시간은 제목과 시각만 남고 다른 칸은 보내도 버린다 |
| `title` | 제목 | 필수. 한 줄 100자까지 |
| `description` | 소개 | 선택. 2000자까지(줄바꿈 된다) |
| `start` · `end` | 시작 · 끝 | 필수. `{day, time}`: `day`는 0~30(빼면 0), `time`은 `HH:mm`. 끝은 시작보다 뒤다 |
| `place` | 장소 | 선택. `{name, address, lat, lng}`([활동 API](activity.md) "장소"와 같은 규칙, 짧은 꼴은 없다). 비우면 화면이 대상 항목 → 일정 → 활동의 장소를 물려받아 그린다(서버가 채우지 않는다) |
| `onlineUrl` | 접속 링크 | 선택. https 500자까지. 응답에는 볼 수 있는 사람에게만 실린다(아래 "접속 링크") |
| `trackIds` | 대상 | 그 활동의 구분 항목. 비우면 공통 항목이다 |
| `tags` | 태그 | 5개까지, 하나 20자까지, 겹치지 않게. 활동의 태그 목록을 따로 두지 않는다(아래 "계약과 다르게 정한 것") |
| `label` | 표시 이름 | 선택. 한 줄 30자까지. 공통 항목에서 트랙 이름 자리에 보일 글("KEYNOTE") |
| `audience` | 추천 대상 | 선택. 한 줄 200자까지 |
| `speakers` | 발표자 | 10명까지. `{name, affiliation, bio, imageUrl}`: 이름만 필수(50자), 소속 · 직함과 한 줄 소개는 200자, 사진은 https 주소. 회원과 잇지 않고 글자로만 적는다 |
| `parts` | 파트 | 10개까지. `{title, description, speakers}` |
| `sourceUrl` | 원문 링크 | 선택. https 500자까지 |

응답에만 있는 칸:

| 칸 | 뜻 |
| --- | --- |
| `startAt` · `endAt` | `start` · `end`를 날짜로 옮긴 값(`{date, time}`). 전체 시간의 시작 날짜를 모르면(글자 날짜 일정, 기간을 모르는 활동) null이다. 반복 일정이면 첫 회차의 날짜다: 다른 회차는 그 회차의 시작 날짜에 `day`를 더한다 |
| `pickable` | 골라 담는 항목인지: 일반 항목이고 대상에 골라 담기(`PICK`) 구분의 항목이 있다 |
| `online` | 접속 링크가 있는지 |

### 규칙

* **대상이 똑같은 항목끼리는 시간이 겹칠 수 없다**(400 `items.start, items.end`). 한 전체 시간 안에서 `trackIds`가 같은(순서 무시) 항목끼리 본다. 대상이 다르면 겹쳐도 된다(계약).
* **항목은 전체 시간 안에 있어야 한다**(400 `items.start, items.end`). 전체 시간의 시작과 끝을 모두 알 때만 본다. 시각을 모르는 전체 시간은 시작 날짜 00:00부터 끝 날짜의 자정까지다. 반복 일정은 첫 회차로 본다(회차의 길이는 모두 같다).
* 항목은 활동마다 500개까지다.
* 일정이나 활동 기간을 줄여 항목이 밖으로 나가게 되는 활동 고치기는 아직 막지 않는다(아래 "아직 없는 것").

### 접속 링크

계약 "장소와 온라인": 접속 링크는 확정된 참가자에게만 보이고, 대상 트랙이 있는 항목의 링크는 그 트랙에 속한 참가자에게만 보인다.

* `onlineUrl`은 호스트(운영자나 그 활동의 `activity.edit`)에게 모두 실린다.
* 확정된 참가자([참가 기록 API](participation.md) "참가자")에게는 자기가 대상인 항목의 것만 실린다. 대상 가운데 참가자가 속하는 구분(`APPLY` · `ASSIGN`)의 항목만 따진다: 골라 담기 구분의 항목은 아무도 속하지 않으므로 확정된 참가자 모두에게 보인다.
* 그 밖의 사람(비로그인, 담지 않은 회원, 선발 중)에게는 null이고 `online: true`만 보인다.
* "모두에게 공개"로 바꾸기는 아직 없다.

## 공통

* 기본 경로 · JSON 이름 · 오류 본문은 [로그인 API](auth.md) "공통"과 같다.
* 조회는 토큰 없이 부른다. 잘못됐거나 만료된 Bearer를 붙이면 조회도 401이다.

## 엔드포인트

| 메서드·경로 | 인가 | 요청 | 성공 응답 |
| --- | --- | --- | --- |
| GET /v1/activities/{activityId}/timetable | 없음 | 없음 | 200 시간표 |
| PUT /v1/activities/{activityId}/timetable | ADMIN 또는 `activity.edit` | 시간표 본문 | 200 시간표 |

### 시간표(응답)

```json
{
  "activityId": "b480…",
  "view": "GRID",
  "tags": ["AI/ML", "백엔드"],
  "sections": [
    {
      "scheduleId": null, "title": null,
      "from": {"date": "2026-11-16", "time": "10:00"}, "to": {"date": "2026-11-17", "time": "18:00"},
      "items": [
        {
          "id": "0c1d…", "kind": "ITEM", "title": "기조연설", "description": null,
          "start": {"day": 0, "time": "10:00"}, "end": {"day": 0, "time": "11:00"},
          "startAt": {"date": "2026-11-16", "time": "10:00"}, "endAt": {"date": "2026-11-16", "time": "11:00"},
          "place": {"name": "그랜드볼룸", "address": null, "short": null, "lat": null, "lng": null, "regionCode": null},
          "online": false, "onlineUrl": null,
          "trackIds": [], "pickable": false,
          "tags": ["AI/ML"], "label": "KEYNOTE", "audience": null,
          "speakers": [{"name": "김디어", "affiliation": "Dearby · CTO", "bio": "백엔드를 만듭니다", "imageUrl": null}],
          "parts": [], "sourceUrl": null
        },
        {
          "id": "77e2…", "kind": "ITEM", "title": "에이전트 만들기", "description": "에이전트를 만드는 법",
          "start": {"day": 0, "time": "11:00"}, "end": {"day": 0, "time": "12:00"},
          "startAt": {"date": "2026-11-16", "time": "11:00"}, "endAt": {"date": "2026-11-16", "time": "12:00"},
          "place": null, "online": false, "onlineUrl": null,
          "trackIds": ["4076…"], "pickable": true,
          "tags": ["AI/ML"], "label": null, "audience": null, "speakers": [], "parts": [], "sourceUrl": null
        },
        {
          "id": "9a0b…", "kind": "BREAK", "title": "점심", "description": null,
          "start": {"day": 0, "time": "12:00"}, "end": {"day": 0, "time": "13:00"},
          "startAt": {"date": "2026-11-16", "time": "12:00"}, "endAt": {"date": "2026-11-16", "time": "13:00"},
          "place": null, "online": false, "onlineUrl": null, "trackIds": [], "pickable": false,
          "tags": [], "label": null, "audience": null, "speakers": [], "parts": [], "sourceUrl": null
        }
      ]
    }
  ]
}
```

| 칸 | 뜻 |
| --- | --- |
| `view` | 호스트가 고른 기본 보기. 방문자는 바꿔 볼 수 있다(화면이 한다). 트랙이 없는 시간표는 격자가 없으니 화면이 목록으로 그린다 |
| `tags` | 항목에 쓰인 태그를 처음 나온 순서로 모은 것(걸러 보기의 선택지) |
| `sections` | 전체 시간마다의 항목. 활동의 전체 시간에 바로 딸린 항목(`scheduleId` null, `from` · `to`는 활동 기간)이 먼저, 이어서 일정마다(활동의 일정 순서, `title`은 일정 제목, `from` · `to`는 일정의 것)다. **항목이 없는 일정은 싣지 않는다**(시간표가 없으면 화면은 전체 시간만 보인다) |
| `sections[].items` | 시작 순서. 시작이 같으면 호스트가 보낸 순서다 |

* 이것이 "전체" 보기다: 모든 대상의 모든 항목이 실린다. 누구에게나 같고(접속 링크만 다르다) 골라 담는 항목의 제목도 여기서는 보인다(고르는 화면이다).
* 격자의 가로(트랙)와 걸러 보기의 구분은 활동 응답의 `trackGroups`로 그린다. 항목의 `trackIds`로 칸을 찾고, 공통 항목(`trackIds`가 빈 것)과 쉬는 시간은 모든 트랙에 걸친다.
* 반복 일정의 회차별 날짜는 활동 · 타임라인 응답의 같은 일정(`occurrences` · `repeat`)에서 읽어 `day`를 더한다.
* 시간표가 없는 활동은 `sections`가 빈 목록이고 `view`는 `LIST`다.
* 없는 활동이거나 부르는 사람에게 열리지 않는 활동이면 404다(활동 상세와 같다).

### PUT /v1/activities/{activityId}/timetable

```json
{
  "view": "GRID",
  "items": [
    {"title": "기조연설", "start": {"day": 0, "time": "10:00"}, "end": {"day": 0, "time": "11:00"}, "label": "KEYNOTE",
     "speakers": [{"name": "김디어", "affiliation": "Dearby · CTO"}], "tags": ["AI/ML"], "place": {"name": "그랜드볼룸"}},
    {"title": "에이전트 만들기", "start": {"time": "11:00"}, "end": {"time": "12:00"}, "trackIds": ["4076…"]},
    {"kind": "BREAK", "title": "점심", "start": {"time": "12:00"}, "end": {"time": "13:00"}},
    {"scheduleId": "98fb…", "title": "강의", "start": {"time": "10:00"}, "end": {"time": "12:00"}}
  ]
}
```

* **전체 바꾸기다**(활동 고치기와 같다). 본문의 항목 가운데 `id`가 있는 것은 그 항목을 고치고(id와 담은 기록이 남는다) 없는 것은 새로 만들며, **본문에 없는 항목은 지운다**(그 항목을 담은 기록도 함께 지워진다). 받은 시간표의 `sections[].items`에 그 섹션의 `scheduleId`를 붙여 한 목록으로 되돌려 보낸다(응답에만 있는 칸은 보내도 읽지 않는다).
* 항목 만들기 · 고치기 · 지우기와 기본 보기 바꾸기가 모두 이 요청이다. 항목 하나만 바꾸는 주소는 두지 않았다.
* `view`를 빼면 `LIST`, `items`를 빼면 빈 목록이다(시간표를 비운다).
* 이 활동에 없는 항목 `id`는 400(`items[2].id`), 이 활동의 일정이 아닌 `scheduleId`는 400(`items.scheduleId`), 이 활동의 구분 항목이 아닌 `trackIds`는 400(`items.trackIds`)이다. 형식이 틀린 값은 자리가 실린다(`items[0].start.time`, `items[0].tags`).
* 운영자이거나 그 활동에서 `activity.edit`이 있어야 한다(없으면 403). 형식이 틀린 본문은 인가보다 먼저라 토큰이 없어도 400이다.
* 같은 활동의 시간표 고치기 · 활동 고치기와는 차례로 저장된다(활동 행 잠금).
* 200과 바꾼 시간표.

## 오류

| 상태 | code | 언제 |
| --- | --- | --- |
| 400 | | 형식이 틀린 값(`detail`에 칸), 읽을 수 없는 본문(빠진 `title` · `start` · `end`, 모르는 `kind` · `view`), 끝이 시작보다 앞이거나 같음(`items.end`), 대상이 같은 항목이 겹침 · 전체 시간 밖(`items.start, items.end`), 이 활동에 없는 항목 id · 일정 · 구분 항목, UUID가 아닌 `{activityId}` |
| 401 | | 쓰기에 토큰이 없음 · 잘못됨 · 만료, 잘못되거나 만료된 Bearer(조회 포함) |
| 403 | | `activity.edit`이 없는 토큰으로 쓰기 |
| 404 | | 없는 활동, 부르는 사람에게 열리지 않는 활동 |

## 저장

V58이 표 넷을 더한다. 기존 행은 바꾸지 않는다.

* `activity_timetables`: `activity_id`(기본 키, 활동을 지우면 함께 지워진다), `view`, `updated_at`. 행이 없으면 목록 보기다.
* `timetable_items`: `id`, `activity_id`, `schedule_id`(null이면 활동의 전체 시간, 일정을 지우면 함께 지워진다), `position`(보낸 순서), `kind`, `title`, `description`, `start_day` · `start_time` · `end_day` · `end_time`, 장소(`place_name` · `place_address` · `place_lat` · `place_lng`), `online_url`, `label`, `audience`, `source_url`, `tags`(글 배열), `speakers` · `parts`(JSON 배열: 글자로만 적는 목록이라 표를 나누지 않았다), `created_at`, `updated_at`.
* `timetable_item_tracks`: `(item_id, track_id)`. 항목이나 구분 항목을 지우면 함께 지워진다(구분 항목을 지우면 그 대상이 떨어진다, 계약 "트랙을 지우면 … 트랙이 떨어집니다").
* `timetable_item_picks`: `(user_id, item_id)`, `created_at`. 담은 항목(뒤 PR이 쓴다). 항목이나 계정 행을 지우면 함께 지워진다.
* 고치기는 항목 행을 지우고 다시 넣지 않는다: id가 같은 행은 값만 고치고 대상 행만 다시 넣는다.
* 조회는 한 시점의 DB를 본다(REPEATABLE READ).
* 배포 메모: 더하기만이라 이전 서버(V57까지 아는 서버)를 다시 띄워도 뜬다.

## 계약과 다르게 정한 것

* 이벤트와 프로그램을 나누지 않는다(위 "모델").
* 태그: 계약은 "호스트가 활동마다 태그 목록을 만들고 항목 하나에 5개까지 붙인다"(`itemTags`). 서버는 목록을 따로 두지 않고 항목에 적은 글을 모아 `tags`로 준다(가장 단순한 쪽). 화면은 이미 쓰인 태그를 고르게 하거나 새로 적게 한다.
* 대상: 계약 "일정과 시간표 항목의 대상"은 구분마다 하나까지지만 2026-11-16 결정("그룹에 붙은 트랙을 읽는 법", 같은 구분은 "또는")을 따라 한 구분의 항목을 여럿 붙일 수 있다.
* 발표자 사진은 주소(https)로만 받는다. 업로드 용도([파일 업로드 API](uploads.md))는 아직 없다.
* 항목의 취소 표시("취소된 일정과 항목은 지우지 않고 취소됐다고 표시")는 없다: 지우면 사라진다.

## 아직 없는 것

* 항목 담기와 빼기, "내 일정", 내 시간표, 홈의 오늘, 캘린더 내보내기의 담은 항목(뒤 PR).
* 반복 일정의 특정 회차만 고치기 · "이 일정부터" 범위, 쉬는 날.
* 활동 · 일정을 고쳐 항목이 전체 시간 밖으로 나가는 것 막기(활동은 시간표를 모른다. 거꾸로 참조하는 포트가 필요하다).
* 항목의 시간 · 장소가 바뀌었을 때의 알림, 호스트가 보는 담은 사람 수, "다른 트랙의 일정 가리기".
