# 참가 기록 API(내 활동)

참가 기록은 사용자와 [활동](activity.md)의 관계 하나다(fixabley/dearby-server#104, 2026-11-11 사용자 결정). 사용자와 활동마다 기록이 하나 있고, 담은 방식(지원함 · 찜 · 캘린더에만), 그 활동에서 고른 구분 항목, 선발 단계마다 스스로 남긴 결과를 저장한다. 그것으로 화면 상태(선발 중 · 대기 중 · 참여 중 · 끝남), 참가자인지, 다음 일정, 참여 이력의 날짜를 계산해 준다. 활동과 별개 도메인이고(`domain/participation`, `application/participation`, adaptor의 저장소 · 컨트롤러) 활동을 한 방향으로 참조한다. 활동은 참가 기록을 모른다.

사용자에게 보이는 이름과 경로는 "내 활동"이다(`/v1/my-activities`). 내 활동은 사용자 자신의 참가 기록 가운데 지원함 · 찜이다.

**참가자**는 지원함으로 담았고, 선발 단계가 없거나 선발 단계를 모두 통과로 남긴 사람이다(선발 일정을 더하는 구분을 고르지 않았으면 선발 단계를 알 수 없어 아직 아니다. 화면 상태로는 대기 중 · 참여 중 · 기간이 끝난 끝남). 찜 · 캘린더에만 · 선발 중 · 탈락은 참가자가 아니다. 결과를 남기지 않았으면 날짜가 지나도 참가자가 되지 않는다(아래 "계산하는 것").

**참여 확정은 사용자가 스스로 남기는 것이며 주최 측 확인이 아니다.** 참여 확정을 따로 저장하지 않고 사용자가 남긴 단계 결과에서 나온다: 선발 단계를 모두 통과로 남기면 대기 중, 활동 기간이 시작되면 참여 중, 탈락을 남기면 끝난 활동이다. 지원함은 "밖에서 지원했다"는 사용자의 표시이고, 단계의 통과 · 탈락도 사용자가 고른 것이다. 서버는 통과나 참여를 스스로 표시하지 않는다(시안 ㉖ "자동으로 통과 · 탈락을 표시하지 않는다").

화면 기준은 메인 시안의 ① 홈의 내 활동 묶음, ③ · ④ 활동 상세의 행동 줄(내 활동에 추가 · 캘린더 연동)과 구분 선택, ⑧-0 내 활동 참여 이력, ⑩ 지도, ㉖ 선발 결과 묻기(㉖-b · ㉖-b2 · ㉖-b3 질문, ㉖-d · ㉖-d2 답한 뒤), ㉗-a 내 프로필의 활동 섹션, ㉗-i2 다른 사람 프로필이다.

아직 없는 것: 선발 결과 묻기의 질문 대상 조회(알림은 [알림 API](notification.md) "선발 결과 묻기"), 명함의 활동 노출, 앱 안에서 참여를 받는 활동의 제출 명함(신청 · 승인 · 거절은 아래 "앱 참여 신청", #117, 지원서 질문과 답은 "지원서 질문과 답변"), 단계 인증(증빙), 시간표와 LIVE. 아래 "뒤 이슈가 알아야 할 것"에 붙는 자리를 적었다.

## 저장하는 것

사용자와 활동마다 기록 하나다.

| 칸 | 뜻 | 규칙 | 근거 |
| --- | --- | --- | --- |
| `saveType` | 담은 방식 | `APPLIED`(지원함) · `BOOKMARKED`(찜) · `CALENDAR_ONLY`(캘린더에만). 하나만이다 | ③ 드롭다운 "지원함 신청했어요 · 찜 나중에 볼게요", 행동 줄의 "캘린더 연동" |
| `trackIds` | 고른 구분 항목 | 0개 이상. 그 활동의 항목이어야 하고 묶음마다 하나까지다 | ③ 설명 "참여 기록은 trackIds[](묶음마다 최대 하나)" |
| 단계 기록 | 선발 단계(일정)마다 고른 상태 선택지 하나 | 지원함으로 담은 활동에만 남긴다. 없으면 대기다 | ㉖ "통과 = 그 단계의 PASSED 종류 상태로 기록" |
| `savedAt` | 처음 담은 시각 | 서버가 정한다. 담은 방식을 바꿔도 그대로다 | |

### 담은 방식과 전이

상태는 넷이다: 담지 않음, 캘린더에만, 찜, 지원함. 서로 배타이고 어느 쪽으로든 바꿀 수 있다.

| 화면의 동작 | 요청 |
| --- | --- |
| 내 활동에 추가 › 지원함 | `PUT /v1/my-activities/{activityId}` `{"saveType": "APPLIED", "trackIds": […]}` |
| 내 활동에 추가 › 찜 | 같은 PUT, `saveType: BOOKMARKED`. 찜 단추 하나로는 `PUT /v1/bookmarks/{activityId}`(아래 "찜") |
| 지원함 ↔ 찜 바꾸기, 구분 바꾸기 | 같은 PUT(전체 바꾸기) |
| 캘린더 연동(담지 않은 활동을 캘린더 집합에만) | 같은 PUT, `saveType: CALENDAR_ONLY` |
| 내 활동에서 빼기, 캘린더 연동 해제 | `DELETE /v1/my-activities/{activityId}` |

* 내 활동은 지원함과 찜이다. 캘린더에만 넣은 활동은 내 활동이 아니라서 목록에 나오지 않고, 한 건 조회(`GET /v1/my-activities/{activityId}`)에만 나온다(활동 상세가 행동 줄을 그린다).
* 캘린더 집합(캘린더 구독 주소, [캘린더 내보내기 API](calendar-feed.md)) = 이 사용자의 기록 전부(지원함 + 찜 + 캘린더에만). 기록마다 무엇이 캘린더에 들어가는지는 상태에 따라 다르다(그 문서의 "무엇이 들어가나": 선발 중이면 지금 단계만, 찜 · 캘린더에만은 지원 마감일만 한가함으로). 내 활동에 담은 활동의 캘린더 포함은 따로 저장하는 값이 아니라 담았다는 사실에서 나온다. 그래서 "내 활동에 담긴 활동은 캘린더 집합에서 뺄 수 없다"(시안 ③ 설명)는 서버에 그런 동작이 없는 것으로 지켜진다: 화면은 담긴 활동의 "캘린더 연동됨"을 누르면 안내만 보인다.
* 지원함이나 찜을 캘린더에만으로 바꾸는 PUT은 받는다(내 활동에서는 빠지고 캘린더 집합에는 남는다). 시안에 그 버튼은 없다.
* 담은 방식을 바꿔도 고른 구분과 단계 기록은 남는다. 지원함이 아닌 동안 단계 기록은 응답에 싣지 않고, 다시 지원함으로 바꾸면 그대로 보인다.
* 빼기(DELETE)는 기록을 지운다: 고른 구분과 단계 기록도 함께 지워지고 다시 담아도 돌아오지 않는다.

### 찜

2026-11-17 사용자 결정("북마크로 바꾸자", dearby-contracts `DECISIONS.md` · 02 "팔로우"): 찜(내 활동의 `BOOKMARKED`)과 맞춤 대기열의 "관심 있어요"는 하나다. 북마크 모양의 "찜" 하나만 두고, 맞춤 대기열 · 활동 상세 어디서 눌러도 같은 찜이다. 찜은 추천에 관심 신호로 반영되고([맞춤 대기열 API](recommendation.md) "기록의 가중치": +0.4, 예전 관심 있어요와 같은 무게), 다시 보는 곳은 "찜한 활동"(내 프로필) 하나다.

- 진실의 원천은 참가 기록의 담은 방식 `BOOKMARKED`다. 따로 표를 두지 않았다: 찜은 이미 내 활동(홈의 찜 라벨, 참여 이력)과 캘린더 구독("찜만": 지원 마감일만 한가함으로, [캘린더 내보내기 API](calendar-feed.md))에 이어져 있고, 담은 방식이 하나라 "지원함이면서 찜"이 생기지 않는다(신청이 찜보다 강한 기록이다). 그래서 대기열에서 찜해도 내 활동에 찜으로 들어가고 캘린더 구독에 지원 마감일이 들어간다.
- 찜한 때는 그 기록 행의 `updated_at`이다(처음 담은 때 `savedAt`과 다르다: 캘린더에만 넣었다가 찜하면 찜한 때가 새로 된다). 추천의 감쇠 · 대기열의 "본 것" · 찜한 활동의 순서가 이것을 쓴다.

| 메서드 · 경로 | 하는 일 | 응답 |
| --- | --- | --- |
| PUT /v1/bookmarks/{activityId} | 찜하기 | 204 |
| DELETE /v1/bookmarks/{activityId} | 찜 취소 | 204 |
| GET /v1/bookmarks/me?size=&cursor= | 찜한 활동 한 쪽 | 200 |

`PUT /v1/bookmarks/{activityId}`(본문 없음) → 204

- 담지 않은 활동은 찜으로 담는다(`trackIds` 없음). 캘린더에만 넣은 활동은 찜으로 올린다(고른 구분 그대로). 이미 찜이면 그대로 204(찜한 때도 그대로).
- 지원함으로 담은 활동은 409 `ALREADY_APPLIED`(바꾸지 않는다. 지원함 ↔ 찜 바꾸기는 `PUT /v1/my-activities/{activityId}`).
- 없는 활동이거나 그 회원에게 열리지 않는 활동(숨긴 프로그램 · 연 사람 탈퇴)은 404. 링크 전용 프로그램의 활동은 받는다. 모집이 끝난 활동도 받는다.
- 찜하면 맞춤 대기열의 "관심 없어요"(`DISMISS`)와 "신청 취소"(`REMOVE`) 신호를 지운다. `PUT /v1/my-activities/{activityId}` `saveType: BOOKMARKED`도 같다(같은 찜이다). 반대로 대기열에서 "관심 없어요"를 남기면 찜을 지운다(예전 관심 있어요 · 관심 없어요가 서로를 지운 것과 같다).

`DELETE /v1/bookmarks/{activityId}` → 204

- 찜인 기록만 지운다(고른 구분도 함께). 찜이 아니거나(지원함 · 캘린더에만은 그대로) 없어도 204. 맞춤 대기열에 부정 신호를 남기지 않는다(관심이 사라질 뿐이다).
- `DELETE /v1/my-activities/{activityId}`로 찜을 빼도 같은 찜 취소다.

`GET /v1/bookmarks/me?size=20&cursor=`

```json
{
  "items": [
    {
      "activity": {"id": "…db", "name": "클라우드 컨퍼런스 2026", "recruitmentStatus": "OPEN", "…": "공개 목록의 항목과 같은 칸"},
      "program": {"id": "…c6", "name": "클라우드 컨퍼런스", "kind": "CONFERENCE", "…": "프로그램 응답 그대로"},
      "fields": [{"id": "…aa", "name": "클라우드"}],
      "bookmarkedAt": "2026-11-17T03:12:45.12Z"
    }
  ],
  "nextCursor": "MjAyNi0xMS0xN1QwMzoxMjo0NS4xMlp8…",
  "totalCount": 12
}
```

| 칸 | 뜻 |
| --- | --- |
| `items[].activity` · `program` · `fields` | 맞춤 대기열 항목의 같은 칸과 같은 모양이다. 화면은 대기열 카드나 목록 줄 부품을 그대로 쓴다 |
| `items[].bookmarkedAt` | 찜한 때 |
| `nextCursor` | 다음 쪽을 부를 때 `cursor`로 그대로 보낸다. `null`이면 마지막 쪽 |
| `totalCount` | 보이는 찜한 활동의 전체 수 |

- 찜한 때의 최근 순(같으면 활동 id 역순)이다. 맞춤 대기열과 같은 판정으로 숨긴 프로그램 · 연 사람이 탈퇴한 프로그램의 활동은 뺀다(링크 전용 프로그램의 활동은 남는다). 모집이 끝난 활동도 남는다(`activity.recruitmentStatus`로 가린다).
- `size` 1~100(기본 20). 범위 밖이나 읽을 수 없는 `cursor`는 400. 비로그인은 401.
- `GET /v1/my-activities?status=BOOKMARKED`도 찜을 주지만 내 활동 모양(상태 · 다음 일정)이고 순서가 다르다. "찜한 활동" 화면은 이 목록을 쓴다.
- 묶음 끝 화면의 "이번 묶음에서 찜한 활동"은 대기열 응답의 `items[].bookmarked`로 고른다.

#### 옛 길

합치기 전 주소는 지금 배포된 클라이언트가 바로 죽지 않게 새 찜으로 이어 두었다(자세히는 [맞춤 대기열 API](recommendation.md) "옛 길"). 새 화면은 쓰지 않는다.

| 옛 요청 | 지금 |
| --- | --- |
| `POST /v1/me/recommendation-signals` `{kind: "LIKE"}` | `PUT /v1/bookmarks/{activityId}`(지원함이면 409 대신 그대로 204) |
| `POST …` `{kind: "UNLIKE"}`, `DELETE /v1/me/recommendation-signals?kind=LIKE` | `DELETE /v1/bookmarks/{activityId}` |
| `GET /v1/me/liked-activities` | `GET /v1/bookmarks/me`와 같은 목록, `bookmarkedAt` 대신 `likedAt` |
| 대기열 `items[].liked` | `items[].bookmarked`와 같은 값 |

`PUT /v1/my-activities/{activityId}` `saveType: BOOKMARKED`는 옛 길이 아니다. 활동 상세의 지원함 · 찜 드롭다운이 계속 쓰는 같은 찜이다.

### 고른 구분

* 고를 수 있는 것은 지원할 때 고르는 구분(`mode: APPLY`, [활동 API](activity.md) "구분의 방식")의 항목이다. 골라 담기(`PICK`) 구분의 항목은 400이다(아무도 속하지 않는다). 호스트가 배정하는(`ASSIGN`) 구분의 항목은 호스트만 넣는다(아래 "호스트가 구분 정하기"): 지원자가 보내면 400이고, 이미 배정된 항목은 본문에 넣지 않아도 남는다(본문에 그대로 넣어도 된다).
* `trackIds`는 어느 담은 방식에서도 선택이다. 시안은 지원함을 누를 때 고르지 않았으면 드롭다운을 열어 주지만 "선택 안 함"이 있고 찜은 묻지 않는다. 서버는 고르지 않은 담기를 막지 않는다.
* PUT은 전체 바꾸기다: `trackIds`를 빼면 빈 목록이다(고른 구분을 모두 지운다). 담은 방식만 바꿀 때도 지금의 `trackIds`를 함께 보낸다.
* 그 활동의 항목이 아닌 id, 한 묶음에서 둘 이상 고른 것은 400이다(`detail`에 `trackIds`).
* 앱 참여 신청(대기 · 확정)의 "지원할 때 고름" 항목을 바꾸는 담기 · 다시 신청(계약 02 "지원할 때 고른 트랙은 모집 마감 전까지 지원자가 바꿀 수 있습니다. 그 뒤에는 호스트만 바꿉니다"): 모집이 끝났으면(`recruitmentStatus` `CLOSED`, 닫은 활동 포함) 409 `TRACK_CHANGE_CLOSED`(호스트는 `PUT …/participants/{userId}/tracks`로 바꾼다), 팀으로 낸 신청이면 409 `TEAM_APPLICATION`, 확정된 사람이 정원이 찬 트랙으로 바꾸면 409 `TRACK_FULL`. 같은 항목을 그대로 보내는 담기는 언제나 된다. 본인 기록(바깥 신청 활동)과 거절된 신청은 보지 않는다. 같은 id를 두 번 보내면 하나로 본다. 다섯 개(묶음 수의 한도)를 넘으면 400이다.
* 응답의 `trackIds`는 묶음 순서다(보낸 순서가 아니다).
* 관리자가 항목이나 묶음을 지우면 그 선택만 사라진다(그 묶음은 고르지 않은 것이 된다). 기록의 나머지는 그대로다.

### 단계 기록

* 대상은 내가 고른 구분으로 해석한 일정 가운데 상태 선택지가 있는 일정이다(선택지는 선발 과정의 일정에만 달 수 있다, [활동 API](activity.md) "상태 선택지").
* `PUT /v1/stage-records/{scheduleId}` `{"statusOptionId": "…"}`: 그 일정의 선택지 하나를 남기거나 바꾼다. 통과 버튼은 `kind`가 `PASSED`인 선택지를, 탈락 버튼은 `FAILED`인 선택지를 찾아 보낸다(시안 ㉖: 버튼 이름은 고정이고 선택지는 종류로 찾는다). 관리자가 더한 `OTHER` 선택지(예비 합격 등)도 같은 요청으로 남긴다.
* `DELETE /v1/stage-records/{scheduleId}`: 기록을 지워 대기로 되돌린다. "아직 몰라요"는 기록이 없는 상태라 요청이 없다.
* 일정 날짜와 관계없이 남길 수 있다(발표 전에 결과를 안 경우). 순서도 묻지 않는다(뒤 단계부터 남겨도 된다).
* 운영자가 고친 선택지 이름(`label`)은 기록에 그대로 반영된다(응답의 `record.label`은 지금 이름). 종류(`kind`)는 고른 사람이 있으면 바뀌지 않고, 고른 사람이 있는 선택지와 일정은 지워지지 않는다(아래 "저장"). 그래서 남긴 기록의 뜻은 운영자의 고치기로 바뀌지 않는다.

### 끝난 활동과 되돌리기

끝난 활동은 따로 저장하지 않는다. 탈락(`FAILED` 선택지) 기록이 있으면 그 활동은 끝난 활동이고(아래 `status: ENDED`, `endReason: FAILED`), 시안 ㉖-d2 토스트의 "되돌리기"는 그 기록을 지우는 것이다(`DELETE /v1/stage-records/{scheduleId}`). 지우면 원래 상태로 돌아온다. 다른 선택지로 바꿔도(PUT) 같다.

## 구분 해석과 기록

내 활동의 값(장소 · 기간 · 일정)은 고른 구분으로 해석한 것이다([활동 API](activity.md) "해석 규칙"). 서버는 그 규칙을 `Activity.resolve` 한 벌로 구현했고 문서의 예제 A · B 표와 같은 결과를 내는 것을 확인했다. 응답의 `resolved`가 그 결과다. 고르지 않았으면 활동의 기본값 그대로다.

단계 기록은 일정 id에 붙는다. 그래서 고른 구분이 바뀌면 기록이 붙은 일정이 해석 결과에서 빠질 수 있다. [활동 API](activity.md)가 남긴 두 문제를 이렇게 정했다(#104).

* 항목을 고르면 대신당한 기본 일정의 기록: 지우지도 옮기지도 않는다. 기록은 그 기본 일정에 붙은 채 남고, 해석 결과에 그 일정이 없는 동안 계산과 응답에서 뺀다.
* 항목을 바꾸면 이전 항목 일정의 기록: 같다. 그 항목 일정에 붙은 채 남고 응답에서 빠진다.
* 다시 그 일정이 해석 결과에 들어오면(항목을 되돌리거나 선택을 풀면) 기록이 그대로 다시 보인다.
* 해석 결과에 없는 일정에는 기록을 남길 수 없다(409 `STAGE_NOT_IN_MY_SCHEDULES`). 지우기는 된다.
* 옮기지 않는 까닭: 대신하는 일정은 기본 일정의 선택지를 물려받지 않아 짝이 맞는 선택지가 없을 수 있고, 캠퍼스를 바꾼 사람의 면접 결과를 새 캠퍼스의 면접에 옮겨 적으면 사용자가 남기지 않은 기록이 생긴다.
* 결과: 구분을 바꾸면 탈락 기록이 숨어 끝난 활동이 선발 중으로 돌아올 수 있다. 고른 구분의 일정에는 아직 남긴 결과가 없으므로 그렇게 둔다.

## 계산하는 것

응답을 만들 때 정하고 저장하지 않는다. 기준 시각은 요청을 받은 때의 서울(Asia/Seoul) 벽시계 시각을 분까지 자른 것이다([활동 API](activity.md) "모집 상태"와 같다. 서버나 DB의 시간대와 상관없다). 시각이 없는 날짜는 시작이면 그날 00:00, 끝이면 그날 23:59로 본다.

### 선발 진행 `selectionStatus`

지원함으로 담은 활동에만 있다(찜 · 캘린더에만은 null). 선발 단계는 해석된 일정 가운데 `phase`가 `SELECTION`인 것이고 그 순서다.

| 값 | 뜻 |
| --- | --- |
| `FAILED` | 탈락(`FAILED` 종류)으로 남긴 단계가 있다 |
| `REMAINING` | 선발 단계가 남았다. 결과를 묻는 단계가 하나도 없는 선발도 여기다(아래) |
| `DONE` | 선발 단계를 모두 통과로 남겼다(남은 단계가 없다). 선발 단계가 아예 없는 활동도 `DONE`이다 |

묻는 단계는 `PASSED` 선택지가 있는 선발 단계이고, 묻지 않는 단계는 그 밖의 선발 단계(시험 날 · 설명회처럼 결과가 나오지 않는 날)다. 시안 ㉖ "그 단계에 PASSED 종류 상태가 없으면 묻지 않습니다".

남은 단계는 마지막으로 통과(`PASSED`)를 남긴 단계 뒤의 단계 가운데 다음에 드는 것이다. 통과를 남긴 단계의 앞 단계는 기록이 없어도 지나간 것으로 본다(뒤 단계를 통과했으면 앞 단계도 통과했다).

* 통과가 아닌 기록(`OTHER`)이 있는 단계: 남은 단계다(예비 합격은 아직 결과를 기다린다).
* 기록이 없는 묻는 단계: 남은 단계다. 날짜가 지나도, 다음 단계나 활동 기간이 시작돼도 사용자가 통과를 남겨야 지나간다(㉖-c "면접이 시작됐어요. 서류는 통과로 표시할까요?": 다음 단계가 시작돼도 앞 단계를 스스로 통과시키지 않고 묻는다).
* 기록이 없는 묻지 않는 단계: 날짜로 지나간다. 끝(`to`, 없으면 `from`)의 분이 지나기 전까지만 남은 단계다. 글자 날짜만 있는 단계는 남은 단계로 치지 않는다(지나갔는지 정할 수 없고 사용자가 남길 수도 없다).

그래서 `DONE`은 "마지막 묻는 단계에 통과를 남겼고 그 뒤의 묻지 않는 단계도 날짜가 지났다"는 뜻이다. 날짜만으로 `DONE`이 되는 길은 없다.

* **묻는 단계가 하나도 없는 선발**(선발 단계는 있는데 어느 단계에도 `PASSED` 선택지가 없음): 통과를 남길 길이 없으므로 날짜가 모두 지나도 `REMAINING`(선발 중)으로 남는다. 결과를 남기지 않았으면 참가자가 아니다. 기간이 끝나면 `ENDED`지만 참가자가 아니라 프로필의 지난 활동에 오르지 않는다. 푸는 길은 관리자가 결과가 나오는 일정에 `PASSED` 선택지를 다는 것이다([활동 API](activity.md) "상태 선택지").
* **결과를 남기지 않은 채 활동 기간이 시작된 지원함**: 선발 중으로 남는다(참여 중이 아니다). 아래 "화면 상태".
* **고르지 않은 묶음에 선발 일정이 든 일정그룹의 항목이 있는 활동**(지원할 때 고르는 구분의 항목 일정이나 `scheduleGroups`에 선발 일정이 있는데 그 구분을 고르지 않고 담음): 어떤 선발 단계를 거치는지 정해지지 않았으므로 그 묶음을 고를 때까지 선발 중이다(추천안으로 정함). 그 묶음의 항목 가운데 일부만 선발 일정을 가져도 같다.

`currentStageId`는 남은 단계 가운데 첫 단계의 일정 id다(`status`가 `SELECTING`일 때만). 화면의 "선발 중" 라벨(현재 단계 이름)과 결과 질문의 대상이다. 묻는 단계가 없는 선발에서 날짜가 모두 지났거나 고르지 않은 묶음 때문에 선발 중이면 남은 단계가 없어 null일 수 있다(화면은 단계 이름 없이 "선발 중"). 첫 선발 단계가 시작하기 전의 "지원" 단계(모집 마감 전)는 일정이 아니라 화면이 `activity.recruitment`로 그린다.

### 선발 단계 묶기

활동 상세의 선발 과정 카드(진행 막대와 날짜 목록, dearby-contracts "선발 단계")는 단계 하나에 진행 일시와 발표 예정일이 함께 있다. 묶는 법은 활동에 따라 둘이고 응답 모양은 같다.

* **선발 단계를 적은 활동**(`selectionStages`, [활동 API](activity.md) "선발 단계"): 일정이 가리키는 단계와 역할(`stage`)로 묶는다. 단계의 `id` · `name`은 적은 단계의 것이다. `steps`는 그 사람의 진행 일시(0개나 1개), `announcement`는 발표 예정일이다. 그 사람(고른 항목)에게 일정이 없고 다른 항목에는 있는 단계는 목록에 없고(건너뛴다), 어느 항목에도 일정이 없는 단계는 `steps`가 비고 `announcement`가 null이다(날짜 미정).
* **적지 않은 활동**(지금까지의 활동): 아래처럼 일정의 순서와 발표로 읽는 일정으로 묶는다(`SelectionStage.of`). 캘린더 내보내기의 "지금 단계"와 같은 규칙이다.

* 선발 일정 가운데 **발표**가 단계를 끝맺고, 그 밖의 선발 일정은 **진행**(시험 날, 면접 기간, 접수 마감)이다. 발표를 읽는 법은 둘이다(`Activity.announcesByTitle`).
  * **통과 선택지로**: 선발 일정 어디에든 통과 선택지(`PASSED`)를 단 활동, 앱 참여 활동. 통과 선택지가 있는 선발 일정이 발표다(관리자가 발표를 정했다).
  * **제목으로**(2026-11-23): 바깥에서 지원하는 활동(`EXTERNAL`)이 선발 일정 어디에도 통과 선택지를 달지 않았으면, 제목이 발표 · 결과를 말하는 선발 일정이 발표다. 띄어쓰기 · 대소문자를 보지 않고 "발표" · "합격" · "결과" · "선정" · "announce" · "result"가 들어 있으면 발표다. 발표를 하는 자리("발표 심사" · "발표 평가" · "발표회" · "발표 대회" · "중간 발표")와 "결과물"은 그 말을 빼고 본다("서면 심사 결과 발표"는 발표, "발표 심사"는 진행). 수집한 활동은 통과 선택지 없이 들어오므로, 통과 선택지로만 읽으면 모든 선발 일정이 발표 없는 한 단계로 몰려 카드 한 줄에 날짜가 다 붙었다. 날짜만 있는지(시각 없음)는 보지 않는다: 수집한 활동은 접수 · 면접도 거의 날짜만이라 가르지 못한다.
* 선발 일정을 순서대로 보며 진행 일정을 모으다가 발표를 만나면 거기까지가 한 단계다. 진행 없이 발표만 있어도 한 단계다(서류).
* 끝에 발표 없이 남은 진행 일정들은 발표가 없는 한 단계다.
* **제목으로 읽을 때는 진행 일정이 단계마다 하나까지다**(2026-11-23): 진행이 이어지면 앞 진행은 발표 없는 한 단계다("HRD-Net 수강신청" 뒤에 "인성검사"면 두 단계). 화면(웹 · iOS · Android)은 단계 줄의 제목으로 단계 이름만 쓰고 진행 일정들의 날짜를 " · "로 잇기 때문에, 한 단계에 진행이 여럿이면 둘째부터는 제목 없이 날짜만 보인다. 그래서 단계를 적은 활동(단계마다 진행 하나)처럼 일정마다 제목이 있는 줄이 되게 한다. 통과 선택지로 읽는 활동은 지금처럼 진행 여럿을 한 단계에 모은다(관리자가 발표를 정한 묶음).
* 단계의 `id`는 그 단계의 마지막 일정(발표, 없으면 마지막 진행 일정)의 id다. `name`은 첫 진행 일정의 제목이고 진행이 없으면 발표의 제목이다. 단계 이름을 따로 저장하지 않으므로 관리자는 진행 일정의 제목을 단계 이름으로 적는다("코딩테스트", 그 발표는 "코딩테스트 발표").
* 이 묶기는 저장하지 않고 읽을 때마다 계산한다. 단계를 적지 않은 활동의 단계 `id`는 어디에도 저장되지 않는다(본인 기록은 일정 id에, 호스트의 단계 결과는 활동 id 하나에 붙는다, 아래 "선발 결과 발표"). 그래서 묶는 법이 바뀌어 단계 수가 달라져도 남긴 기록은 그대로다.

| 일정(순서대로) | 통과 선택지 | 단계 |
| --- | --- | --- |
| 서류 | 있음 | 서류(발표만) |
| 코딩테스트 | 없음 | 코딩테스트(진행 + 발표) |
| 코딩테스트 발표 | 있음 | ↑ |
| 면접 | 없음 | 면접(진행 + 발표) |
| 최종 발표 | 있음 | ↑ |

통과 선택지를 하나도 달지 않은 바깥 활동(제목으로):

| 일정(순서대로) | 읽기 | 단계 |
| --- | --- | --- |
| 초록 접수 마감 | 진행 | 초록 접수 마감(진행 + 발표) |
| 초록 심사 결과 발표 | 발표 | ↑ |
| 논문 접수 마감 | 진행 | 논문 접수 마감(진행 + 발표) |
| 서면 심사 결과 발표 | 발표 | ↑ |
| 발표 심사 | 진행 | 발표 심사(진행만) |
| 시상식 참석 확인 | 진행 | 시상식 참석 확인(진행만) |

### 선발 과정 `selection`

내 활동 응답(`GET /v1/my-activities` · `/v1/my-activities/{activityId}` 등)의 `selection`은 고른 구분으로 해석한 선발 일정을 단계로 묶고 단계마다 내 상태를 붙인 것이다. 홈 · 내 활동 목록의 가로 진행 막대가 쓴다.

```json
"selection": {
  "stages": [
    {"id": "a3d9…", "name": "서류", "steps": [],
     "announcement": {"scheduleId": "a3d9…", "title": "서류", "from": {"date": "2026-11-07", "time": null}, "to": null, "dateLabel": null},
     "status": "PASSED"},
    {"id": "9404…", "name": "코딩테스트",
     "steps": [{"scheduleId": "7ac6…", "title": "코딩테스트", "from": {"date": "2026-11-15", "time": "14:00"}, "to": {"date": "2026-11-15", "time": "16:00"}, "dateLabel": null}],
     "announcement": {"scheduleId": "9404…", "title": "코딩테스트 발표", "from": {"date": "2026-11-19", "time": null}, "to": null, "dateLabel": null},
     "status": "CURRENT"},
    {"id": "c6ac…", "name": "면접", "steps": ["…"], "announcement": {"…": "…"}, "status": "UPCOMING"}
  ],
  "currentStageId": "9404…",
  "awaitingResult": true,
  "next": {"kind": "ANNOUNCEMENT", "scheduleId": "9404…", "at": {"date": "2026-11-19", "time": null}}
}
```

| 칸 | 뜻 |
| --- | --- |
| `stages[].status` | `PASSED`(지나간 단계) · `CURRENT`(지금 단계) · `UPCOMING`(남은 단계) · `FAILED`(탈락을 남긴 단계). 지원함이 아니면(찜 · 캘린더에만) null |
| `currentStageId` | 지금 단계의 `id`. 없으면 null |
| `awaitingResult` | 지금 단계의 진행 일정이 모두 지나 발표만 남았는지("결과를 기다리고 있어요"). 진행이 없는 단계(서류)는 처음부터 true다 |
| `next` | 지금 단계에서 다음에 올 날짜: 아직 지나지 않은 첫 진행 일정(`STEP`), 없으면 발표(`ANNOUNCEMENT`). 날짜를 모르면 null. 발표 날짜가 지났는데 결과를 남기지 않았으면 지난 날짜가 그대로 온다 |

* 지금 단계는 `currentStageId`(위 "선발 진행")의 일정이 든 단계다. 그 앞 단계는 `PASSED`, 뒤는 `UPCOMING`이다. 통과를 남긴 단계의 앞 단계는 기록이 없어도 `PASSED`다.
* 앱 참여 신청의 대기(`approvalStatus: PENDING`)는 단계 기록이 없어 날짜로 본다: 지나지 않은 일정이 있는 첫 단계가 지금 단계다.
* 탈락을 남긴 단계는 `FAILED`, 그 뒤 단계는 `UPCOMING`이다(화면이 흐리게 둔다). 이때 `currentStageId` · `next`는 null이다. 앱 참여 신청의 거절은 어느 단계에서 끝났는지 서버가 모른다(`approvalStatus: REJECTED`만 온다).
* 선발을 모두 지났으면(`selectionStatus: DONE`) 모든 단계가 `PASSED`다. 확정된 참가자에게 선발 과정을 보이지 않는 것은 화면이 `status`로 정한다.
* 선발 일정이 없는 활동은 `stages`가 빈 목록이다. 단계가 하나뿐이면 화면은 막대 없이 "승인 대기"만 보인다(계약).

### 활동의 타임라인

`GET /v1/activities/{activityId}/timeline?trackIds=`

활동 상세의 선발 과정 카드와 일정 카드의 재료를 고른 구분 조합으로 계산해 준다(dearby-contracts "트랙마다 다른 선발 과정"의 "트랙을 골라야 일정이 보입니다"). 토큰 없이 부르고, 토큰이 있으면 내 구분과 진행 상태가 붙는다.

| 쿼리 | 뜻 |
| --- | --- |
| `trackIds` | 고른 구분 항목(쉼표로 여러 개, 묶음마다 하나). 빼면 내 참가 기록의 구분으로 계산한다(담지 않았거나 토큰이 없으면 아무것도 고르지 않은 것). `trackIds=`(빈 값)은 아무것도 고르지 않은 것이다. 이 활동에 없는 id는 무시한다. UUID가 아니면 400 |

```json
{
  "activityId": "783d…",
  "trackChoice": {
    "required": true,
    "groups": [{"id": "9290…", "label": "REGION", "name": "캠퍼스", "icon": null, "tracks": [{"id": "4076…", "name": "서울"}, {"id": "ba6f…", "name": "대전"}]}],
    "trackIds": ["4076…", "22fe…"],
    "myTrackIds": ["4076…", "22fe…"],
    "mine": true
  },
  "datesHidden": false,
  "selection": {"stages": ["위 selection의 stages와 같은 모양"], "currentStageId": "a3d9…", "awaitingResult": true, "next": {"…": "…"}},
  "period": {"from": {"date": "2026-12-16", "time": null}, "to": {"date": "2027-04-15", "time": null}},
  "schedules": ["활동 일정(phase ACTIVITY)만, 활동 응답의 일정과 같은 모양"]
}
```

| 칸 | 뜻 |
| --- | --- |
| `trackChoice.required` | 이 활동의 일정이 구분에 따라 갈리는지 |
| `trackChoice.groups` | 골라야 하는 구분과 그 항목. **지원할 때 고르는 구분 가운데 일정을 적은 구분만**이다: 일정그룹에 붙인 항목(항목 일정 `overrides.schedules`, 여러 항목을 붙인 `scheduleGroups`)이나 활동 기간을 덮어쓴 항목이 하나라도 있는 묶음. 장소 · 참여비만 다른 구분, 골라 담기 구분, 호스트가 배정하는 구분은 묻지 않는다. 항목마다 `mode`(늘 `APPLY`)가 실린다 |
| `trackChoice.trackIds` | 이번 응답을 계산한 항목(묶음 순서). 기기에 기억해 둔 값이 지워진 항목이면 여기에 없다 |
| `trackChoice.myTrackIds` | 내 참가 기록이 고른 구분(지원함 · 찜 · 캘린더에만 모두). 담지 않았거나 토큰이 없으면 null |
| `trackChoice.mine` | 이번 응답이 내 구분으로 계산한 것인지. `groups`의 구분에서 고른 항목이 내 것과 같으면 true이고, 그때는 내 구분 전부로 계산한다 |
| `datesHidden` | `groups`의 구분을 다 고르지 않았다. 날짜를 주지 않는다 |
| `selection` | 선발 단계. `mine`이 true이고 지원함으로 담았을 때만 `status` · `currentStageId` · `awaitingResult` · `next`가 채워진다(다른 구분을 둘러볼 때는 내 진행 상태를 주지 않는다) |
| `period` | 고른 구분으로 해석한 활동 기간(개강 · 수료). `datesHidden`이면 null |
| `schedules` | 고른 구분으로 해석한 활동 일정. `datesHidden`이면 빈 목록. 접속 링크(`onlineUrl`)는 고른 구분과 상관없이 내 참가 기록으로 볼 수 있을 때만 실리고, 링크가 있는지는 `online`이다([활동 API](activity.md) "접속 링크 공개") |

* `datesHidden`이 true면 `selection.stages`는 단계의 이름만 준다. 선발 단계를 적은 활동은 적은 단계 모두이고 `steps`는 빈 목록, `announcement`는 null이다. 적지 않은 활동은 지금까지 고른 항목으로 묶은 단계이고 `steps` · `announcement`의 `from` · `to` · `dateLabel`이 모두 null이다. 화면은 "트랙을 고르면 일정을 볼 수 있어요"와 고르기를 보이고, 고른 뒤 `trackIds`를 붙여 다시 받는다.
* 호스트가 배정하는 구분의 일정은 배정받은 사람의 내 구분으로 계산할 때(`mine`) 더해진다. 배정받기 전에는 공통 일정만이다(계약 "아직 배정받지 않은 참가자는 공통 항목만"). `trackIds`에 그 구분의 항목을 넣어 미리 볼 수는 있다.
* `groups`가 비어 있으면(`required: false`) 고르기를 건너뛰고 공통 일정을 바로 준다. 구분이 여럿이어도 일정을 적은 구분만 묻는다.
* 일정 카드: 개강은 `period.from`, 수료는 `period.to`, 정규 일정은 `schedules` 가운데 `repeat`가 있는 일정이다. "매주 월~금 10:00 ~ 18:00" 같은 글은 화면이 `repeat`(`frequency` · `interval` · `weekdays` …, [활동 API](activity.md) "반복")와 `from.time` · `to.time`으로 짓는다. 반복이 없는 일정은 날짜 줄이다.
* 없는 활동이거나 부르는 사람에게 열리지 않는 활동이면 404다(활동 상세와 같다).
* 다른 트랙의 일정 가리기(V71, [활동 API](activity.md) "트랙 설정"): 가리기를 켠 구분에서 확정된 참가자는 `trackIds`로 다른 항목을 보내도 내 항목으로 계산한다. 방문자와 지원자는 그대로 골라 본다(D-54).
* 활동 응답(`GET /v1/activities/{id}`)의 `schedules` · `trackGroups`는 그대로다(관리 화면과 [활동 API](activity.md) "표시 규칙"이 쓴다). 상세 화면의 두 카드는 이 주소를 쓴다.

계약의 "트랙마다 다른 선발 과정"을 나타내는 범위(V57 뒤):

| 계약 | 서버 | 됨 |
| --- | --- | --- |
| 선발 단계(순서와 이름) | 활동의 `selectionStages` | 된다(5단계까지). 안내 글은 없다 |
| 일정그룹과 붙인 트랙("그리고" · "또는" · 모두) | 기본 일정 `schedules`, 항목 하나 `overrides.schedules`, 둘 이상 `scheduleGroups` | 된다 |
| 합치는 법은 더하기 | `Activity.resolve` | 된다 |
| 같은 단계의 같은 일정이 한 사람에게 둘이면 저장할 때 알림 | 400 `schedules.stage` | 된다(경고가 아니라 막는다) |
| 단계 건너뛰기, 날짜 미정 단계 | 위 "선발 단계 묶기" | 된다 |
| "지원할 때 고름"인 구분의 트랙만 선발 일정의 그룹에 | 400 `scheduleGroups.trackIds` | 된다. 활동 일정의 그룹에는 호스트가 배정하는 구분의 항목도 붙인다 |
| 트랙을 골라야 일정이 보임, 일정이 적힌 구분만 묻기 | `trackChoice` · `datesHidden` | 된다 |
| 트랙마다, 단계마다 따로 결과 발표 | 앱 참여 활동은 아래 "선발 결과 발표"(바깥 신청은 사용자가 스스로 남긴다) | 된다(V60) |
| 모집 마감 뒤 트랙 옮기기 막기 | 앱 참여 신청은 409 `TRACK_CHANGE_CLOSED`(호스트는 옮긴다) | 된다(지원자 쪽). 선발 과정을 나눈 구분에서 확정 전 호스트가 옮기는 것은 막지 않는다 |

### 호스트가 구분 정하기

`PUT /v1/activities/{activityId}/participants/{userId}/tracks` `{"trackIds": ["…"]}` → 200 `{"userId": "…", "trackIds": ["…"]}`

* 운영자이거나 그 활동에서 `participant.decide`가 있어야 한다(없으면 403). 앱 참여 신청이 있는 사람만 정할 수 있다(없으면 404 `APPLICATION_NOT_FOUND`). 바깥에서 지원하는 활동(`EXTERNAL`)의 본인 기록은 호스트가 바꾸지 않는다.
* 골라 담기가 아닌 구분의 항목을 묶음마다 하나까지 보낸다. 보내지 않은 구분은 비운다(통째로 바꾼다). 이 활동의 항목이 아니거나 골라 담기 구분의 항목, 한 묶음에서 둘 이상이면 400이다.
* 호스트가 배정하는 구분(`ASSIGN`)은 이 주소로만 정해진다. 지원할 때 고르는 구분의 항목을 호스트가 바꿀 때도 쓴다.
* 참가자에게 알림은 아직 보내지 않는다.
* 지금 항목은 신청자 목록 · 한 사람의 `trackIds`로 읽는다(V60 뒤, 아래 "선발 결과 발표").

### 화면 상태 `status`

| 값 | 뜻 | 조건 |
| --- | --- | --- |
| `PARTICIPATING` | 참여 중 | 지원함, `selectionStatus`가 `DONE`, 활동 기간이 시작됨 |
| `WAITING` | 대기 중 | 지원함, `DONE`, 활동 기간이 시작되지 않음(시작을 모르는 활동 포함) |
| `SELECTING` | 선발 중 | 지원함, `REMAINING` |
| `AWAITING_CONFIRMATION` | 확인 기다리는 중 | 호스트가 연 활동에 "참여했어요"로 낸 참여 확인 요청이 대기 중(`confirmationRequest: true`, `approvalStatus: PENDING`, 위 "지난 활동 추가"). 활동 기간과 관계없이 이 값이다(2026-11-18 더함) |
| `BOOKMARKED` | 찜 | 찜 |
| `ENDED` | 끝남 | 지원함이고 `FAILED`이거나, 지원함 · 찜이고 활동 기간이 끝남 |

* 활동 기간은 해석된 `period`다. 시작됨: `from`을 알고 지금이 그 분이거나 지났다. 끝남: `to`를 알고 그 분이 지났다. **끝을 모르는 활동은 끝나지 않는다**(시작만 아는 활동은 참여 중으로 남는다. 관리자가 끝을 넣는다).
* 캘린더에만 넣은 활동은 내 활동이 아니라 `status`가 null이다.
* `endReason`(`ENDED`일 때만): `FAILED`(탈락으로 남김. 그 기록을 지우면 되돌아간다) · `PERIOD_OVER`(활동 기간이 끝남). 둘 다면 `FAILED`다.
* "참여 중"을 활동 기간 시작만으로 정하지 않는다. 시안 ① 설명은 "참여 중(활동 기간이 시작됨) → 활동 대기 중(선발을 모두 통과했고 활동 시작 전) → 선발 중(선발 단계가 남음)"이라 적는데, 결과를 남기지 않은 지원자를 기간이 시작됐다고 참여 중으로 올리면 사용자가 남기지 않은 참여를 서버가 만든다. 그래서 세 상태를 한 줄기로 읽어 대기 중과 같은 조건(남은 선발 단계 없음)에 기간 시작을 더했다. 결과를 남기지 않은 활동은 기간이 시작돼도 선발 중이고 질문이 남는다.
* 순서는 열거 순서다: 참여 중 → 대기 중 → 선발 중 → 확인 기다리는 중 → 찜 → 끝남(시안 ① "참여 중 → 활동 대기 중 → 선발 중", "찜은 … 선발 중 뒤").
* `AWAITING_CONFIRMATION`(2026-11-18): 참여 확인 요청이 선발 중(`SELECTING`)이나 끝남(`ENDED`)에 섞여 홈의 "지원 중"에 들던 것을 서버에서 가른다. `selectionStatus`는 `REMAINING`(아직 확정이 아니다), `endReason` · `currentStageId`는 null, `selection.stages`는 단계만 있고 `status`가 모두 null이다(선발 과정에 서지 않는다). `date`는 활동 시작일(모르면 끝)이다. `status=SELECTING`으로 거르면 빠지고, 필요하면 `status=AWAITING_CONFIRMATION`을 함께 보낸다. 캘린더 구독에는 선발 단계를 내지 않는다. 확인되면 참가자(`WAITING` · `PARTICIPATING` · `ENDED`), 거절되면 `ENDED`(`endReason: FAILED`)다.

### 참가자

참가자 = 지원함이고 `selectionStatus`가 `DONE`이다. 화면 상태로는 `WAITING` · `PARTICIPATING`, 그리고 `ENDED`이면서 `endReason`이 `PERIOD_OVER`이고 `selectionStatus`가 `DONE`인 것(참가한 뒤 기간이 끝남)이다.

| 기록 | 참가자 |
| --- | --- |
| 찜, 캘린더에만 | 아니다 |
| 지원함, 선발 단계가 없음 | 그렇다(담은 때부터 대기 중) |
| 지원함, 고르지 않은 묶음에 선발 일정을 더하는 항목이 있음 | 아니다(선발 중, 고르면 다시 계산) |
| 지원함, 마지막 묻는 단계에 통과를 남김(그 뒤의 묻지 않는 단계는 날짜가 지남) | 그렇다 |
| 지원함, 묻는 단계에 결과를 남기지 않음(날짜가 지났거나 기간이 시작돼도) | 아니다(선발 중) |
| 지원함, 묻는 단계가 하나도 없는 선발 | 아니다(선발 중) |
| 지원함, 탈락을 남김 | 아니다(끝남, `endReason: FAILED`) |
| 지원함, 선발 중인 채 기간이 끝남 | 아니다(끝남, `selectionStatus: REMAINING`) |

* 응답에 따로 칸을 두지 않는다. 화면은 `status`로 그리고, 참가자를 고르는 서버 쪽(프로필의 두 섹션, 뒤 이슈의 참가자 목록 · 후기 자격)은 `ParticipationState.participant` 한 곳의 규칙을 쓴다.
* 수집한 활동의 참가는 본인 기록이다. 서버는 그 사람이 실제로 뽑혔는지 알지 못하고, 참가자라는 것은 "사용자가 그렇게 남겼다"는 뜻이다.

### 다음 일정 `next`

지나지 않은 것 가운데 가장 이른 것이다. `ENDED`면 null이고, 지나지 않은 것이 없어도 null이다.

```json
{"type": "SCHEDULE", "scheduleId": "a9ab…", "at": {"date": "2026-12-01", "time": "10:00"}}
```

| `type` | 무엇 | 지나지 않은 동안 |
| --- | --- | --- |
| `RECRUITMENT_START` | 모집 시작(`activity.recruitment.from`) | 그 분이 되기 전 |
| `RECRUITMENT_END` | 모집 마감(`activity.recruitment.to`) | 그 분까지 |
| `SCHEDULE` | 해석된 일정 하나(`scheduleId`, 날짜가 있는 것만) | 끝(`to`, 없으면 `from`)의 분까지. 시작해서 진행 중인 일정도 다음 일정이다 |
| `PERIOD_START` | 활동 시작(해석된 `period.from`) | 그 분이 되기 전 |
| `PERIOD_END` | 활동 끝(해석된 `period.to`) | 그 분까지 |

* 이른 순서는 시작 순간으로 정한다(마감과 끝은 그 순간). 같은 순간이면 위 표의 차례이고 일정끼리는 해석된 순서다.
* `at`은 그 일정의 `from`(마감 · 끝은 그 날짜와 시각)이고 시각을 모르면 `time`이 null이다. 화면의 D-day와 "4시간 19분 후"는 이 값으로 센다.
* 참여 중인 활동도 같은 규칙이다: 기간 안에 남은 일정이 있으면 그 일정이고 없으면 `PERIOD_END`다(시안 ① "참여 중은 종료 D-123").
* 반복 일정(#118)은 회차마다 따로 본다: 끝나지 않은 가장 이른 회차가 후보이고 `at`은 그 회차의 날짜와 시각이다(첫 회차가 아니다). 건너뛸 날은 빠진다. `scheduleId`는 일정의 id 그대로다. 아래 `date`의 "가장 최근에 지난 일정"은 지난 1년 안의 마지막 회차이고, 회차가 모두 그보다 오래됐으면 첫 회차(건너뛸 날은 뺀다)다.

### 참여 이력의 날짜 `date`

시안 ⑧-0: "활동 시작일(참여 중 · 끝남) 또는 다음 일정 날짜(대기 중 · 지원 · 찜) 오름차순". 늘 값이 있다.

| 상태 | 날짜 |
| --- | --- |
| 참여 중, 활동 기간이 끝난 활동 | 활동 시작일(해석된 `period.from`). 시작을 모르면 끝 날짜 |
| 탈락으로 남긴 활동 | 그 단계의 날짜. 그 날짜가 남긴 날보다 뒤이거나 글자 날짜만 있는 단계면 남긴 날(서울) |
| 그 밖(대기 중 · 선발 중 · 찜 · 캘린더에만) | `next`의 날짜. 다음 일정이 없으면 가장 최근에 지난 일정(모집 · 일정 · 기간)의 날짜, 날짜가 하나도 없는 활동은 담은 날(서울) |

## 지난 활동 추가

2026-11-17(dearby-contracts product/05-profile.md "지난 활동 추가", DECISIONS 같은 날 "지난 활동 추가", 02 "수집한 활동" · "수료" · "자격 확인"). Dearby를 쓰기 전에 참여한 활동도 활동 기록에 넣는다. 들어가는 곳은 내 활동(참여 이력)과 내 프로필 활동 기록의 "지난 활동 추가"다.

1. **찾기**: 끝난 활동 · 지난 기수까지 찾는다. `GET /v1/activities?q=…&includeEnded=true`([발견 API](discover.md) "검색"): 지난 3년 한도를 풀고 `q`를 활동 이름과 프로그램(시리즈) 이름에서 찾는다. 시리즈의 지난 기수는 같은 주소에 `programId=…&recruitmentStatus=CLOSED&includeEnded=true`다(따로 목록을 두지 않았다).
2. **"참여했어요"**: 고른 활동에 `PUT /v1/my-activities/{activityId}/attendance`. 아래 "참여했어요".
3. **목록에 없으면 등록 요청**: `POST /v1/past-activity-requests`. 적자마자 개인 기록으로 활동 기록에 섞여 나온다. 아래 "등록 요청과 개인 기록".

| 동작 | 요청 | 판정 |
| --- | --- | --- |
| 참여했어요 | `PUT /v1/my-activities/{activityId}/attendance` `{"completed": true, "trackIds": […]}`(본문 생략 가능) → 200 내 활동 | 로그인(본인) |
| 참여했어요 거두기(수집한 활동) | `DELETE /v1/my-activities/{activityId}/attendance` → 200 내 활동 | 로그인(본인) |
| 호스트: 참여 확인 요청 목록 | `GET /v1/activities/{id}/confirmation-requests?status=` → 200 `{items: [신청자], totalCount}` | 운영자 또는 `participant.view` |
| 호스트: 확인 · 거절 | `PUT /v1/activities/{id}/confirmation-requests/{userId}` `{"status": "APPROVED", "completed": true}` → 200 신청자 | 운영자 또는 `participant.decide` |
| 등록 요청 | `POST /v1/past-activity-requests` → 201 내 활동(개인 기록) | 로그인 |
| 내 등록 요청 | `GET /v1/past-activity-requests/me` → 200 `{items: [요청], totalCount}` | 로그인 |
| 고치기 · 지우기 | `PUT /v1/past-activity-requests/{id}` → 200 내 활동(개인 기록) · `DELETE …/{id}` → 204 | 로그인(내 요청) |
| 운영자: 요청 목록 | `GET /v1/past-activity-requests?status=&page=&size=` → 200 `{items: [요청], totalCount}` | 운영자 |
| 운영자: 이미 있는 활동에 잇기 | `POST /v1/past-activity-requests/links` `{"requestIds": […], "activityId": "…"}` → 200 `{items: [요청], totalCount}` | 운영자 |
| 운영자: 새 활동을 만들어 잇기 | `POST /v1/past-activity-requests/activities` `{"requestIds": […], …}` → 201 `{activity, requests}` | 운영자 |
| 운영자: 반려 | `PUT /v1/past-activity-requests/{id}/rejection` `{"reason": "…"}`(생략 가능) → 200 요청 | 운영자 |

### 참여했어요

`PUT /v1/my-activities/{activityId}/attendance`

```json
{"completed": true, "trackIds": ["4076…"]}
```

* `completed`: 수료했는지(빼면 false). 이벤트(프로그램 종류가 `ProgramMode.EVENT`)에 true면 409 `NOT_PROGRAM`. `trackIds`: 고른 구분(담기와 같은 규칙, 빼면 지금 고른 것 그대로). 본문을 통째로 빼도 된다.
* 모집이 끝난 활동, 지난 기수, 진행 중인 활동 모두 된다. 없는 활동은 404. 담기처럼 맞춤 대기열의 "신청 취소" 신호를 지운다.
* **수집한 활동(`joinMode: EXTERNAL`)**: 지원함으로 담고 **참가 확정**(본인 기록, `attendedAt`)으로 둔다. 선발 단계가 있어도 단계 결과를 남기지 않고 바로 참가자다(`selectionStatus: DONE`, 선발 막대는 모두 `PASSED`). 담지 않았거나 찜 · 캘린더에만이면 지원함으로 올린다. `completed: true`면 수료 본인 기록(`completion.recordedBy: SELF`)을 붙이고, false면 본인 기록 수료를 지운다. 다시 보내도 결과가 같다(`attendedAt`은 처음 누른 때 그대로).
* **호스트가 연 활동(`INSTANT` · `APPROVAL`)**: 본인이 확정을 만들 수 없어 **참여 확인 요청**을 낸다. 신청 칸을 같이 쓰는 대기 신청이고(`approvalStatus: PENDING`, `confirmationRequest: true`, `requestedCompletion`), 내 활동의 `status`는 `AWAITING_CONFIRMATION`("확인 기다리는 중")이다. 호스트가 확인하면 확정(`APPROVED`)된 참가자, 거절하면 `REJECTED`다.
  * 모집 중(`recruitmentStatus: OPEN`)인 활동은 409 `USE_APPLICATION`(참여 신청으로 한다). 대기 중인 보통 신청이 있으면 409 `APPLICATION_EXISTS`, 거절된 신청 · 요청이 있으면 409 `APPLICATION_REJECTED`. 이미 확정된 신청이면 그대로 200(수료는 호스트가 표시한다). 이미 낸 요청이면 고른 구분과 수료 여부만 바꾼다.
  * 요청 취소는 내 활동에서 빼기(`DELETE /v1/my-activities/{activityId}`)다.
  * 참여 확인 요청은 선발과 섞지 않는다(2026-11-18): 선발 단계에 서지 않아 선발 표시(409 `NOT_AT_STAGE`) · 발표 · 발표 미리 보기의 수 · 선발 결과 알림(`SELECTION_RESULT`)의 대상이 아니고, 기본 신청자 목록(승인 대기 목록)에서 빠지며, 팀 지원의 "이미 지원한 팀원" · 팀의 지원자 판정에도 세지 않는다. 정원을 보지 않고(이미 참여한 사람을 확인한다. 확인된 뒤에는 확정된 수에 든다), 지원서 질문도 묻지 않는다.
* 탈락 선택지를 단계 기록으로 남기면(`PUT /v1/stage-records/{scheduleId}`, `FAILED`) 참가 확정(`attendedAt`)을 거둔다. 담은 방식을 찜 · 캘린더에만으로 바꿔도 거둔다.

`DELETE /v1/my-activities/{activityId}/attendance`: 수집한 활동에서 참가 확정과 수료 본인 기록을 지운다. 지원함과 단계 기록은 남는다(단계 결과로 다시 계산한다). 호스트가 연 활동이면 409 `APP_JOIN_ACTIVITY`, 담지 않았으면 404 `MY_ACTIVITY_NOT_FOUND`.

**호스트 쪽**:

* `GET /v1/activities/{id}/confirmation-requests?status=`: 참여 확인 요청만 신청 순으로. `status`(`PENDING` · `APPROVED` · `REJECTED`)를 빼면 `PENDING`. 줄은 신청자 목록의 줄과 같다. 신청자 목록(`GET …/participants`)은 **확인을 기다리는 참여 확인 요청을 기본으로 뺀다**(2026-11-18, 선발 · 승인 대기와 섞지 않게). `includeConfirmationRequests=true`면 넣는다. 확인 · 거절된 요청은 기본 목록에도 나온다. 줄마다 `confirmationRequest`(참여 확인 요청인지)와 `requestedCompletion`(수료했다고 했는지)이 있다(신청자 한 사람 응답도 같다).
* `PUT /v1/activities/{id}/confirmation-requests/{userId}` `{"status": "APPROVED" | "REJECTED", "completed": true | false}`: 확인하면 확정된 참가자가 되고, `completed`(빼면 요청한 `requestedCompletion` 그대로)가 true이고 이벤트가 아니면 호스트 수료 표시(`recordedBy: HOST`)를 붙인다. 거절하면 수료 표시를 지운다. 확인 ↔ 거절은 오갈 수 있다. 참여 확인 요청이 아니거나 그 사람이 탈퇴했으면 404 `CONFIRMATION_REQUEST_NOT_FOUND`, `PENDING`은 400.
* 참여 확인 요청은 이 주소로만 결정한다(2026-11-18). 기존 승인 · 거절(`PUT …/participants/{userId}/approval`)과 팀 단위 결정(`PUT /v1/teams/{teamId}/approval`, 참여 확인 요청은 팀이 없어 실제로는 닿지 않는다)은 참여 확인 요청이면(대기 · 확인 · 거절 모두) 409 `USE_CONFIRMATION_REQUEST`다.
* 알림: 참여 확인 요청을 새로 내면 호스트에게 `CONFIRMATION_REQUESTED`, 확인 · 거절로 상태가 바뀌면 요청한 회원에게 `CONFIRMATION_RESULT`를 남긴다(아래 "알림"). 참여 확인 요청에는 `SELECTION_RESULT`를 보내지 않는다.

### 등록 요청과 개인 기록

`POST /v1/past-activity-requests`

```json
{"name": "코드잇 해커톤 2024", "organizationId": null, "organizationName": "코드잇", "kind": "HACKATHON",
 "from": "2024-03", "to": "2024-04", "url": "https://example.com/hackathon", "completed": false}
```

| 칸 | 규칙 |
| --- | --- |
| `name` | 필수, 한 줄 100자 |
| `organizationId` · `organizationName` | 조직(주최). 이미 있는 조직을 고르면 `organizationId`(확인된 조직, 없으면 404, 그때 이름을 함께 저장한다), 아니면 자유 글 `organizationName`(한 줄 100자). 둘 다 없으면 400 `organizationName` |
| `kind` | 프로그램 종류(`BOOTCAMP` · `CLUB` · `CONTEST` · `HACKATHON` · `STUDY` · `OTHER` · `CONFERENCE` · `MEETUP` · `LECTURE` · `WORKSHOP`) |
| `from` · `to` | 기간의 시작 · 끝 달(`yyyy-MM`). 시작은 1970-01부터 이번 달까지, 끝은 시작 이후 2년 뒤까지이고 빼면 아직 하는 중이다(끝나지 않는다) |
| `url` | 선택, https 500자 |
| `completed` | 수료했는지(빼면 false). 이벤트 종류에 true면 400 `completed` |

* 응답은 201과 **개인 기록**이다: 내 활동 한 줄과 같은 모양에 `kind: "PERSONAL"`(아래 "내 활동"의 칸). 저장하자마자 내 활동 목록 · 프로필의 활동 섹션 · 명함의 활동 기록에 섞여 나온다(본인과 명함을 받은 사람에게만, 공개 프로필 · 참가자 목록에는 없다).
* 고치기(`PUT …/{id}`, 같은 본문)는 활동에 이어지지 않은 내 요청만이다(이어졌으면 409 `PAST_ACTIVITY_LINKED`, 남의 요청 · 없는 요청은 404 `PAST_ACTIVITY_NOT_FOUND`). 상태는 그대로다(반려된 요청을 고쳐도 반려로 남는다). 지우기는 204(없어도 204)이고 이어진 요청을 지워도 그 활동의 참가 기록은 남는다.
* 내 요청 목록(`GET …/me`)은 이어진 것 · 반려된 것까지 최근에 적은 순으로 준다(요청 상태를 보이는 화면용).

요청(목록 · 운영자 응답의 항목):

```json
{"id": "9b1f…", "name": "코드잇 해커톤 2024", "organization": null, "organizationName": "코드잇", "kind": "HACKATHON",
 "from": "2024-03", "to": "2024-04", "url": "https://example.com/hackathon", "completed": false,
 "status": "PENDING", "activityId": null, "activity": null, "reason": null,
 "createdAt": "2026-11-17T05:12:00Z", "decidedAt": null,
 "requester": {"id": "94ea…", "handle": "doyun", "name": "도윤"}}
```

* `status`: `PENDING`(운영자가 보기 전) · `LINKED`(활동에 이어짐) · `REJECTED`(반려). `PENDING` · `REJECTED`인 요청이 개인 기록이다. `LINKED`는 개인 기록으로 나오지 않고 그 활동의 참가 기록이 대신한다.
* `organization`: 고른 조직 `{id, name}`(지금 이름, 지워졌으면 null). `activity`: 이은 활동의 요약(이어졌고 활동이 남아 있을 때). `requester`: 운영자 응답에만(요청한 회원의 계정 id와 지금 프로필의 핸들 · 닉네임, 프로필이 없으면 `null`).

**운영자**:

* 목록 `GET /v1/past-activity-requests?status=PENDING&page=0&size=20`: **먼저 적은 순**(대기 순)이다. `status`를 빼면 모두. 탈퇴한 회원의 요청은 빠진다. `page` 0부터, `size` 1~100(기본 20), 범위 밖은 400.
* 잇기 `POST /v1/past-activity-requests/links` `{"requestIds": ["…", "…"], "activityId": "…"}`: 같은 활동에 대한 여러 회원의 요청을 한 번에(100개까지) 잇는다. 요청마다 그 회원이 "참여했어요"를 누른 것과 같다: 수집한 활동이면 참가 확정 + (요청이 `completed`면) 수료 본인 기록, 호스트가 연 활동이면 호스트에게 참여 확인 요청(모집 중이어도 낸다). 이벤트에는 수료를 붙이지 않는다. 반려한 요청도 이을 수 있다. 하나라도 걸리면(없는 요청 404 `PAST_ACTIVITY_NOT_FOUND`, 이미 이어짐 409 `PAST_ACTIVITY_LINKED`, 그 회원의 기록이 이을 수 없는 상태 409 `APPLICATION_EXISTS` · `APPLICATION_REJECTED`) 아무것도 잇지 않는다. 없는 활동은 404.
* 새 활동을 만들어 잇기 `POST /v1/past-activity-requests/activities`:

```json
{"requestIds": ["9b1f…"], "programId": null, "organizationId": "6f1c…", "programName": "코드잇 해커톤",
 "name": "코드잇 해커톤 2024", "kind": "HACKATHON", "from": "2024-03", "to": "2024-04", "url": "https://example.com/hackathon"}
```

  `requestIds` 말고는 모두 선택이고 비우면 첫 요청의 값이다. `programId`(시리즈)를 주면 그 프로그램에 활동을 더하고, 아니면 `organizationId`(없으면 첫 요청이 고른 조직, 그것도 없으면 400 `organizationId`)가 여는 공개 프로그램(이름 `programName`, 없으면 활동 이름)을 함께 만든다. 활동은 바깥 신청(`EXTERNAL`), 기간은 시작 달 1일 ~ 끝 달 말일, `url`은 활동의 공식 링크(`officialUrl`)다. 만든 뒤 위 "잇기"와 같이 요청들을 잇는다. 응답은 201 `{"activity": 활동 요약, "requests": [요청]}`. 요청을 먼저 모두 확인하고 만든다(이미 이어진 요청이 있으면 만들지 않고 409). 활동 · 프로그램 규칙에 걸리면 그 오류(400, 409 `ACTIVITY_NAME_TAKEN`)다.
* 반려 `PUT /v1/past-activity-requests/{id}/rejection` `{"reason": "…"}`(500자, 생략 가능): 대기 중인 요청만(아니면 409 `PAST_ACTIVITY_DECIDED`). 그 회원의 개인 기록으로 남는다.
* 잇기 · 반려하면 요청한 회원에게 `PAST_ACTIVITY_REQUEST_RESULT`를 남기고, 호스트가 연 활동에 이어 참여 확인 요청이 새로 생기면 그 호스트에게 `CONFIRMATION_REQUESTED`도 남긴다(아래 "알림").

**개인 기록의 상태**(`PersonalRecordState`, 저장하지 않는다): 참가 확정이라 `selectionStatus: DONE`이고 선발 단계가 없다. 기간(시작 달 1일 00:00 ~ 끝 달 말일 23:59)으로 `status`를 정한다: 끝났으면 `ENDED`(`endReason: PERIOD_OVER`), 시작했으면 `PARTICIPATING`, 아니면 `WAITING`. 끝 달을 모르면 끝나지 않는다. `date`는 시작 달 1일, `next`는 지나지 않은 활동 시작(`PERIOD_START`) · 끝(`PERIOD_END`)이다. 그래서 프로필의 활동 섹션에서 끝난 개인 기록은 "지난 활동", 아니면 "참여 중"에 든다.

### 어디에 쓰이나

| 곳 | 본인 기록 참가 확정("참여했어요") | 참여 확인 요청(대기) | 개인 기록 |
| --- | --- | --- | --- |
| 내 활동 목록 · 한 건 | 나온다(참가자) | 나온다(`AWAITING_CONFIRMATION`) | 목록에 섞여 나온다(`kind: PERSONAL`) |
| 프로필의 활동 섹션(주인) | 나온다 | 나온다("확인 기다리는 중") | 나온다 |
| 명함의 활동 기록 | 나온다(`selfRecorded: true`) | 나오지 않는다 | 나온다(`kind: PERSONAL`) |
| 맞춤 대기열의 기록([맞춤 대기열 API](recommendation.md) "기록의 가중치") | 확정 1.0 | 확정 1.0 | 활동이 없어 쓰지 않는다 |
| 동아리 소속 · 동아리 등록 자격([소속 API](affiliation.md)) | 쓴다("본인이 기록함") | 쓰지 않는다 | 쓰지 않는다 |
| 신청 자격("참가 중" · "수료자", [활동 API](activity.md) "관련 활동") | 인정한다(2026-11-17 사용자 결정: 참가 · 수료 본인 기록 모두). 다만 신청 자격 판정은 아직 서버에 없다(출시 범위는 "제한 없음"만) | 인정하지 않는다(호스트가 확인하면 확정된 참가자로 인정) | 쓰지 않는다 |
| 캘린더 구독 · 시간표 · 참가자 목록 공유 | 지금처럼 참가자로 쓴다 | 쓰지 않는다 | 쓰지 않는다 |

### 알림

계약에 없어 서버가 정한 종류 셋이다(2026-11-17, V82). 셋 다 끄는 설정이 없고(늘 푸시) 행 안 버튼이 없다. 글은 [알림 API](notification.md) "알림 남기기"의 규칙대로 `message`가 `subject`로 시작한다.

| `type` | 언제 · 누구에게 | 목록 글(`message`) · 시스템 알림(`pushTitle` / `pushBody`) | `activityId` · `data` |
| --- | --- | --- | --- |
| `CONFIRMATION_REQUESTED` | 호스트가 연 활동에 참여 확인 요청이 새로 생김("참여했어요", 운영자의 잇기). 그 활동 범위와 위쪽에서 `participant.decide`가 든 역할을 받은 사람들(운영자 계정 · 요청한 본인은 빼고, `TEAM_BELOW_MIN`과 같은 대상). 이미 대기 중인 요청을 다시 보낸 것은 보내지 않는다 | "도윤님이 SSAFY 12기에 참여했다고 확인을 요청했어요"(`subject`는 요청한 회원의 닉네임, 없으면 핸들) · "SSAFY 12기" / "도윤님이 참여 확인을 요청했어요"(수료도 골랐으면 "참여 · 수료 확인을") | 그 활동. `requesterId`, `requestedCompletion`(`"true"` · `"false"`). `iconUrl`은 요청한 회원의 사진. 누르면 그 활동의 참여 확인 요청 목록 |
| `CONFIRMATION_RESULT` | 호스트가 참여 확인 요청을 확인 · 거절해 상태가 바뀜, 요청한 회원에게 | 확인: "SSAFY 12기 참여가 확인됐어요"(수료 표시가 붙었으면 "참여와 수료가 확인됐어요") / "활동 기록에 확정으로 올라갔어요". 거절: "SSAFY 12기 참여 확인 요청이 거절됐어요" / "내 활동에서 볼 수 있어요"(`subject`·`pushTitle`은 활동 이름) | 그 활동. `result`(`APPROVED` · `REJECTED`), `completed`(`"true"` · `"false"`) |
| `PAST_ACTIVITY_REQUEST_RESULT` | 운영자가 지난 활동 등록 요청을 활동에 이음 · 반려함, 요청한 회원에게 | 이음: "코드잇 해커톤 2024 기록이 코드잇 해커톤 2024에 이어졌어요" · "코드잇 해커톤 2024 기록이 이어졌어요" / "참가 확정으로 바뀌었어요"(호스트가 연 활동이면 "호스트가 확인하면 참가 확정이 돼요"). 반려: "코드잇 해커톤 2024 등록 요청이 반려됐어요: {사유}"(사유가 없으면 ": {사유}" 없이) · 같은 글 / 사유나 "개인 기록으로 남아 있어요"(`subject`는 요청의 이름) | 이으면 그 활동, 반려면 null. `pastActivityRequestId`, `result`(`LINKED` · `REJECTED`), `confirmationRequested`(이을 때만). 이으면 활동 상세, 반려면 내 등록 요청 목록을 연다 |

### 저장(V81)

* `activity_participations`에 칸 셋: `attended_at`(참여했어요를 누른 때, 지원함이고 신청이 아닌 기록에만), `confirmation_request`(참여 확인 요청, 신청이 있는 기록에만 true), `requested_completion`(요청한 수료 여부, 참여 확인 요청에만). 기존 행은 null · false다.
* `past_activity_requests`: 등록 요청과 결정. `user_id`(계정을 지우면 함께), `organization_id`(조직을 지우면 null, 이름은 `organization_name`에 남는다), `program_kind`, `start_month` · `end_month`(그 달 1일), `url`, `completed`, `status`(`PENDING` · `LINKED` · `REJECTED`), `activity_id`(활동을 지우면 null), `reason`, `decided_by` · `decided_at`, 색인 `(user_id)` · `(status, created_at)` · `(activity_id)`. 탈퇴 30일 뒤 하루 한 번 파기 작업이 참가 기록과 함께 지운다.
* V82: 알림 종류 check 제약(`notifications_type_check`)에 위 셋을 더한다(값을 더하기만 한다).
* 배포 메모: 칸을 더하기만 하고 기존 행을 바꾸지 않으므로 V80까지 아는 서버를 다시 띄워도 뜬다. 다만 이전 서버는 새 칸을 모르므로 참여 확인 요청을 보통 대기 신청으로, 참가 확정(`attended_at`)을 단계 결과로만 본다.

## 앱 참여 신청

2026-11-11 도메인 결정(#117): 앱에서 참여하는 활동(`joinMode` `INSTANT` · `APPROVAL`, [활동 API](activity.md) "참여 방식")도 같은 참가 기록을 쓴다. 신청은 지원함 기록에 승인 상태(`approvalStatus`)를 더한 것이다. 승인 상태가 없는 기록은 지금까지와 같은 본인 기록이다.

| 동작 | 요청 | 판정 |
| --- | --- | --- |
| 신청 | `POST /v1/activities/{id}/applications` `{"trackIds": […]}`(본문 생략 가능) | 로그인. 200과 내 활동 |
| 취소 | `DELETE /v1/my-activities/{activityId}`(기록 지우기) | 로그인 |
| 신청자 목록 | `GET /v1/activities/{id}/participants?includeConfirmationRequests=` | 운영자 또는 그 활동의 `participant.view`([권한 · 역할 API](role.md)). 확인을 기다리는 참여 확인 요청은 기본으로 빠진다(위 "지난 활동 추가") |
| 승인 · 거절 · 내보내기 | `PUT /v1/activities/{id}/participants/{userId}/approval` `{"status": "APPROVED"}` · `{"status": "REJECTED"}` | 운영자 또는 `participant.decide` |
| 구분 정하기 | `PUT /v1/activities/{id}/participants/{userId}/tracks` `{"trackIds": […]}` | 운영자 또는 `participant.decide`. 위 "호스트가 구분 정하기" |

신청 규칙:

* 앱 참여 활동만 받는다(`EXTERNAL`이면 409 `NOT_APP_JOIN`). 그 프로그램이 열려야 한다(숨김 · 연 사람 탈퇴면 404, [프로그램 API](program.md) "공개 범위와 숨김").
* 모집 중(`recruitmentStatus` `OPEN`)일 때만 받는다(아니면 409 `RECRUITMENT_NOT_OPEN`: 닫은 활동, 모집 예정, 마감 지남, 모집 기간이 없는 활동). 모집 상태와 같은 규칙이라 목록에 `CLOSED`로 보이는데 신청이 되는 활동은 없다. 개설자는 앱 참여 활동에 모집 마감을 넣는다.
* `INSTANT`: 정원 안이면 바로 승인(`APPROVED`), 차면 409 `FULL`. `APPROVAL`: 대기(`PENDING`).
* 트랙별 정원(V71, [활동 API](activity.md) "트랙 설정"): 고른 트랙의 정원이 찼으면 바로 참여는 409 `TRACK_FULL`이다. 확정된 사람이 다시 신청해 트랙을 바꿀 때, 승인할 때, 호스트가 확정된 사람의 구분을 정할 때도 같다.
* 이미 대기 · 승인이면 다시 신청해도 상태는 그대로이고 고른 구분(`trackIds`)만 바꾼다. 거절된 뒤 다시 신청하면 `APPROVAL`은 다시 대기, `INSTANT`는 409 `APPLICATION_REJECTED`(거절을 우회하지 않게).
* 담은 방식은 지원함이 된다(찜이었으면 올린다). 신청 시각(`appliedAt`)은 신청할 때마다 그 시각이다.
* 앱 참여 활동에서 `PUT /v1/my-activities`로 신청 없이 지원함으로 담으면 409 `USE_APPLICATION`, 신청한 기록의 담은 방식을 바꾸면 409 `APPLICATION_EXISTS`다(취소는 빼기). 신청한 기록을 지원함 그대로 다시 담는 것(구분 바꾸기)과, 신청 없이 찜 · 캘린더에만 담는 것은 된다.
* 앱 참여 활동에는 단계 기록을 남기지 않는다(`PUT /v1/stage-records`는 409 `APP_JOIN_ACTIVITY`). 참여는 개설자의 결정이 정한다.

결정 규칙:

| 지금 | 승인(`APPROVED`) | 거절(`REJECTED`) |
| --- | --- | --- |
| 대기 | 정원 안이면 승인(차면 409 `FULL`) | 거절 |
| 승인 | 그대로 | 거절(내보내기) |
| 거절 | 정원 안이면 승인 | 그대로 |

* 대기로 되돌리기는 없다(`PENDING`을 보내면 400). 정원은 승인된 수다(탈퇴한 사람은 세지 않는다). 정원을 승인된 수보다 작게 고치는 것은 막지 않고, 그 상태에서는 승인이 늘 409 `FULL`이다.
* 신청이 없거나 그 사람이 탈퇴했으면 404 `APPLICATION_NOT_FOUND`다. 숨긴 프로그램에서도 `participant.view` · `participant.decide`를 가진 사람은 목록을 보고 결정한다(열림 판정은 새 신청만 본다, 새 신청은 404).
* 결정한 사람(`decided_by`)과 시각을 저장한다. 바로 참여의 자동 승인은 결정한 사람이 없다(시각은 신청 시각).

내 활동 응답에서(아래 "내 활동"의 `approvalStatus`):

| `approvalStatus` | `status` | `selectionStatus` | 그 밖 |
| --- | --- | --- | --- |
| `PENDING` | `SELECTING`(선발 중) | `REMAINING` | `currentStageId` null(단계 이름 없이 "승인 대기"로 그린다) |
| `APPROVED` | `WAITING` · `PARTICIPATING`(활동 기간으로) · 기간이 끝나면 `ENDED` | `DONE` | 참가자 |
| `PENDING`인 채 활동 기간이 끝남 | `ENDED` | `REMAINING` | `endReason` `PERIOD_OVER` |
| `REJECTED` | `ENDED` | `FAILED` | `endReason` `FAILED`, `date`는 거절된 날(서울). 시안 ㉖-d2의 "되돌리기"는 없다(화면이 `approvalStatus`로 가른다) |

* 새 열거 값을 만들지 않고 기존 값으로 나타냈다(앱의 열거 디코딩을 깨지 않게). 화면은 `approvalStatus`가 있으면 그것으로 "승인 대기 · 거절됨"을 그린다.
* **참가자**(위 "참가자")는 앱 참여 활동에서는 개설자가 승인한 사람이다(이것은 주최 측 확인이다). 본인 기록 활동은 지금처럼 사용자가 남긴 단계 결과에서 나온다.

신청자(`GET …/participants`의 `items`, 신청 순, 쪽 없음: 정원이 10000까지라 한 번에 준다. `totalCount`는 `items` 수. V60이 `trackIds` · `selection`을 더했다, 아래 "선발 결과 발표"):

```json
{"userId": "94ea…", "handle": "other_t", "name": "김다른", "imageUrl": null, "approvalStatus": "PENDING", "appliedAt": "2026-11-11T13:48:02.12Z", "decidedAt": null}
```

* 기본 프로필(이름 · 핸들 · 사진)만 싣는다(개설자에게 전달되는 범위, #136의 `participant.view`).
* 줄마다 `teamId`(팀으로 지원했으면 그 팀, V74), 목록에 `trackCounts`(트랙마다 지금 확정된 수와 정원)를 더했다([팀 API](team.md) "팀의 선발"). 프로필이 없으면 셋이 null, 이름이 비면 핸들이다. 탈퇴한 사람은 빠진다.
* 줄마다 `currentTeamId`(지금 든 팀: 지원한 팀 · 활동 안에서 꾸린 팀 · 호스트가 나눈 팀, 없으면 null)를 더했다(2026-11-17, [팀 API](team.md) "신청자 목록의 팀"). 신청자를 내는 다른 응답(결정 · 표시 · 수료 · 팀 결정)의 줄과 한 사람 보기(`GET …/participants/{userId}`, `teamId`도 함께)에도 같은 칸이 있다.
* `userId`는 결정 주소와 역할 부여(`POST …/role-assignments`)에 쓴다.

## 지원서 질문과 답변

2026-11-17(dearby-contracts product/01-domain.md "지원서 질문과 답변", 02 "신청의 상태" "필수 지원서 질문에 답하지 않으면 신청할 수 없습니다", DECISIONS D-60 "실명은 지원서 질문으로 받음"). 앱에서 신청받는 활동(`joinMode` `INSTANT` · `APPROVAL`)에 호스트가 질문 목록을 두고, 신청할 때 답을 받는다. 답은 지원자 본인과 호스트만 본다. 질문은 `domain/applicationform`, 답의 검사는 `ApplicationForm.answer`가 한다(participation → applicationform 한 방향).

| 동작 | 요청 | 판정 |
| --- | --- | --- |
| 질문 보기 | `GET /v1/activities/{id}/questions` | 토큰 없이(활동을 볼 수 있으면). 지원서를 그린다 |
| 질문 바꾸기 | `PUT /v1/activities/{id}/questions` `{"questions": [...]}` | 운영자 또는 `activity.edit` |
| 답과 함께 신청 | `POST /v1/activities/{id}/applications` `{"trackIds": [...], "answers": [...]}` | 로그인 |
| 내 신청과 답 | `GET /v1/my-applications/{activityId}` | 로그인(본인) |
| 신청자 한 사람과 답 | `GET /v1/activities/{id}/participants/{userId}` | 운영자 또는 `participant.view` · `participant.decide` 가운데 하나 |

```json
{"questions": [
  {"id": "4c34…", "kind": "SHORT_TEXT", "title": "실명", "description": null, "required": true, "options": []},
  {"id": "30e7…", "kind": "SINGLE_CHOICE", "title": "과정", "description": null, "required": true, "options": ["AI", "웹"]}
], "locked": false}
```

| 칸 | 규칙 |
| --- | --- |
| `kind` | `SHORT_TEXT`(한 줄 200자) · `LONG_TEXT`(여러 줄 5000자, 줄바꿈 · 탭만) · `SINGLE_CHOICE` · `MULTIPLE_CHOICE` · `LINK`(https, 500자) |
| `title` | 필수, 한 줄 200자 |
| `description` | 선택, 1000자(여러 줄). 빈 글은 null |
| `required` | 빼면 false |
| `options` | 고르는 질문에만 2~20개, 한 줄 100자, 겹치지 않게(대소문자 무시). 글 질문에 넣으면 400 |
| `id` | 응답의 id를 보내면 그 질문을 고친 것, 빼면 새 질문. 이 활동에 없는 id는 400 `questions[n].id` |
| `locked` | 응답만. 신청(대기 · 승인 · 거절 어느 것이든)이 하나라도 있다 |

* 질문은 30개까지, 보낸 순서가 지원서의 순서다. 고치기는 통째로 바꾸기다(빠진 질문은 지운다).
* `EXTERNAL` 활동에 질문을 두면 409 `NOT_APP_JOIN`이다.
* **신청이 하나라도 있으면(`locked: true`) 지금 질문은 내용 그대로 남아야 한다**: 지우거나 종류 · 제목 · 설명 · 필수 · 선택지를 바꾸면 409 `QUESTIONS_LOCKED`(`detail`에 그 질문 id). 순서 바꾸기와 새 질문 더하기는 된다(계약 "신청을 받기 시작한 뒤에는 질문을 추가할 수만 있고"). 그래서 이미 낸 답이 가리키는 질문과 선택지는 바뀌지 않는다. 잠금의 시작을 "모집 시작"이 아니라 "첫 신청"으로 둔 것은 정한 것이다(신청이 없으면 고쳐도 잃는 답이 없다).
* 모집 중에 더한 필수 질문은 그 뒤의 새 신청에만 필수다. 이미 낸 신청은 그대로 두고, 그 사람의 답에는 그 질문이 없다.

답(`answers`의 항목): `{"questionId": "…", "text": "김하나"}`(글 질문) · `{"questionId": "…", "choices": ["앱", "백엔드"]}`(고르는 질문, 선택지 글 그대로).

* 글은 NFC로 맞추고 앞뒤 공백을 지운다. 빈 글 · 빈 `choices`는 답하지 않은 것이다. 고른 것은 선택지 순서로 저장한다.
* 이 활동의 질문이 아닌 id(400 `answers[n].questionId`), 같은 질문에 두 번, 형식에 맞지 않는 답(400 `answers.{질문 id}`: 하나 고르기에 둘, 없는 선택지, 글 질문에 `choices`, http 링크 등).
* 필수 질문에 답이 없으면 400 `ANSWER_REQUIRED`(`detail`에 그 질문 id).
* 새 신청(처음, 또는 `APPROVAL`에서 거절된 뒤 다시)은 필수 질문에 모두 답해야 한다. `answers`를 빼면 저장된 답으로 본다(거절된 뒤 다시 신청할 때 답을 그대로 쓸 수 있다). **질문이 없는 활동은 지금처럼 `answers` 없이 신청된다.** 필수 질문이 있는 활동에 `answers`를 모르는 옛 클라이언트가 신청하면 400 `ANSWER_REQUIRED`다.
* 이미 대기인 신청에 `answers`를 보내면 답을 통째로 바꾼다. 모집 중일 때만이다(409 `RECRUITMENT_NOT_OPEN`). 승인된 신청의 답은 바꿀 수 없다(409 `APPLICATION_DECIDED`). `answers`를 빼면 답은 그대로다(구분만 바꾸기).
* 신청을 취소하면(`DELETE /v1/my-activities/{activityId}`) 답도 함께 지워진다.

내 신청(`GET /v1/my-applications/{activityId}`, 신청이 없으면 404 `APPLICATION_NOT_FOUND`):

```json
{"activityId": "88c7…", "approvalStatus": "PENDING", "appliedAt": "2026-11-16T15:42:36.896Z", "decidedAt": null, "trackIds": [],
 "answers": [{"questionId": "4c34…", "kind": "SHORT_TEXT", "title": "실명", "text": "김하나", "choices": []},
             {"questionId": "3d99…", "kind": "MULTIPLE_CHOICE", "title": "관심", "text": null, "choices": ["백엔드", "앱"]}]}
```

신청자 한 사람(`GET /v1/activities/{id}/participants/{userId}`)은 목록의 한 줄(`userId` · `handle` · `name` · `imageUrl` · `approvalStatus` · `appliedAt` · `decidedAt`)에 `trackIds`와 `answers`를 더한 것이다. 신청이 없거나 탈퇴했으면 404 `APPLICATION_NOT_FOUND`. 답은 질문 순서이고 답하지 않은 질문은 싣지 않는다. 답의 `title` · `kind`는 그 질문의 지금 값이다(잠긴 뒤에는 바뀌지 않는다).

저장(V59): `activity_questions`(활동을 지우면 함께), `activity_application_answers`(`(user_id, activity_id)` → 참가 기록 cascade, 질문 외래 키는 no action). 기존 표는 바꾸지 않는다.

## 선발 결과 발표

2026-11-17(dearby-contracts 02 "결과를 알리는 방식" · "선발 단계" · "트랙마다 다른 선발 과정" · "게스트에게 보이는 문구"). 앱에서 신청받는 활동에서 호스트가 단계마다 지원자에게 합격 · 불합격을 표시하고 발표한다. 규칙은 `domain/participation/Selection.kt`, 쓰기와 알림은 `SelectionService`.

| 동작 | 요청 | 판정 |
| --- | --- | --- |
| 방식과 단계 보기 | `GET /v1/activities/{id}/selection` → `{resultNotice, stages: [{id, name}]}` | 운영자 또는 `participant.view` · `participant.decide` · `activity.edit` 가운데 하나 |
| 방식 바꾸기 | `PUT /v1/activities/{id}/selection` `{"resultNotice": "BATCH"}` | 운영자 또는 `activity.edit` |
| 표시 | `PUT /v1/activities/{id}/selection-marks` `{"stageId": "…", "marks": [{"userId": "…", "outcome": "PASSED"}]}` → 200 `{items: [신청자], totalCount}`(바뀐 사람들) | 운영자 또는 `participant.decide` |
| 발표 | `POST /v1/activities/{id}/selection-announcements` `{"stageId": "…", "trackIds": ["…"]}` → 200 `{advanced, confirmed, rejected}` | 운영자 또는 `participant.decide` |
| 발표 미리 보기 | `GET /v1/activities/{id}/selection-announcement-preview?stageId=&trackIds=` → 200 `{advanced, confirmed, rejected, overCapacity, capacity, approvedAfter}` | 운영자 또는 `participant.view` · `participant.decide` 가운데 하나 |

* **단계**: 활동에 적은 선발 단계(`selectionStages`) 가운데 그 지원자(고른 구분)에게 맞는 것이다. 그 사람에게 일정이 없고 다른 구분에는 있는 단계는 건너뛴다(활동 API "선발 단계"와 같은 규칙, 대전 지원자는 서울에만 있는 면접을 건너뛴다). **단계를 적지 않은 활동은 단계가 하나**이고 `stageId`를 빼거나 null로 보낸다(단계를 적은 활동에서 빼거나 이 활동의 단계가 아닌 id면 400 `stageId`).
* **결과를 알리는 방식** `resultNotice`: `IMMEDIATE`(바로 알림, 기본. 설정하지 않은 활동은 모두 이것) · `BATCH`(한꺼번에 발표). 앱 참여 활동에만 둔다(`EXTERNAL`이면 409 `NOT_APP_JOIN`). 활동 본문(`PUT /v1/activities/{id}`)에는 넣지 않았다: 그 칸을 모르는 관리 화면이 고치기로 지우지 않게 따로 둔다.
* **표시**: `outcome`은 `PASSED` · `FAILED` · null(표시 지우기). 대기 중이고 지금 그 단계에 있는 지원자에게만 한다(아니면 409 `NOT_AT_STAGE`, 한 사람이라도 걸리면 아무것도 바뀌지 않는다). `BATCH`에서는 발표 전까지 지원자에게 보이지 않고(내 활동은 그대로 승인 대기) 얼마든지 바꾼다. `IMMEDIATE`에서는 표시가 곧 발표다.
* **발표**: 그 단계에 있는 지원자 가운데 표시한 사람만 반영한다. 표시하지 않은 사람은 그 단계에 남는다(추가 합격에 쓴다). 여러 번 할 수 있다. `trackIds`를 넣으면 그 대상(일정그룹과 같은 읽는 법: 다른 구분은 그리고, 같은 구분은 또는)의 지원자만 발표한다(계약 "결과 발표는 트랙마다, 단계마다 따로"). 빼면 모두다.

| 표시 | 발표하면 |
| --- | --- |
| 합격 | 다음 단계로 넘어간다(신청은 대기). 그 사람의 마지막 단계였으면 확정(`approvalStatus: APPROVED`) |
| 불합격 | 거절(`REJECTED`). 어느 단계에서 끝났는지 남는다 |
| 표시 없음 | 그 단계에 남는다 |

* 확정되는 수가 정원(승인된 수 + 이번에 확정되는 수)을 넘으면 409 `FULL`이고 아무것도 발표하지 않는다. 트랙별 정원을 넘으면 409 `TRACK_FULL`이다(같다).
* **발표 미리 보기**(2026-11-17): 발표와 같은 함수(`SelectionService.plan`, 도메인 `Participation.announce`)로 세기만 하고 저장 · 알림은 없다. 쿼리는 발표 본문과 같다(`stageId`는 단계를 적지 않은 활동이면 뺀다, `trackIds`는 쉼표로 15개까지). 오류도 발표와 같다(400 `stageId` · `trackIds`, 409 `NOT_APP_JOIN`). 화면이 표시 수를 세면 트랙마다 건너뛰는 단계 때문에 "합격 → 확정"과 "합격 → 다음 단계"가 어긋나므로 발표 확인 창은 이 값을 쓴다.

```json
{"advanced": 3, "confirmed": 2, "rejected": 1, "overCapacity": false, "capacity": 30, "approvedAfter": 12}
```

| 칸 | 뜻 |
| --- | --- |
| `advanced` · `confirmed` · `rejected` | 발표하면 다음 단계로 넘어갈 · 확정될 · 거절될 수 |
| `overCapacity` | 확정되는 사람이 있고 승인된 수 + 확정되는 수가 정원을 넘는다. true면 발표가 409 `FULL`이다 |
| `capacity` | 정원. 없으면 null |
| `approvedAfter` | 발표 뒤 승인된 수(지금 승인된 수 + `confirmed`) |
| `overTrackCapacity` | 정원을 둔 트랙 가운데 넘는 것이 있다. true면 발표가 409 `TRACK_FULL`이다(V71에서 더함) |
| `tracks` | 정원을 둔 트랙마다 `{trackId, capacity, approvedAfter, over}`(묶음 · 항목 순서). `over`는 이번에 그 트랙으로 확정되는 사람이 있고 발표 뒤 수가 정원을 넘는 것. 정원을 둔 트랙이 없으면 빈 목록 |
* 발표한 결과는 바꿀 수 없다. 거절된 사람을 되살리는 것은 지금처럼 `PUT …/participants/{userId}/approval` `APPROVED`다(정원 안이면 바로 확정).
* **기존 승인 · 거절 주소(`PUT …/approval`)는 그대로다**: 방식과 단계에 관계없이 바로 결정하고, 이제 바뀌었을 때 지원자에게 알린다(계약 "바로 알림"). 단계가 하나뿐인 활동은 이 주소만 써도 지금과 같다.
* 결과를 정한(표시하거나 발표한) 지원자가 있는 단계는 활동 고치기로 지울 수 없다(409 `STAGE_IN_USE`, 계약 "지원자가 아직 도달하지 않은 단계만 추가 · 삭제"). 이름 바꾸기와 새 단계 더하기는 된다.
* 거절된 뒤 다시 신청하면(`APPROVAL`) 결과가 비워지고 첫 단계부터다.

**알림** `SELECTION_RESULT`(새 종류, 끄는 설정 없음): 발표 · 바로 결정마다 그 지원자에게 하나. `data.result`가 `ADVANCED`(다음 단계로) · `CONFIRMED`(확정) · `REJECTED`(거절)이고 `data.stageId`(적은 단계일 때), `data.nextStageId`(`ADVANCED`일 때)가 붙는다. 누르면 `activityId`의 활동 상세를 연다.

| `result` | 목록 글(`message`) 예 |
| --- | --- |
| `ADVANCED` | "새싹 3기 서류 단계를 통과했어요. 다음은 면접 단계예요" |
| `CONFIRMED` | "새싹 3기 서울에 합격했어요"(골라 담기가 아닌 구분의 그 사람 트랙을 " · "로 잇는다. 트랙이 없으면 "새싹 3기에 합격했어요") |
| `REJECTED` | "새싹 3기 선발 결과가 나왔어요" |

**지원자에게 보이는 것**: 내 활동 · 타임라인의 `selection`(위 "선발 과정")은 단계를 적은 앱 참여 활동에서 발표한 결과로 그린다: 통과를 발표한 단계는 `PASSED`, 지금 단계는 `CURRENT`, 불합격으로 끝난 단계는 `FAILED`(그 뒤는 `UPCOMING`). **신청하면 첫 단계가 지금 단계다**(V60 전에는 날짜로 정했다: 지나지 않은 일정이 있는 첫 단계). 단계가 하나인 활동은 지금처럼 날짜로 본다. 캘린더 구독 주소의 "지금 단계"도 같은 단계다(다음 단계로 넘어가면 그 단계의 진행 일시 · 발표 예정일로 바뀐다). `approvalStatus` · `status` · `selectionStatus`의 뜻은 그대로다(대기 중에는 `SELECTING`).

**신청자 목록 · 한 사람**(`GET …/participants`, `…/participants/{userId}`)의 항목에 칸 둘을 더했다:

```json
{"userId": "…", "…": "지금까지의 칸", "trackIds": ["4044…"],
 "selection": {"currentStage": {"id": "6757…", "name": "서류"}, "mark": "PASSED", "failedStage": null}}
```

| 칸 | 뜻 |
| --- | --- |
| `trackIds` | 그 사람의 지금 구분 항목(묶음 순서, 지원할 때 고른 것과 호스트가 배정한 것 모두). `PUT …/participants/{userId}/tracks`는 통째로 바꾸기이므로 배정 구분만 바꿀 때도 이 값에서 고쳐 보낸다 |
| `selection.currentStage` | 대기 중일 때 지금 단계. 단계를 적지 않은 활동은 `{"id": null, "name": null}`. 대기가 아니면 null |
| `selection.mark` | 지금 단계에 해 둔 발표 전 표시(`PASSED` · `FAILED`). 없으면 null |
| `selection.failedStage` | 거절됐고 단계 발표로 끝났을 때 그 단계. 바로 결정(`…/approval`)으로 거절했으면 null |
| `selection.lastStage` | 지금 단계가 그 사람의 마지막 단계인지(합격을 발표하면 확정). 트랙마다 건너뛰는 단계가 달라 사람마다 다르다. 대기가 아니면 null(2026-11-17) |
| `selection.nextStage` | 지금 단계 다음에 그 사람이 거칠 단계 `{id, name}`. 마지막 단계거나 대기가 아니면 null(2026-11-17) |

저장(V60): `activity_selection_settings`(활동마다 방식, 행이 없으면 `IMMEDIATE`), `activity_stage_results`(`(user_id, activity_id, stage_key)`, `stage_key`는 단계 id이고 단계가 하나면 활동 id, `announced_at`이 null이면 발표 전. 참가 기록을 지우면 함께 지워진다). 알림 종류 check에 `SELECTION_RESULT`를 더했다.

계약과 다르게 정한 것 · 빈 곳:

* "정한 날에 한꺼번에 발표"는 두지 않았다. 계약(02 "결과를 알리는 방식")과 DECISIONS("발표 예정일은 안내용이고 발표는 호스트가 직접 함")가 발표 예정일에 자동으로 발표하지 않는다고 정했다.
* 단계의 안내 글은 서버에 없어 알림에 싣지 않는다(다음 단계 이름만). 활동 본문의 `selectionStages`에 칸을 더하면 그 칸을 모르는 관리 화면의 고치기가 지우므로 따로 정해야 한다.
* 선발 과정 중의 안내 보내기, 호스트 메모는 아직 없다. 모집 마감 뒤 지원자의 트랙 바꾸기는 막는다(`TRACK_CHANGE_CLOSED`).

## 수료

2026-11-17(dearby-contracts 02 "수료", 01 `completedAt`, 02 "외부에서 수집한 활동"의 본인 기록 "수료함"). 프로그램을 끝까지 마쳤다는 표시다. 신청 상태가 아니라 확정된 지원함 기록에 붙고, 이벤트(프로그램 종류가 `ProgramMode.EVENT`)에는 없다. 규칙은 `domain/participation/Completion.kt`.

| 동작 | 요청 | 판정 |
| --- | --- | --- |
| 호스트가 표시 | `PUT /v1/activities/{id}/participants/{userId}/completion` → 200 신청자 | 운영자 또는 `participant.decide` |
| 호스트가 지우기 | `DELETE /v1/activities/{id}/participants/{userId}/completion` → 200 신청자 | 같다 |
| 한꺼번에 표시 | `POST /v1/activities/{id}/completions` `{"userIds": [...]}`(빼거나 비우면 확정된 참가자 전원) → 200 `{items: [신청자], totalCount}`(바꾼 사람) | 같다 |
| 본인 기록 남기기 · 지우기 | `PUT · DELETE /v1/my-activities/{activityId}/completion` → 200 내 활동 | 로그인(본인) |

* 호스트 표시(앱 참여 활동): 확정(`APPROVED`)된 사람만(409 `NOT_CONFIRMED`), 그 사람의 활동 기간(해석된 `period.from`)이 시작한 뒤만(409 `PROGRAM_NOT_STARTED`, 시작을 모르면 막지 않는다). 바깥 신청 활동에는 신청이 없어 404 `APPLICATION_NOT_FOUND`다. 이미 수료면 그대로다(시각을 바꾸지 않는다).
* 본인 기록(바깥 신청 활동, `EXTERNAL`): 지원함이고 참가자(위 "참가자")일 때만(409 `NOT_PARTICIPANT`). 앱 참여 활동에는 409 `APP_JOIN_ACTIVITY`(수료는 호스트가 표시한다, 지우기도 같다). 담지 않았으면 404 `MY_ACTIVITY_NOT_FOUND`.
* 이벤트는 둘 다 409 `NOT_PROGRAM`.
* 거절(내보내기)되거나 지원함이 아니게(찜 · 캘린더에만) 바꾸면 수료 표시가 지워진다. 과제 제출과는 이어지지 않는다(호스트가 제출 현황을 보고 표시한다).
* 수료는 알림을 보내지 않는다(계약에 없다).

응답에 더한 칸:

| 곳 | 칸 |
| --- | --- |
| 내 활동(`GET /v1/my-activities` · 한 건 · 담기 응답)과 프로필의 활동 섹션(`GET /v1/profiles/me/activities`) | `completion`: `{"completedAt": "2026-11-16T16:03:37.75Z", "recordedBy": "HOST"}`. `recordedBy`는 `HOST` · `SELF`이고 화면은 `SELF`에 "본인이 기록함"을 붙인다. 참가자가 아니거나 수료가 아니면 null |
| 신청자 목록 · 한 사람 | `completedAt`(호스트가 표시한 시각, 없으면 null) |

저장(V61): `activity_participations`에 `completed_at` · `completion_source`(`HOST` · `SELF`) · `completed_by`(계정을 지우면 null)를 더한다. 기존 행은 null이다. check: 수료면 지원함이다.

## 공통

* 기본 경로 · JSON 이름 · 오류 본문은 [로그인 API](auth.md) "공통"과 같다. 열거 값은 대문자 이름 그대로 쓴다.
* 모든 경로가 로그인(역할 USER)이 필요하고 **토큰의 사용자 자신의 기록만** 다룬다. 주소에 사용자 id가 없고 참가 기록은 활동 id로, 단계 기록은 일정 id로 가리킨다(README "주소"의 자기 자원 방식). 다른 사용자의 기록을 읽거나 바꾸는 경로는 없다.
* 토큰이 없으면 401(`WWW-Authenticate: Bearer`), USER 역할이 없는 토큰이면 403이다.
* 공개 범위: 없다. 다른 사람 프로필(`GET /v1/profiles/{handle}`)과 공개 활동 조회에는 참가 기록이 실리지 않는다(아래 "결정과 근거").

## 엔드포인트

| 메서드 · 경로 | 요청 | 성공 응답 |
| --- | --- | --- |
| GET /v1/my-activities?status=&from=&to=&sort=&page=&size= | 없음 | 200 `{items: [내 활동], totalCount}` |
| GET /v1/my-activities/{activityId} | 없음 | 200 내 활동 |
| GET /v1/activities/{activityId}/timeline?trackIds= | 없음 | 200 활동의 타임라인(위 "활동의 타임라인"). 토큰이 있으면 내 구분과 진행 상태가 붙는다 |
| PUT /v1/my-activities/{activityId} | `{saveType, trackIds?}` | 200 내 활동 |
| DELETE /v1/my-activities/{activityId} | 없음 | 204 |
| PUT · DELETE /v1/bookmarks/{activityId} | 없음 | 204(위 "찜") |
| GET /v1/bookmarks/me?size=&cursor= | 없음 | 200 찜한 활동 한 쪽(위 "찜") |
| PUT /v1/stage-records/{scheduleId} | `{statusOptionId}` | 200 내 활동(그 일정의 활동) |
| DELETE /v1/stage-records/{scheduleId} | 없음 | 200 내 활동 |
| GET /v1/profiles/me/activities | 없음 | 200 `{participating: [내 활동], past: [내 활동]}` |
| GET · PUT /v1/activities/{activityId}/questions | PUT은 `{questions}` | 200 `{questions, locked}`(위 "지원서 질문과 답변") |
| GET /v1/my-applications/{activityId} | 없음 | 200 내 신청과 답 |
| GET /v1/activities/{activityId}/participants/{userId} | 없음 | 200 신청자 한 사람과 답 |
| GET · PUT /v1/activities/{activityId}/selection | PUT은 `{resultNotice}` | 200 `{resultNotice, stages}`(아래 "선발 결과 발표") |
| PUT /v1/activities/{activityId}/selection-marks | `{stageId?, marks}` | 200 `{items: [신청자], totalCount}` |
| PUT · DELETE /v1/activities/{activityId}/participants/{userId}/completion | 없음 | 200 신청자(아래 "수료") |
| POST /v1/activities/{activityId}/completions | `{userIds?}` | 200 `{items: [신청자], totalCount}` |
| PUT · DELETE /v1/my-activities/{activityId}/completion | 없음 | 200 내 활동 |
| PUT · DELETE /v1/my-activities/{activityId}/attendance | PUT은 `{completed?, trackIds?}`(생략 가능) | 200 내 활동(위 "지난 활동 추가") |
| GET /v1/activities/{activityId}/confirmation-requests?status= | 없음 | 200 `{items: [신청자], totalCount}` |
| PUT /v1/activities/{activityId}/confirmation-requests/{userId} | `{status, completed?}` | 200 신청자 |
| POST /v1/past-activity-requests | 등록 요청 | 201 내 활동(개인 기록) |
| GET /v1/past-activity-requests/me | 없음 | 200 `{items: [요청], totalCount}` |
| PUT · DELETE /v1/past-activity-requests/{id} | PUT은 등록 요청 | 200 내 활동(개인 기록) · 204 |
| GET /v1/past-activity-requests?status=&page=&size= | 없음(운영자) | 200 `{items: [요청], totalCount}` |
| POST /v1/past-activity-requests/links | `{requestIds, activityId}`(운영자) | 200 `{items: [요청], totalCount}` |
| POST /v1/past-activity-requests/activities | `{requestIds, programId?, organizationId?, programName?, name?, kind?, from?, to?, url?}`(운영자) | 201 `{activity, requests}` |
| PUT /v1/past-activity-requests/{id}/rejection | `{reason?}`(운영자) | 200 요청 |
| POST /v1/activities/{activityId}/selection-announcements | `{stageId?, trackIds?}` | 200 `{advanced, confirmed, rejected}` |
| GET /v1/activities/{activityId}/selection-announcement-preview?stageId=&trackIds= | 없음 | 200 `{advanced, confirmed, rejected, overCapacity, capacity, approvedAfter}` |

### 내 활동(응답 하나)

```json
{
  "activityId": "4e0d…",
  "saveType": "APPLIED",
  "trackIds": ["4076…"],
  "savedAt": "2026-11-10T12:35:34.187Z",
  "status": "SELECTING",
  "selectionStatus": "REMAINING",
  "endReason": null,
  "currentStageId": "a9ab…",
  "next": {"type": "SCHEDULE", "scheduleId": "81c0…", "at": {"date": "2026-11-14", "time": null}},
  "date": "2026-11-14",
  "resolved": {
    "place": {"name": "SSAFY 서울 캠퍼스", "address": null, "short": "서울 관악구", "lat": 37.5013, "lng": 127.0396, "regionCode": "서울"},
    "eligibility": ["만 29세 이하"],
    "preferredEligibility": ["서울 거주자"],
    "fee": "무료",
    "benefits": ["월 지원금"],
    "period": {"from": {"date": "2027-01-01", "time": null}, "to": {"date": "2027-07-30", "time": null}},
    "schedules": [
      {"id": "81c0…", "phase": "SELECTION", "title": "적성진단", "from": {"date": "2026-11-14", "time": null}, "to": null, "dateLabel": null, "statusOptions": [], "record": null},
      {
        "id": "a9ab…", "phase": "SELECTION", "title": "면접", "from": {"date": "2026-12-01", "time": "10:00"}, "to": null, "dateLabel": null,
        "statusOptions": [{"id": "1c0e…", "kind": "PASSED", "label": "합격"}],
        "record": {"statusOptionId": "1c0e…", "kind": "PASSED", "label": "합격", "recordedAt": "2026-11-10T12:36:01.020Z"}
      },
      {"id": "5d02…", "phase": "ACTIVITY", "title": "교육 시작", "from": {"date": "2027-01-01", "time": null}, "to": null, "dateLabel": null, "statusOptions": [], "record": null}
    ]
  },
  "approvalStatus": null,
  "activity": {"id": "4e0d…", "programId": "2a06…", "name": "SSAFY 17기", "…": "공개 목록의 활동 요약과 같은 모양"}
}
```

| 칸 | 뜻 |
| --- | --- |
| `activityId` | 담은 활동. `activity.id`와 같다 |
| `saveType` · `trackIds` · `savedAt` | 위 "저장하는 것". `trackIds`는 지금 그 활동에 있는 고른 항목(묶음 순서) |
| `status` · `selectionStatus` · `endReason` · `currentStageId` · `next` · `date` | 위 "계산하는 것". 저장한 값이 아니라 응답을 만든 시각의 값이다 |
| `resolved` | 고른 구분으로 해석한 값: `place` · `eligibility`(필수) · `preferredEligibility`(우대, #138) · `fee` · `benefits` · `period` · `schedules`. 칸의 모양은 활동과 같다 |
| `resolved.schedules[].onlineUrl` | 접속 링크. 확정된 참가자이고 대상인 일정(선발이 남은 지원자는 선발 일정)에만 실린다. 아니면 null이고 `online`이 링크가 있는지다([활동 API](activity.md) "접속 링크 공개") |
| `resolved.schedules[].record` | 그 일정에 내가 남긴 기록(없으면 null). 지원함일 때만 실린다. `kind` · `label`은 그 선택지의 지금 값이다 |
| `activity` | 그 활동의 요약. [활동 API](activity.md) 공개 목록의 항목과 같은 모양이다: 기본 `period` · `place`, 구분의 요약(`trackGroups`), `recruitment`, `recruitmentStatus`, `program`. 개인 기록이면 null |
| `kind` | `ACTIVITY`(담은 활동) · `PERSONAL`(목록에 없는 지난 활동의 개인 기록, 위 "지난 활동 추가"). 2026-11-17 더함 |
| `selfRecorded` | 본인 기록인지(화면의 "본인이 기록함"): 앱 참여 신청이 아닌 기록과 개인 기록. 명함의 `selfRecorded`와 같은 뜻 |
| `attendedAt` | 수집한 활동에 "참여했어요"를 누른 때(본인 기록의 참가 확정). 없으면 null |
| `confirmationRequest` · `requestedCompletion` | 호스트가 연 활동에 "참여했어요"로 낸 참여 확인 요청인지와 수료했다고 했는지. 상태는 `approvalStatus`(`PENDING`이면 "확인 기다리는 중") |
| `personal` | 개인 기록의 값(`kind: PERSONAL`일 때만): `{id, name, organization: {id, name} \| null, organizationName, kind, from, to, url, completed, requestStatus, reason}`. `id`는 요청 id(고치기 · 지우기), `from` · `to`는 `yyyy-MM`, `requestStatus`는 `PENDING` · `REJECTED` |

* **개인 기록**(`kind: PERSONAL`)은 같은 모양으로 온다: `activityId` · `activity`가 null, `saveType: APPLIED`, `trackIds` 빈 목록, `savedAt`은 적은 때, `selectionStatus: DONE`, `approvalStatus` null, `resolved`는 `period`(시작 달 1일 ~ 끝 달 말일)만 있고 나머지는 비어 있다, `selection.stages`는 빈 목록, `completion`은 수료했다고 적었으면 `{completedAt: 적은 때, recordedBy: SELF}`, `selfRecorded: true`. 화면은 `activity` 대신 `personal`의 이름 · 조직 · 종류로 행을 그린다.
* 화면의 행(시안 ① "행은 하나")은 이것 하나로 그린다: 종류 · 썸네일 · 조직 줄은 `activity.program`, 제목은 `activity.name`, 상태 글리프는 `status`(선발 중의 라벨은 `currentStageId`의 일정 제목), 달력 줄은 `next`, 장소 줄은 `resolved.place.short`, 진행 트랙은 `resolved.schedules`의 선발 과정 일정과 `record`. 지도(⑩)의 마커는 `resolved.place`의 `lat` · `lng`다.
* 고르지 않고 담은 활동의 "캠퍼스별로 달라요" 같은 안내는 화면이 `activity.trackGroups`로 만든다([활동 API](activity.md) "표시 규칙"). 고른 묶음은 `trackIds`로 안다.
* 탈락으로 끝난 행의 "서류 발표 · 탈락"(㉖-d2)은 `record.kind`가 `FAILED`인 일정으로 그린다.
* 시각(`savedAt` · `recordedAt`)은 offset이 붙은 ISO 8601이다. offset은 서버 설정에 따라 다를 수 있고 같은 순간을 가리킨다.

### GET /v1/my-activities

내 활동(지원함 · 찜) 목록이다. 홈의 내 활동 묶음(①)과 참여 이력(⑧-0), 지도(⑩), 공개 목록 행의 상태 라벨이 이것을 쓴다. 개인 기록(위 "지난 활동 추가")도 같은 거르기 · 순서로 섞여 나온다(`kind: PERSONAL`, 상태는 `PARTICIPATING` · `WAITING` · `ENDED`). 활동 행에 맞추는 화면은 `activityId`가 null인 줄을 건너뛴다.

* `status`: 그 상태만. 여럿은 쉼표로 잇거나 되풀이한다(`status=PARTICIPATING,WAITING`). 빼거나 빈 값이면 모두. 모르는 값(소문자 포함)은 400.
* `from` · `to`: `date`가 그 안인 것만(`yyyy-MM-dd`, 둘 다 포함, 한쪽만 줘도 된다). 모양이 틀린 날짜와 `to`가 `from`보다 앞선 것은 400.
* `sort`: `DATE`(기본) · `STATUS`. 모르는 값은 400.
* `page`는 0부터(기본 0), `size`는 1~100(기본 20)이다. 범위 밖이면 400, 마지막 쪽을 넘긴 `page`는 빈 `items`다. `totalCount`는 쪽과 관계없이 조건에 맞는 수다.

| `sort` | 순서 | 쓰는 곳 |
| --- | --- | --- |
| `DATE` | `date` 오름차순 → 먼저 담은 것 → 활동 id | 참여 이력(과거가 위, 미래가 아래) |
| `STATUS` | 참여 중 → 대기 중 → 선발 중 → 찜 → 끝남. 같은 상태 안에서는 `next`가 가까운 순(다음 일정이 없으면 뒤, 같은 날이면 시각을 아는 것 먼저) → 활동 id | 홈의 내 활동 묶음 |

* 상태와 날짜가 시각에 따라 바뀌므로 쪽을 넘기는 사이에 분이 바뀌면 항목이 겹치거나 빠질 수 있다.
* 목록은 담은 활동을 모두 읽어 상태를 계산한 뒤 거르고 자른다(상태가 저장한 값이 아니라서). 한 사용자가 담는 활동은 수십 건으로 본다.

### GET /v1/my-activities/{activityId}

그 활동에 대한 내 기록 하나. 캘린더에만 넣은 활동도 준다(`status` · `selectionStatus`는 null, `resolved` · `next` · `date`는 같은 규칙). 담지 않았으면 404 `MY_ACTIVITY_NOT_FOUND`다(없는 활동도 같다). 활동 상세(③④)가 공개 조회 `GET /v1/activities/{id}`와 함께 불러 행동 줄과 구분 표시, 질문 카드를 그린다.

### PUT /v1/my-activities/{activityId}

```json
{"saveType": "APPLIED", "trackIds": ["4076…", "22fe…"]}
```

* 담거나(없으면 만든다) 담은 방식 · 고른 구분을 통째로 바꾼다. 200과 내 활동. 같은 요청을 다시 보내도 결과가 같다.
* `saveType`은 꼭 넣는다(빠졌거나 모르는 값이면 읽을 수 없는 본문 400). `trackIds`는 빼면 빈 목록이고 null이나 UUID가 아닌 값은 읽을 수 없는 본문 400이다.
* 없는 활동은 404다. 모집이 끝난 활동, 지난 활동도 담을 수 있다(지난 참여를 남기는 것을 막지 않는다). 지원함으로 담기만 해서는 선발 단계를 통과로 남겨야 참가자가 되므로, 지난 참여는 "참여했어요"(`PUT …/attendance`, 위 "지난 활동 추가")로 한 번에 참가 확정으로 남긴다.

### DELETE /v1/my-activities/{activityId}

204. 담지 않았어도 204다(다시 불러도 된다). 고른 구분과 단계 기록도 함께 지워진다. 지운 것이 신청(지원함)이었으면 맞춤 대기열의 "신청 취소" 신호(`REMOVE`)를 남기고(찜 · 캘린더에만은 남기지 않는다), 다시 담으면(PUT) 그 신호를 지운다([맞춤 대기열 API](recommendation.md) "신호").

### PUT · DELETE /v1/stage-records/{scheduleId}

```json
{"statusOptionId": "1c0e…"}
```

* PUT은 그 일정에 내 기록을 남기거나 바꾸고, DELETE는 지운다(기록이 없어도 200). 둘 다 200과 그 일정이 딸린 활동의 내 활동을 준다(바뀐 `status` · `currentStageId`를 바로 그린다).
* 없는 일정은 404, 그 일정의 활동을 담지 않았으면 404 `MY_ACTIVITY_NOT_FOUND`다.
* PUT만: 지원함으로 담은 활동이 아니면 409 `NOT_APPLIED`, 그 일정이 지금 고른 구분으로 해석한 일정에 없으면 409 `STAGE_NOT_IN_MY_SCHEDULES`, `statusOptionId`가 그 일정의 선택지가 아니면 400(선택지가 없는 일정, 활동 일정 포함)이다.

### GET /v1/profiles/me/activities

프로필의 활동 섹션이다(시안 ㉗-a: 분할 전환 "활동"의 두 섹션). 주인만 본다.

| 칸 | 섹션 | 넣는 것 | 순서 |
| --- | --- | --- | --- |
| `participating` | 참여 중 | 참가자이고 끝나지 않음(`status`가 `PARTICIPATING`이나 `WAITING`) | `next`가 가까운 순(시안 "다음 일정이 가까운 순") |
| `past` | 지난 활동 | 참가자이고 활동 기간이 끝남(`status: ENDED`, `endReason: PERIOD_OVER`) | 끝난 날(해석된 `period.to`)이 최근인 순 |

* 지난 활동 추가(2026-11-17): 개인 기록이 섞이고(끝났으면 지난 활동, 아니면 참여 중), 주인에게는 호스트의 확인을 기다리는 참여 확인 요청(`status: AWAITING_CONFIRMATION`, 활동 기간이 끝났으면 지난 활동, 아니면 참여 중)도 나온다("확인 기다리는 중"). 명함을 받은 사람에게는 참여 확인 요청이 나오지 않는다.

* 두 섹션 모두 위 "참가자"인 활동만이다. 선발 중인 활동과 찜은 어느 섹션에도 넣지 않는다(시안 ㉗-a의 참여 중 섹션은 참여 중과 대기 중 행뿐이다).
* 지난 활동에는 탈락으로 남긴 활동, 선발 단계가 남은 채 기간이 끝난 활동, 찜을 넣지 않는다. 참여했다고 사용자가 남긴 적이 없는 활동이다.
* 쪽이 없다(모두 준다). 프로필이 없어도 부를 수 있다(빈 두 목록).

## 오류

| 상태 | code | 언제 |
| --- | --- | --- |
| 400 | | 읽을 수 없는 본문(빠진 `saveType` · `statusOptionId`, 모르는 `saveType`, UUID가 아닌 값, null `trackIds`), 그 활동의 항목이 아닌 `trackIds`, 한 묶음에서 둘 이상, 다섯 개를 넘는 `trackIds`, 그 일정의 선택지가 아닌 `statusOptionId`, 모르는 `status` · `sort`, 모양이 틀린 `from` · `to`와 `to`가 `from`보다 앞섬, 범위 밖 `page` · `size`, UUID가 아닌 `{activityId}` · `{scheduleId}` |
| 401 | | 토큰이 없음 · 잘못됨 · 만료, 지워진 계정으로 담기 |
| 403 | | USER 역할이 없는 토큰 |
| 404 | | 없는 활동 담기, 없는 일정의 단계 기록 |
| 404 | `MY_ACTIVITY_NOT_FOUND` | 담지 않은 활동의 한 건 조회, 담지 않은 활동의 일정에 단계 기록 |
| 409 | `NOT_APPLIED` | 찜이나 캘린더에만으로 담은 활동에 단계 기록 남기기 |
| 409 | `STAGE_NOT_IN_MY_SCHEDULES` | 지금 고른 구분으로 해석한 일정에 없는 일정에 단계 기록 남기기 |
| 409 | `NOT_APP_JOIN` | 앱 참여 활동이 아닌 곳에 신청(#117) |
| 409 | `RECRUITMENT_NOT_OPEN` | 모집 중이 아닌 앱 참여 활동에 신청 |
| 409 | `FULL` | 정원이 참(바로 참여 신청, 승인) |
| 409 | `DECIDE_AS_TEAM` · `TEAM_ONLY` · `IN_TEAM` · `TEAM_APPLICATION` | 팀으로 지원한 신청 · 팀 활동의 개인 신청([팀 API](team.md) "팀으로 지원하기" · "팀의 선발") |
| 409 | `TRACK_CHANGE_CLOSED` | 모집이 끝난 뒤 신청의 "지원할 때 고름" 항목을 지원자가 바꿈(담기 · 다시 신청) |
| 409 | `TRACK_FULL` | 고른 트랙의 정원이 참(바로 참여 신청, 확정된 사람의 트랙 바꾸기, 승인, 호스트의 구분 정하기, 발표). [활동 API](activity.md) "트랙 설정" |
| 409 | `APPLICATION_REJECTED` | 바로 참여에서 거절된 뒤 다시 신청 |
| 409 | `USE_APPLICATION` | 앱 참여 활동을 신청 없이 지원함으로 담음 |
| 409 | `APPLICATION_EXISTS` | 신청한 기록의 담은 방식 바꾸기 |
| 409 | `ALREADY_APPLIED` | 지원함으로 담은 활동을 찜하기(`PUT /v1/bookmarks/{activityId}`) |
| 409 | `ACTIVITY_CHANGED` | 앱 참여 활동 담기 도중 참여 방식이 바뀜(다시 보낸다) |
| 409 | `APP_JOIN_ACTIVITY` | 앱 참여 활동에 단계 기록 |
| 404 | `APPLICATION_NOT_FOUND` | 승인 · 거절할 신청이 없거나 그 사람이 탈퇴함, 내 신청 · 신청자 한 사람 보기에서 신청이 없음 |
| 400 | `ANSWER_REQUIRED` | 필수 지원서 질문에 답하지 않고 신청 |
| 409 | `QUESTIONS_LOCKED` | 신청이 있는 활동에서 지금 질문을 지우거나 고침 |
| 409 | `APPLICATION_DECIDED` | 승인된 신청의 답 바꾸기 |
| 409 | `NOT_AT_STAGE` | 대기 중이고 그 단계에 있는 지원자가 아닌 사람에게 표시 |
| 409 | `NOT_PROGRAM` · `NOT_CONFIRMED` · `PROGRAM_NOT_STARTED` · `NOT_PARTICIPANT` | 수료 표시(위 "수료") |
| 409 | `STAGE_IN_USE` | 결과를 정한 지원자가 있는 선발 단계를 활동 고치기에서 지움 |
| 403 | | 신청자 목록에 `participant.view`, 결정에 `participant.decide`가 없음 |
| 404 | `CONFIRMATION_REQUEST_NOT_FOUND` | 호스트가 결정할 참여 확인 요청이 없음(위 "지난 활동 추가") |
| 404 | `PAST_ACTIVITY_NOT_FOUND` | 없거나 남의 지난 활동 등록 요청 |
| 409 | `PAST_ACTIVITY_LINKED` | 이미 활동에 이어진 등록 요청 고치기 · 잇기 |
| 409 | `PAST_ACTIVITY_DECIDED` | 대기 중이 아닌 등록 요청 반려 |
| 409 | `USE_APPLICATION` · `APPLICATION_EXISTS` · `APPLICATION_REJECTED` · `NOT_PROGRAM` · `APP_JOIN_ACTIVITY` | "참여했어요"와 거두기(위 "지난 활동 추가") |
| 409 | `USE_CONFIRMATION_REQUEST` | 참여 확인 요청을 기존 승인 · 거절 · 팀 단위 결정으로 결정(위 "지난 활동 추가") |
| 409 | `HAS_PARTICIPATIONS` | 참가 기록이 있는 활동 지우기(`DELETE /v1/activities/{id}`, [활동 API](activity.md)) |
| 409 | `SCHEDULE_IN_USE` | 활동 고치기에서 고른 사람이 있는 일정을 뺌(관리자, [활동 API](activity.md)) |
| 409 | `STATUS_OPTION_IN_USE` | 활동 고치기에서 고른 사람이 있는 선택지를 빼거나 종류를 바꿈(관리자) |

## 저장

V26이 새 테이블 셋을 더한다. 기존 테이블과 행은 바꾸지 않는다.

* `activity_participations`: `(user_id, activity_id)` 기본 키, `save_type`(`APPLIED` · `BOOKMARKED` · `CALENDAR_ONLY`, check), `created_at`(처음 담은 시각) · `updated_at`(찜이면 찜한 때, 위 "찜"). `user_id`는 계정 행을 지우면 함께 지워지고(탈퇴 2년 뒤), `activity_id`는 지우기를 막는다(아래).
* `activity_participation_tracks`: `(user_id, track_id)` 기본 키, `activity_id`. 참가 기록을 지우면 함께 지워지고, 항목(`activity_tracks`)을 지우면 그 행만 지워진다.
* `activity_participation_stage_records`: `(user_id, schedule_id)` 기본 키, `activity_id`, `status_option_id`, `recorded_at`. 참가 기록을 지우면 함께 지워진다. 일정(`activity_schedules`: 기본 일정과 항목 일정이 같은 표)과 선택지를 가리키는 두 외래 키는 기본(no action)이라 기록이 있는 일정 · 선택지 행을 지우는 문장이 막힌다(아래).
* V80(`V80__bookmarks_absorb_likes.sql`, 위 "찜"): 맞춤 대기열의 `LIKE` 신호를 찜으로 옮겼다. 담지 않은 활동은 찜 기록을 새로 넣고(`created_at` · `updated_at` = `LIKE`를 남긴 때), 캘린더에만은 찜으로 올리고, 이미 찜이면 `updated_at`을 둘 가운데 늦은 때로, 지원함이면 그대로 둔다. 활동마다 기록이 하나라 중복이 없다. 찜한 활동 목록을 읽는 부분 색인 `activity_participations_bookmarked_idx`(`(user_id, updated_at) where save_type = 'BOOKMARKED'`)를 더했다. `LIKE`에서 옮긴 찜도 다른 참가 기록처럼 활동 지우기를 막는다(409 `HAS_PARTICIPATIONS`).
* 화면 상태, 참가자인지(참여 확정), 끝난 활동, 다음 일정, 참여 이력의 날짜는 저장하지 않는다.
* "묶음마다 하나", "항목은 그 활동의 것", "선택지는 그 일정의 것"은 DB 제약이 아니라 도메인(`Participation`)이 본다. 쓰기가 활동 행을 잠그고 읽으므로(아래) 검증한 뒤 깨지지 않고, 항목과 선택지는 다른 묶음 · 일정으로 옮길 수 없어([활동 API](activity.md) "구분의 id") 저장한 뒤에도 유지된다.

관리자가 활동을 고치거나 지울 때:

| 관리자의 동작 | 사용자 기록 |
| --- | --- |
| 일정 · 선택지 · 항목 · 묶음을 그대로 두고 값만 고침(id 유지) | 그대로 남는다. 일정의 제목 · 날짜와 선택지의 이름(`label`)은 고친 값으로 기록에 그대로 보인다 |
| 고른 사람이 있는 선택지의 종류를 바꿈(`PASSED` → `OTHER` 등) | 409 `STATUS_OPTION_IN_USE`로 막는다. 고른 사람이 없으면 바꿀 수 있다 |
| 고른 사람이 있는 선택지를 지움(본문에서 뺌) | 409 `STATUS_OPTION_IN_USE` |
| 고른 사람이 있는 일정을 지움(본문에서 뺌, `id` 없이 다시 보냄, 그 일정이 딸린 항목 · 묶음을 지움) | 409 `SCHEDULE_IN_USE` |
| 고른 사람이 없는 일정 · 선택지를 지움 | 지워진다 |
| 항목이나 묶음을 지움(그 항목의 일정에 기록이 없을 때) | 그 항목을 고른 사용자의 선택만 사라진다(고르지 않은 것이 된다) |
| 활동을 지움 | 참가 기록이 있으면(찜 · 캘린더에만 포함) 409 `HAS_PARTICIPATIONS`로 막는다. 아무것도 지워지지 않는다 |

* 고른 사람이 있는 일정 · 선택지를 막는 까닭(2026-11-11 사용자 결정): 지우거나 종류를 바꾸면 사용자가 "통과"로 남긴 단계가 알림 없이 대기로 돌아가거나 뜻이 바뀌고, 참가자였던 사람이 참가자가 아니게 될 수 있다. 이름은 뜻을 바꾸지 않으므로 고칠 수 있다.
* 막는 곳은 둘이다. 활동 고치기(PUT)는 활동 행을 잠근 뒤 그 활동의 일정에 남은 기록을 읽어(`RecordedOptions`) 고친 활동과 비교하고(`Activity.requireKeepsRecorded`) 걸리면 409를 낸다. `detail`에 걸린 일정 · 선택지의 id가 실린다(한 번에 하나, 이 활동의 일정 순서로 처음 걸린 것. 외래 키가 막는 마지막 방어에서는 id 없이 같은 code만 실린다). 단계 기록의 두 외래 키(no action)는 서비스를 건너뛴 지우기의 마지막 방어이고 저장소가 같은 409로 바꾼다. 종류 바꾸기는 행이 그대로라 외래 키로 막을 수 없어 서비스만 본다.
* 일정을 지우면 V23의 외래 키가 그 선택지를 함께 지우려 하므로 일정 · 선택지 어느 쪽 외래 키든 같은 문장에서 걸린다. 활동 지우기는 참가 기록의 외래 키가 먼저 막는다(단계 기록은 참가 기록에 딸려 있어 참가 기록 없이 남지 않는다).
* 항목은 지울 수 있고 활동은 막는 까닭: 고른 항목이 사라져도 사용자는 다시 고를 수 있지만, 활동을 지우면 참가 기록(지난 활동 포함)이 통째로 사라지고 되살릴 수 없다. 참가 기록이 있는 활동을 정리하려면 기록을 옮기는 도구가 있어야 한다(뒤 이슈의 활동 합치기).
* 잠금: 사용자 쓰기(담기 · 단계 기록)는 먼저 활동 행을 `for key share`로 잡고 그 활동을 읽어 검증한 뒤 쓴다. 관리자의 고치기 · 지우기는 활동 행을 `for update`로 잡으므로 둘의 차례가 정해진다: 검증한 일정 · 선택지 · 항목이 저장 전에 지워지지 않고, "사용자가 일정 행을 쥐고 활동 행을 기다림"과 "관리자가 활동 행을 쥐고 그 일정을 지움"이 맞물리지 않는다(둘 다 활동 행이 먼저다). 사용자끼리는 key share라 서로 기다리지 않는다. 같은 사용자의 동시 쓰기는 `activity_participations` 행(담기의 upsert, 단계 기록의 `for update`)에서 차례가 정해진다. 관리자 고치기 두 개와 사용자 쓰기 여섯 개를 12초 동안 함께 돌려 500과 교착이 없는 것을 확인했다(이름을 바꾸고 고른 일정 · 선택지 검사를 더하기 전의 확인이다. 잠금 순서는 그대로다).
* 조회는 참가 기록, 활동, 프로그램 · 조직을 차례로 읽으므로 한 시점의 DB를 보게 한다(REPEATABLE READ).
* 색인: `activity_participations(activity_id)`(활동을 지울 때 외래 키가 찾는 열), `activity_participation_tracks(user_id, activity_id)` · `(track_id)`, `activity_participation_stage_records(user_id, activity_id)` · `(schedule_id)` · `(status_option_id)`.
* 탈퇴([로그인 API](auth.md) "보관과 파기"): 탈퇴해도 바로 지우지 않고, 탈퇴 30일 뒤 하루 한 번 작업이 그 사용자의 `activity_participations` 행을 지운다(딸린 두 표는 함께 지워진다). 주인만 보는 기록이라 그 사이 조회에서 따로 거르지 않는다(프로젝트와 같다). 계정 행이 지워질 때(2년 뒤)에도 남은 행이 있으면 함께 지워진다.
* 배포 메모(V26): V26이 적용된 DB에 이전 버전(V25까지 아는 서버)을 다시 띄워도 뜨고 기존 조회의 응답이 같다(확인함). 이전 서버로 참가 기록이 있는 활동을 지우거나 고른 사람이 있는 선택지 · 일정을 빼면 409가 아니라 500이다(외래 키가 막아 데이터는 그대로, 확인함). 이전 서버는 선택지 종류 바꾸기를 막지 못한다.
* 되돌리기(V26): 스키마는 두고 이전 서버로 되돌린다. 스키마까지 되돌리려면 새 테이블 셋을 지우면 되고 그때 사용자 기록은 사라진다.

* V36(#117)은 `activity_participations`에 칸 넷을 더한다: `approval_status`(`PENDING` · `APPROVED` · `REJECTED`, check), `applied_at`, `decided_by`(사용자 외래 키, 계정 행을 지우면 null), `decided_at`. 기존 행은 모두 null(본인 기록)이다. check `activity_participations_application_check`: 신청이면 신청 시각이 있고 지원함이며 결정 시각은 대기가 아닐 때만. 부분 색인 `activity_participations_applications_idx`(`activity_id, applied_at`, 신청만): 정원 셈과 신청자 목록.
    * 잠금: 신청 · 결정은 활동 행을 `for no key update`로 먼저 잡는다(`ActivityService.lockForApplication`). 신청 · 결정끼리, 관리자 고치기(`for update`)와는 차례가 정해지고 다른 사용자의 담기 · 단계 기록(`for key share`)은 막지 않는다. 그다음 참가 기록 행(`for update`)이다(기존 쓰기와 같은 순서: 활동 행 먼저). 정원 셈은 이 잠금 안에서 하므로 동시에 신청해도 넘지 않는다(로컬 확인: 정원 2인 바로 참여에 동시 신청 5건을 세 번 → 매번 승인 2 · 409 `FULL` 3, DB 승인 행 2. 승인 방식에서 동시 승인 3건을 세 번 → 매번 승인 2 · `FULL` 1. 500 · 교착 없음).
    * 앱 참여 활동의 담기(PUT)도 활동 행을 같은 `for no key update`로 잡고 참가 기록 행을 잠가 읽는다: 신청 · 결정과 차례가 정해져 담기가 그 사이의 승인 · 신청을 덮어쓰지 않는다(바깥 신청 링크 활동의 담기는 지금처럼 `for key share`). 어느 잠금으로 잡을지는 잠그기 전에 읽은 참여 방식으로 고르고, 잠근 뒤 바뀌었으면 409 `ACTIVITY_CHANGED`(다시 보내면 된다).
    * 담기(PUT)의 upsert는 잠가 읽은 기록의 신청 칸을 그대로 다시 쓴다(신청을 바꾸지 않는다).
    * 활동 고치기에서 참여 방식(`joinMode`)을 바꾸려면 그 활동에 지원함 기록이 없어야 한다(409 `HAS_APPLICATIONS`, 본인 기록 지원함 포함: 바깥 지원 기록과 앱 신청이 섞이지 않게). 활동 쪽 포트 `RecordedOptions.hasApplied`를 참가 기록 저장소가 구현한다.
    * 신청자 목록의 프로필은 참가 기록 저장소가 `profiles`를 읽기만 해서 얻는다(participation은 profile을 모른다).
    * 탈퇴 파기는 지금처럼 30일 뒤 참가 기록 행을 지운다(신청도 함께). 그 사이 탈퇴한 사람은 정원 · 신청자 목록 · 결정에서 빠진다.
    * 배포 메모(V36): 이전 서버(V35까지 아는 서버)를 다시 띄워도 뜬다. 이전 서버는 신청 칸을 모르므로 신청한 기록을 본인 지원함으로 보이고, 이전 서버로 그 기록을 담기(PUT)로 고쳐도 신청 칸은 남는다(update가 그 칸을 건드리지 않는다). 다만 이전 서버로 신청한 기록을 찜으로 바꾸면 check(`save_type = 'APPLIED'`)에 걸려 500이다.

## 결정과 근거

사용자 결정(2026-11-11):

* 활동은 하나다. 수집한 활동과 사용자가 직접 연 활동을 유형으로 가르지 않고, 차이는 활동의 속성(누가 여는가 · 참여 방식 · 공개 상태)이다. 이 속성들은 아직 없다.
* 사용자와 활동의 관계는 참가 기록 하나다. 앞서 따로 그렸던 내 활동 기록, 직접 개설의 참여 신청, 참가자 목록의 나 보이기가 이 기록으로 모인다. 그래서 표 이름이 `activity_participations`이고 뒤 작업은 이 표에 칸을 더하거나 이 표를 가리키는 표를 더한다(아래 "뒤 이슈").
* 참가자의 뜻과 참여 확정이 남긴 단계 결과에서 나온다는 것: 위 "참가자". 시안에 근거가 없는 경계는 "결과를 남기지 않았으면 참가자가 아니다"로 정했다.

시안이 근거인 것:

* 담은 방식 셋과 그 관계: ③ 드롭다운(지원함 · 찜 가운데 하나), ③ 설명 "캘린더 연동은 … 이 활동을 서버의 캘린더 집합에 넣습니다", "피드 = 지원함 + 찜 + 캘린더에만 추가한 활동", "내 활동에 담은 활동은 자동으로 피드에 있어 처음부터 연동됨. 다시 누르면 집합에서 뺍니다(내 활동에 담긴 활동은 뺄 수 없고 안내)".
* 고른 구분: ③ 설명 "참여 기록은 trackIds[](묶음마다 최대 하나)", "맨 아래 선택 안 함", "찜은 묻지 않음", ① 설명 "고르지 않고 담았으면 기본값 · 안내 그대로".
* 내 활동의 값은 해석된 값: ① 설명 "내 활동 행은 고른 구분으로 해석 … 장소 · 일정 줄 · D-day의 다음 일정을 고른 구분 기준으로".
* 단계 기록과 끝난 활동: ㉖ 설명 "통과 = 그 단계의 PASSED 종류 상태로 기록, 탈락 = FAILED 종류 상태(끝난 활동이 됨), 아직 몰라요 = 대기 유지(상태가 아님)", "탈락 → 끝난 활동으로 옮기고 토스트 … 되돌리기", "자동 표시는 없습니다".
* 상태와 홈의 순서: ① 설명 "참여 중 → 활동 대기 중 → 선발 중, 같은 상태 안에서는 다음 일정이 가까운 순", ③ 설명 "찜한 활동은 홈의 내 활동에 찜 라벨로 함께 오르고 순서는 선발 중 뒤".
* 참가자가 되는 조건(결과 없이 날짜로 참가자가 되지 않음): ① 설명 "활동 대기 중(선발을 모두 통과했고 활동 시작 전)", "선발 중 호박색(결과를 기다리는 상태), 대기 중 · 참여 중 청록(확정된 상태)", ㉖ "자동으로 통과 · 탈락을 표시하지 않는다(사용자가 남긴 기록만)", ㉖-c "면접이 시작됐어요. 서류는 통과로 표시할까요?"(다음 단계가 시작돼도 앞 단계를 통과시키지 않고 묻는다), ㉖ "그 단계에 PASSED 종류 상태가 없으면 묻지 않습니다"(묻는 단계와 묻지 않는 단계).
* 선발 단계가 없는 활동은 지원함으로 담으면 대기 중: ㉖-b 홈의 파이토치 행(컨퍼런스, 선발 단계 없음)이 "대기 중"이다.
* 참여 이력의 날짜와 순서: ⑧-0 설명.
* 프로필의 두 섹션과 순서: ㉗-a "참여 중(다음 일정이 가까운 순) → 지난 활동(끝난 날이 최근인 순)".

정한 것(시안에 없거나 모호해 추천안으로 정함. 계산 규칙은 저장하지 않으므로 데이터를 옮기지 않고 바꿀 수 있다):

* 공개 범위: 전부 주인만이다. 시안 ㉗-i2는 다른 사람에게 "건넨 명함에서 켠 항목만"(참여 중인 활동 · 지난 활동 토글)을 보이므로 프로필의 공개 여부로 여는 것이 아니다. 명함의 활동 노출(뒤 이슈)이 이 문서의 섹션 규칙을 가져다 쓴다. 그 전까지 다른 사람에게 보이는 경로는 없다.
* 공개 활동 조회에 내 상태를 싣지 않는다. `GET /v1/activities` · `GET /v1/activities/{id}`는 누가 불러도 같은 응답이라 캐시할 수 있고 기존 응답이 그대로다. 로그인한 화면은 `GET /v1/my-activities`(내 것 전부)를 받아 `activityId`로 목록 행에 맞추고("지원할 수 있는 활동 목록에서도 내 활동에 있는 활동은 같은 상태 라벨"), 상세는 `GET /v1/my-activities/{activityId}`를 함께 부른다.
* 캘린더에만을 담은 방식의 한 값으로 두었다(기록 하나, 상태 넷). 근거: 사용자 결정(관계는 기록 하나, "찜 · 캘린더에만 · 선발 중 · 탈락은 참가자가 아니다"로 같은 기록의 상태로 나열), 시안 ③의 셋이 서로 배타이고 캘린더 집합이 셋의 합이라는 것. 캘린더 집합을 따로 두면 "담으면서 캘린더에도 있음"이 두 곳에 저장되고 "담긴 활동은 뺄 수 없다"를 규칙으로 막아야 한다. 대가: 캘린더에만 넣었다가 찜한 뒤 찜을 빼면 캘린더에서도 빠진다(캘린더에만 넣었던 사실을 기억하지 않는다). 참가자 · 참가자 목록을 고르는 조회는 어차피 지원함만 보므로 캘린더에만 행이 섞여도 문제가 없다.
* 캘린더에만 넣을 때도 `trackIds`를 받는다(캘린더 피드가 고른 구분으로 해석한 일정을 낸다).
* 상태 · 끝난 활동 · 다음 일정 · 날짜를 저장하지 않고 계산한다(모집 상태와 같은 결). 시각이 지나면 스스로 바뀌어야 하고, 저장하면 기록 · 관리자 고치기 · 시각의 세 곳에서 맞춰야 한다.
* "참여 중"의 조건, 남은 단계의 규칙(통과 뒤의 단계, 묻지 않는 단계는 날짜로, 묻는 단계가 없는 선발은 선발 중으로 남음), 기간의 끝을 모르면 끝나지 않는 것: 위 "계산하는 것".
* 구분을 바꿨을 때의 기록(숨기고 되살림): 위 "구분 해석과 기록".
* 관리자가 지울 때(일정 · 선택지 · 항목은 함께 지움, 활동은 막음): 위 "저장".
* 빼기는 단계 기록까지 지운다. 시안에 빼기 뒤의 되돌리기가 없고, 숨긴 채 남기면 뺐다고 본 사용자의 기록을 서버가 쥐게 된다.
* 주소: 참가 기록은 `/v1/my-activities/{activityId}`, 단계 기록은 `/v1/stage-records/{scheduleId}`로 두었다(깊이 2). 일정 id가 서버 전체에서 하나라 활동 id 없이 가리킨다. `/v1/my-activities/{activityId}/stages/{scheduleId}`는 깊이 4라 피했다(README "주소").
* 단계 기록의 응답은 내 활동 전체다(기록 하나가 `status` · `currentStageId` · `next`를 바꾼다).

정할 것:

* 홈 묶음의 개수와 찜: 시안 ① 틀은 다섯 행, 설명은 "세 개", 찜은 "섞지 않음"(옛 즐겨찾기를 가리키는 글)과 "선발 중 뒤에 함께"(2026-11-04 글)가 함께 있다. 서버는 정하지 않는다: 화면이 `status`와 `size`로 고른다(찜을 넣으면 `status=PARTICIPATING,WAITING,SELECTING,BOOKMARKED&sort=STATUS&size=3`).
* 참여 이력에서 탈락한 활동의 자리: ⑧-0은 날짜 소제목뿐이고 ㉖-d2는 "끝난 활동" 소제목 아래에 그렸다. 서버는 `date`(그 단계의 날짜나 남긴 날)와 `endReason`을 함께 주므로 화면이 어느 쪽으로도 그릴 수 있다.
* 기간의 끝을 모르는 활동이 참여 중으로 남는 것. 끝 대신 마지막 활동 일정의 날짜로 끝낼지, 관리 화면이 끝을 넣게 할지.
* 선발 단계가 없는 활동(컨퍼런스)을 지원함으로 담으면 모집 마감 전에도 대기 중이다(시안 ① 파이토치 행 "등록 → 행사", 대기 중). 모집 마감 전을 선발 중으로 볼지는 종류에 따라 다르다.
* 관리자가 더한 `OTHER` 상태를 사용자가 고르는 메뉴(계획 Q15)가 시안에 없다. 서버는 받을 준비가 되어 있다.
* 활동 지우기를 막는 대신 함께 지우게 할지(위 "저장"의 반대쪽).
* 묻는 단계가 없는 선발은 선발 중으로 남는다(위 "계산하는 것"). 관리 화면이 선발 일정에 `PASSED` 선택지가 하나도 없는 활동을 경고할지. 예제 A의 대전처럼 묻는 단계를 선택지 없는 일정으로 대신하는 항목을 고른 사람, 예제 B처럼 선택지가 하나도 없는 활동의 지원자는 참가자가 될 길이 없다. 운영 데이터에 그런 활동이 몇 개인지는 세지 않았다(운영 DB에 접근하지 않음).
* 고르지 않은 묶음에 선발 일정을 더하는 항목이 있으면 고를 때까지 선발 중이다(위 "계산하는 것", 추천안으로 정함). 화면은 지원함에서 구분을 묻지만 "선택 안 함"을 막지 않는다.
* 상태를 저장하지 않으므로 관리자가 더하기만 해도 참가자가 선발 중으로 돌아갈 수 있다: 마지막 통과 뒤에 묻는 단계를 더할 때, 묻지 않던 단계에 `PASSED`를 달 때, 선발 일정을 더하는 항목이 든 묶음을 새로 만들 때(그 활동의 지원자 모두). 지우기 · 종류 바꾸기만 막은 2026-11-11 결정 밖이라 이것도 막을지, 관리 화면이 경고할지.
* `currentStageId`와 시안 ㉖-c: 면접 날 서류가 대기일 때 시안의 행 캡션은 "면접"(날짜로 지금인 단계)인데 지금 `currentStageId`는 "남은 단계 가운데 첫 단계"라 서류다. 질문 대상(서류)과 캡션(면접)을 나눌지 정해야 한다. 이번에는 바꾸지 않았다.
* 선발 중인 채 기간이 끝난 활동(참가자가 아님)도 참여 이력의 날짜는 활동 시작일이다(⑧-0 "활동 시작일(참여 중 · 끝남)"). 참가하지 않은 활동이 다녀온 것처럼 보일 수 있어 마지막 일정 날짜로 둘지.
* 한 사용자가 담을 수 있는 수의 한도(지금 없음). 목록이 담은 활동을 모두 읽으므로 수백 건을 넘기면 느려진다.

## 뒤 이슈가 알아야 할 것

* 선발 결과 묻기 알림(했다, [알림 API](notification.md) "선발 결과 묻기"): 물을 대상은 지원함이고 `status`가 `SELECTING`인 내 활동의 남은 단계 가운데 `PASSED` 선택지가 있고 기록이 없는 일정이다(`ParticipationState`가 같은 규칙으로 고른다). 발표 시각은 그 일정의 `from`(시각이 없으면 그날 18:00)이고, "다음 단계가 시작됐는데 앞 단계가 대기"도 해석된 일정의 순서로 안다. "아직 몰라요"의 다시 알림(다음 날 한 번)은 단계 기록이 아니라 활동 컨텍스트의 묻기 상태(`stageQuestion`, 2026-11-11 결정)로 두고, 알림은 남기기 · 보내기만 한다([알림 API](notification.md) "알림 남기기"). 알림 액션의 통과 · 탈락은 `PUT /v1/stage-records/{scheduleId}`와 같은 서비스 메서드를 부른다.
* 캘린더 피드(#105, 했다. [캘린더 내보내기 API](calendar-feed.md)): 대상은 사용자의 `activity_participations` 전부(세 담은 방식)이고 일정은 `Activity.resolve(trackIds)`의 결과다. 비밀 주소로 부르는 경로라 토큰의 사용자가 아니라 주소의 토큰으로 사용자를 찾는다. 기록을 읽는 곳은 `ParticipationService.all`이다.
* 위젯 · 홈: `GET /v1/my-activities?sort=STATUS`가 기준이다. 상태가 분 단위로 바뀌므로 위젯의 타임라인은 `next.at`에 맞춰 다시 받는다.
* 명함의 활동 노출: "참여 중인 활동" · "지난 활동" 토글은 `GET /v1/profiles/me/activities`의 두 섹션 규칙(`ParticipationService.profileActivities`)을 쓴다. 남에게 줄 때는 `record` · `selectionStatus` · 선발 일정처럼 섹션에 보이지 않는 칸을 빼고 준다(지금 응답은 주인용이다).
* 후기: 쓸 수 있는 사람(지난 활동에 그 프로그램의 기수가 있는 사람)은 위 `past` 규칙(참가자이고 기간이 끝남)이다.
* 활동 합치기: 참가 기록을 옮길 때 `(user_id, activity_id)`가 겹치는 사용자(두 활동을 모두 담음)를 어떻게 합칠지 정해야 한다. 고른 구분은 새 항목 id로, 단계 기록은 새 일정 · 선택지 id로 옮긴다. 옮긴 뒤에야 옛 활동과 옛 일정을 지울 수 있다(409 `HAS_PARTICIPATIONS` · `SCHEDULE_IN_USE`).

참가 기록에 더하기만 하면 되는 자리(쓰이지 않는 칸을 미리 만들지 않았다. 모두 기존 행을 바꾸지 않는 마이그레이션이다):

| 뒤 작업 | 붙는 자리 | 메모 |
| --- | --- | --- |
| 확인 주체(본인 기록 · 개설자 승인) | 했다(#117): `approval_status`가 null이면 본인 기록, 있으면 개설자 승인 | 따로 칸을 두지 않았다 |
| 앱 안 참여의 개설자 결정(승인 대기 · 승인 · 거절)과 처리한 사람 · 시각 | 했다(#117, V36): `approval_status` · `decided_by` · `decided_at` | 거절 뒤 다시 신청은 같은 행을 고친다(거절 이력이 필요하면 표를 더한다) |
| 참가자 목록에 나 보이기 | 같은 표에 `boolean not null default false` | 오르는 사람은 참가자(`ParticipationState.participant`)이고 나 보이기를 켠 사람이다. `activity_participations(activity_id)` 색인이 이미 있다. 참가자인지는 저장하지 않으므로 그 활동의 지원함 행을 읽어 거른다 |
| 제출 명함 · 참여 폼 답변 | `(user_id, activity_id)`를 복합 외래 키로 가리키는 새 표(`on delete cascade`) | 참가 기록을 빼거나 탈퇴 파기로 지우면 함께 지워진다 |
| 신청 시각 | 했다(#117, V36): `applied_at`(앱 참여 신청에만) | 본인 기록 지원함의 "지원함으로 바꾼 때"는 여전히 없다 |
| 활동 범위의 역할 부여(fixabley/dearby-server#136) | 참가 기록과 따로 둔 표(`user_id` → users, `activity_id` → activities) 추천 | 운영진처럼 참가자가 아닌 역할이 있고, 참가 기록을 `cascade`로 가리키면 내 활동에서 빼기와 탈퇴 파기가 역할까지 조용히 지운다. 참가 기록을 꼭 가리켜야 하면 복합 외래 키 `(user_id, activity_id)`로 걸 수 있고, 한 칸 키가 필요하면 `id uuid default gen_random_uuid()` + unique를 더하기만 하면 된다. 모델이 막는 곳은 없다 |

* 탈퇴: 새로 사용자 기록 표를 더하면 `ParticipationService.destroyWithdrawn`처럼 30일 파기에 넣는다. `activity_participations`에 외래 키(`cascade`)로 딸리면 함께 지워진다.
* 수집한 활동과 직접 개설 활동은 같은 활동이고 같은 참가 기록을 쓴다(2026-11-11 결정). 활동의 속성(누가 여는가 · 참여 방식 · 공개 상태)은 활동 쪽에 더한다.
