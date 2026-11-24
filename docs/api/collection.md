# 자동 수집 API

운영자가 수집을 켠 시리즈(프로그램)마다 수집 배치(`batch/`)가 정해진 주기로 공개 출처를 Claude(명령줄 도구)로 수집하고, 그 결과를 이 API로 올린다. 배치는 DB에 직접 쓰지 않는다. 서버가 권한 · 검증 · 같은 실수 보정 · 중복 판정을 맡고, 새 기수는 운영자가 어드민에서 확인한 뒤 공개하는 것이 기본이다. 운영자의 정답 라벨은 다음 수집의 지침 · 예시로 넘어가고, 라벨이 쌓이면 지침(스킬)을 고친 새 판을 만들어 전후 일치율을 비교한 뒤 적용한다.

근거: dearby-contracts `product/02-states-policies.md` "외부에서 수집한 활동" › "자동 수집"(피드백과 정답 라벨, 수집 스킬 최적화, 확인하며 되풀이하기 · 힌트 · 수집 대상 찾기 2026-11-24), "수집한 정보", `DECISIONS.md` 2026-11-23 두 줄. 1세대(dearby `apps/dearby-api/batch`)를 옮긴 것이고 달라진 점은 아래 "1세대와 달라진 점"에 있다.

## 흐름

```
배치(짧은 확인 15초마다 · 정기 확인 5분마다)
  → POST /v1/collector/learnings/claim             방법 알아내기(운영자 정답 → 칸별 찾는 방법 → 시리즈 지침 새 판, 아래 "확인하며 되풀이하기")
  → GET  /v1/collector/due(?manualOnly=true)       돌 시리즈(짧은 확인은 운영자가 누른 다시 수집만)
  → GET  /v1/collector/programs/{id}/context       지침(공통 + 시리즈) · 지난 피드백 · 이미 있는 기수
  → POST /v1/collector/runs                        실행 열기(정기 수집만 하루에 한 번, 운영자가 누른 수집은 제한 없음)
  → Claude CLI(fetch_page · submit_activity · finish, WebSearch)
       submit_activity 한 번 = POST /v1/collector/runs/{id}/items (거절 이유가 Claude에게 돌아간다)
  → POST /v1/collector/runs/{id}/finish            찾은 수 · 거절 수 · 실패 이유 · 비용

어드민
  → 결과 확인: 공개하기(POST …/items/{id}/publish) · 버리기 · 정답 라벨(PUT …/items/{id}/label)
  → 되풀이: 정답 라벨 → (방법 알아내기 → 새 판 바로 적용) → 다시 수집(POST /v1/programs/{id}/collection/requests) → 앞 결과와 견줌 → 확인 …
     흐름 상태 GET /v1/collection/programs/{id}/loop, 같은 칸이 두 번 틀리면 힌트(PUT /v1/programs/{id}/collection/hints/{field})
  → 최적화 요청(POST /v1/collection/optimizations) → 배치가 claim → 다시 수집해 일치율 → 나아진 판만 후보
  → 후보 비교 · 적용(POST /v1/collection/instructions/{id}/activate) · 되돌리기(물러난 판을 다시 적용)

수집 대상 찾기(아래 "수집 대상 찾기"): 조직마다 한 번 "조직 이름 + 키워드" 검색 → 시리즈 후보 → 운영자가 시리즈로 만들고 수집을 켬
  → POST /v1/collector/discoveries/claim · …/{id}/candidates · …/{id}/finish
```

## 서비스 토큰

배치는 사람 로그인 없이 서비스 토큰으로 부른다.

* 운영자가 어드민에서 발급한다(`POST /v1/collector-tokens {name}`). 응답의 `token`(`dct_`로 시작)은 이때 한 번만 보인다. DB에는 SHA-256 해시와 앞 8자(`hint`)만 남는다.
* 배치는 `X-Collector-Token: dct_…` 머리로 부른다. 받는 곳은 `/v1/collector/**`뿐이다(운영자 API · 다른 API에는 쓸 수 없다). 없거나 틀리거나 거둔 토큰이면 401.
* 거두기는 `DELETE /v1/collector-tokens/{id}`. 목록은 `GET /v1/collector-tokens`(마지막으로 쓴 시각, 5분 단위로 고친다).
* 토큰 값은 코드 · 저장소 · 운영 서버 `.env.production`에 넣지 않는다. 배치 컨테이너의 환경 변수(`COLLECTOR_TOKEN`, 배포 폴더의 `.env.collector`)에만 둔다.
* 서버는 배치 행위자(`CollectionActors.COLLECTOR`, users 행이 없는 운영자 역할)로 활동 서비스를 부른다. 기록의 사람 칸(`decidedBy` 등)에는 넣지 않는다(null).

## 수집한 활동

수집 결과 하나 = 기수 하나. 활동 본문(`POST /v1/activities`, [활동 API](activity.md))의 칸 가운데 수집이 채우는 것만 같은 모양으로 받는다.

```json
{
  "name": "SSAFY 15기",
  "recruitment": {"from": {"date": "2026-11-01", "time": "09:00"}, "to": {"date": "2026-11-20", "time": "17:00"}},
  "period": {"from": {"date": "2027-01-05", "time": null}, "to": null},
  "place": {"name": null, "address": null, "short": "서울"},
  "applyUrl": "https://…", "officialUrl": "https://…",
  "description": "…", "descriptionSourceUrl": "https://…",
  "eligibility": ["만 29세 이하"], "preferredEligibility": [], "fee": "무료", "benefits": ["월 지원금"],
  "schedules": [
    {"phase": "SELECTION", "title": "서류 마감", "from": {"date": "2026-11-20", "time": "17:00"}, "to": null, "dateLabel": null, "sourceUrl": "https://…"}
  ],
  "timetable": []
}
```

* 날짜 · 시각 · 길이 · 주소 · 일정 모양 규칙은 활동과 같다(시간표는 아래 "수집한 시간표")(서버가 활동 도메인 생성자로 확인한다). 틀리면 400 `detail` "요청 값이 올바르지 않습니다: recruitment.from.date"처럼 칸 이름이 붙는다.
* `schedules[].sourceUrl`은 그 항목의 원문 링크(계약 "일정과 시간표 항목마다 원문 링크")다. 반영할 때 활동의 그 일정에 적혀 활동 응답의 일정 `sourceUrl`로 나간다(아래 "활동에 싣는 수집 정보"). https 500자가 아니면 그 링크만 버린다(제출은 받는다).
* 칸 이름(라벨 · 일치율 · 반영의 단위): `name` `recruitment` `period` `place` `applyUrl` `officialUrl` `description`(+`descriptionSourceUrl`) `eligibility` `preferredEligibility` `fee` `benefits` `schedules` `timetable`(2026-11-24, 아래 "수집한 시간표").
* 견주기(같은지): 글은 조합형 · 연속 공백 하나 · 앞뒤 공백 없음으로 정리하고, 빈 글 · 빈 목록 · 두 끝이 모두 빈 기간은 "없음"이다. 일정은 원문 링크를 빼고 (묶음, 제목, 시작, 끝, 글자 날짜) 목록으로 견준다. 시간표는 원문 링크를 빼고 (블록, 종류, 제목, 시작, 끝, 장소, 트랙, 발표자, 소개) 목록으로 견준다.

### 수집한 시간표

계약 "일정과 시간표 › 한 블록의 단위"와 "자동 수집 › 일정은 블록으로, 세부는 시간표로"(2026-11-24, 사용자 결정): 한 장소에서 끊김 없이 이어지는 진행(그것만 떼어도 행사 하나로 부를 수 있는 단위)은 일정 하나(**블록**)이고, 그 안의 순서(등록 · 기조연설 · 세션 · 점심 · 쉬는 시간 · 네트워킹 · 발표 · 시상)는 그 블록의 시간표다. 전에는 자동 수집이 시간표를 채우지 못해 공통 지침이 "컨퍼런스는 큰 블록(오전 세션 · 오후 세션)을 일정으로"라고 시켰고, 우아콘 2026 · 드로이드나이츠 2026의 하루가 일정 네 개가 됐다. 1세대의 "시간표 하위 수집"을 지금 구조(제출 도구 · 서버 검증 · 운영자 확인)에 맞게 다시 짰다.

```json
"timetable": [
  {"schedule": "우아콘 2026", "title": "오프닝 키노트", "kind": "ITEM",
   "start": {"date": "2026-10-28", "time": "10:00"}, "end": {"date": "2026-10-28", "time": "10:30"},
   "place": "그랜드볼룸", "track": null, "speakers": [{"name": "김우아", "affiliation": "우아한형제들 · CTO"}],
   "description": null, "sourceUrl": "https://…/sessions/1"},
  {"schedule": "우아콘 2026", "title": "점심", "kind": "BREAK",
   "start": {"date": "2026-10-28", "time": "12:30"}, "end": {"date": "2026-10-28", "time": "13:50"}}
]
```

* 모양은 [시간표 API](timetable.md)의 항목을 수집기가 내기 쉬운 꼴로 바꾼 것이다: `schedule`은 딸린 블록(수집한 `schedules[].title` 그대로, 비면 활동 기간 전체), 시각은 `{day, time}` 대신 **날짜 + 시각**(서버가 반영할 때 그 블록의 시작 날짜에서 센 `{day, time}`으로 바꾼다), `place` · `track`은 이름 글자, 발표자는 이름과 소속 · 직함. 태그 · 표시 이름 · 추천 대상 · 파트 · 접속 링크는 받지 않는다.
* 서버가 보는 것(제출 때와 정답 라벨 때, 틀리면 400과 고칠 수 있는 까닭 — 제출 도구의 거절 이유로 Claude에게 돌아간다):
  * 칸 규칙은 시간표 항목과 같다(제목 100자 · 소개 2000자 · 발표자 10명 · 이름 50자 · 소속 200자 · 장소 100자). 트랙 이름 30자, 트랙은 20개까지. 원문 링크는 https 500자가 아니면 그 링크만 버린다.
  * 시작 · 끝은 날짜와 시각이 모두 있어야 하고 끝이 시작보다 뒤다(`timetable[3].start.time (시간표 항목은 시각까지 있어야 함 …)`). 자정을 넘는 항목은 끝 날짜가 다음 날이다.
  * `schedule`은 수집한 일정의 제목이어야 하고(활동 일정 먼저) 그 일정에 날짜가 있어야 한다. 비면 활동 기간의 시작이 있어야 한다.
  * 항목은 블록(시각을 모르면 그날 00:00 ~ 끝 날짜 다음 날 00:00) 안이고 블록 시작에서 30일 안이다.
  * **같은 블록 · 같은 트랙(트랙을 비운 것끼리도)의 항목은 시간이 겹칠 수 없다**(`timetable[5].start (같은 블록 · 같은 트랙(없음)의 timetable[4] "…"와 시간이 겹침. 동시에 열리는 세션은 track을 나눠 …)`). 반영 뒤 시간표의 "대상이 똑같은 항목끼리 겹침 금지"와 같은 규칙이다(트랙 → 구분 항목이 하나씩 대응한다).
  * 항목은 결과 하나에 300개까지(활동의 시간표는 500개까지).
* `collection_items`의 `collected` · `effective` jsonb에 다른 칸과 함께 그대로 들어간다(표 변경 없음). 옛 결과는 `timetable`이 없고 빈 목록으로 읽힌다.
* 원문에 세부 순서가 없으면 빈 목록이다(지어내지 않음, 공통 지침 4판). 빈 시간표는 "값이 없는 칸"이라 반영이 이미 있는 수집 항목을 건드리지 않는다.
* 근거 구절 대조는 지금처럼 기수 하나에 한 번이다. 항목마다 제목이 원문에 있는지는 보지 않는다(1세대는 봤다). 운영자 확인 · 정답 라벨로 고친다.

## 결과 올리기와 중복

`POST /v1/collector/runs/{runId}/items` 본문 `{roundKey, sourceUrl, evidenceQuote, collectedAt, activity, evidenceVerified}`. `evidenceVerified`는 배치의 근거 구절 대조 결과(아래 "근거 구절 대조")이고 빼면 null(대조하지 않음)이다.

1. 실행이 열려 있어야 한다(닫혔으면 409 `RUN_FINISHED`). `sourceUrl`은 https 500자까지.
    * 본문 모양: 수집한 활동의 기간 · 목록 칸(`recruitment` · `period` · `eligibility` · `preferredEligibility` · `benefits` · `schedules` · `timetable`, 시간표 항목의 `kind` · `speakers`)은 `null`을 보내도 빈 값으로 받는다(2026-11-24: 실제 수집에서 Claude가 `"recruitment": null`을 보내 본문 전체가 거절된 일이 잦았다). 그 밖에 모양이 틀린 본문은 400 "요청 본문을 읽을 수 없습니다 (모양이 틀린 칸: activity.timetable[3].start)"처럼 칸 자리를 붙인다(값은 싣지 않는다. 모든 API의 공통 처리다).
2. 값을 활동 규칙으로 확인한다(400).
3. **같은 실수 보정**: 같은 기수(아래 키)의 결과에 단 정답 라벨이 있고, 지난번과 같은 틀린 값이 다시 온 칸은 정답으로 바꾼다(`autoCorrectedFields`). 운영자가 고친 값이 다음 수집에 되돌아가지 않게 한다.
4. **중복 판정**: 같은 시리즈에서 같은 기수를 찾는다.
    * 키: 이름 키(이름을 견주기 규칙으로 정리 · 소문자)와 기수 키(`roundKey`, 같은 기수면 다른 날에도 같아야 하는 "15기" · "2026")
    * 이 시리즈의 이전 결과 가운데 이름 키나 기수 키가 같고 활동에 이어진 것이 있으면 그 활동, 없으면 시리즈의 활동 가운데 이름이 같은(정리해 견줌) 활동 → `kind: UPDATE`. 없으면 `NEW`.
    * 같은 기수의 확인 대기 결과는 물러난다(`SUPERSEDED`). 확인 대기는 기수마다 하나다.
5. **날짜가 하나도 없는 새 기수는 거절한다**(2026-11-24, 첫 실제 수집에서 기간 · 일정이 모두 빈 기수가 확인 대기로 올라왔다): `NEW`인데 모집 기간 · 활동 기간의 시작이나 끝, 일정의 시작(`from`)이 하나도 없으면 400 `UNDATED_ROUND`("날짜가 하나도 없는 새 기수는 받지 않습니다 …"). 글자 날짜(`dateLabel`)만 있는 일정은 세지 않는다. 이미 있는 기수(`UPDATE`)는 날짜 없이도 받는다(바뀐 다른 칸).
6. `UPDATE`이고 값이 있는 칸이 모두 활동과 같으며 수집한 일정이 모두 활동에 있으면 `UNCHANGED`(할 일 없음). 이때도 활동의 수집 출처(출처 · 수집 시각)와 일정 원문 링크를 새로 적는다(같다고 확인한 날이 "수집한 날짜"가 된다).
7. 시리즈 설정 `autoPublish`(확인 없이 공개)가 켜져 있으면 바로 반영해 `APPLIED`. 반영이 실패하면 `PENDING`으로 남기고 `error`에 이유를 적는다. 꺼져 있으면 `PENDING`(운영자 확인 대기). **근거를 확인하지 못한 결과(`evidenceVerified: false`)는 확인 없이 공개여도 `PENDING`이다.**

응답 201 `{itemId, kind, status, activityId, autoCorrectedFields, error}`.

## 반영

결과를 활동에 넣는 일(공개하기 · 확인 없이 공개 · 정답 라벨).

* 새 기수(`NEW`): 활동을 만든다. 바깥 신청(`EXTERNAL`), 구분 · 선발 단계 없음, 일정은 모두 기본 일정. 공식 안내가 없으면 출처(`sourceUrl`)를, 소개의 원문 주소가 없으면 출처를 넣는다(활동 페이지의 출처 링크).
* 이미 있는 활동(`UPDATE`): **값이 있는 칸만** 바꾼다(수집이 비운 칸으로 운영자가 넣은 값을 지우지 않는다). 구분 · 선발 단계 · 참여 방식 · 정원 · 닫힘은 그대로다.
* 일정은 기본 일정에 합친다(`ActivityService.applyCollected`, `CollectedScheduleMerge`): 같은 묶음 · 같은 제목(정리해 견줌)의 일정이 있으면 날짜만 바꾸고 id · 상태 선택지 · 단계 · 장소를 지킨다(참가자의 단계 기록이 남는다). 없으면 첫 기본 그룹 끝에 더한다. 수집에 없는 일정은 지우지 않는다. 반복 일정은 손대지 않는다. 단 블록이 대신하는 옛 조각 일정은 지운다(아래 "블록이 대신하는 옛 일정").
* 활동 쓰기 · 트랙 · 시간표 · 결과 상태를 한 트랜잭션에서 한다(`CollectionApplier.apply`). 시간표가 규칙에 맞지 않으면 활동 쓰기도 되돌아가고 결과는 확인 대기로 남는다(이유는 `error`).

### 블록이 대신하는 옛 일정

이미 들어간 활동을 "블록 + 시간표"로 바꾸는 길이다(계약 "이미 들어가 있는 활동 가운데 하루의 진행을 여러 일정으로 나눠 둔 것은 블록 하나와 시간표 항목으로 바꿉니다. 참가자가 고른 기록이 걸린 일정은 건드리지 않습니다"). 다시 수집한 결과(`UPDATE`)가 블록 하나를 내면, 서버가 그 블록이 대신하는 옛 일정을 판정한다(`CollectedScheduleMerge.blockReplacements`).

* 블록: 시작과 끝이 모두 있는 수집 일정(`ACTIVITY`).
* 옛 일정이 되는 것은 **모두 맞을 때만**: 기본 일정(항목을 붙이지 않은 그룹)의 활동 일정(`ACTIVITY`), 시작 · 끝 시각이 모두 있음(시간표 항목으로 옮길 수 있는 것. 날짜만 있는 일정 — 실제 수집의 FEConf 2025 "Open Networking" · "Private After Party" — 은 옮길 수 없어 지우지 않는다), 반복이 아님, 블록의 시간 안에 완전히 든다(블록의 날짜만 있는 시각은 그날 00:00 ~ 다음 날 00:00), 선발 단계 · 상태 선택지가 없음, 참가자가 고른 기록(단계 기록)이 없음, 수집한 일정과 짝이 지어지지 않음(같은 묶음 · 같은 제목이면 합치기가 날짜를 고치는 같은 일정이다). 한 옛 일정은 처음 맞는 블록 하나에만 든다.
* 반영: 옛 일정을 지우고(옛 일정마다 그룹이 하나뿐이던 활동은 빈 그룹도 지운다) 그 내용을 블록의 시간표 항목(수집 항목)으로 옮긴다. 같은 블록의 수집 항목과 시간이 겹치면 옮기지 않는다("오전 세션"은 수집한 세션들이 대신한다). 제목이 점심 · 식사 · 쉬는 시간 · 휴식이면 쉬는 시간(`BREAK`)이다. 일정의 원문 링크 · 장소는 항목으로 옮긴다.
* 옛 일정에 딸렸던 손 항목은 지우기 전에 읽어 두었다가 블록으로 옮긴다(같은 id, 시각은 블록의 시작 날짜에서 다시 센다. 담은 기록은 일정을 지울 때 함께 지워진다).
* 끝난 활동(지난 기수)에도 같다. 활동의 날짜와 관계없이 판정한다.
* 같다고 볼지(`UNCHANGED`): 블록이 대신할 옛 일정이 있으면 바뀐 것이다.

### 시간표 반영

블록을 정한 뒤 같은 트랜잭션에서 시간표를 맞춘다(`TimetableService.applyCollected`).

* **수집 항목과 손 항목은 `timetable_items.collected`로 가른다**(V101, [시간표 API](timetable.md) "수집으로 들어온 항목"). 다른 칸(원문 링크 · 제목)으로 짝짓는 길은 운영자가 같은 세션을 손으로 넣었을 때 갈리지 않아 버렸다.
* 새 활동: 수집한 시간표로 채운다.
* 이미 있는 활동: 손 항목은 그대로 둔다. 수집 항목은 이번 수집값으로 맞춘다: 같은 블록에서 시작 · 끝 · 트랙이 같은 것을 먼저, 없으면 같은 블록에서 제목이 같은 것을 짝으로 이어 쓰고(id와 담은 기록이 남는다), 짝이 없는 옛 수집 항목은 지운다. 수집 항목이 손 항목과 대상 · 시간이 겹치면 넣지 않는다(손 항목이 이긴다).
* 이번 수집에 시간표가 없으면(빈 목록) 수집 항목을 건드리지 않는다(값이 있는 칸만 바꾸는 원칙). 옛 조각 일정을 옮긴 항목만 더한다.
* 기본 보기: 시간표가 비어 있던 활동에 트랙 항목이 들어오면 격자(`GRID`), 아니면 그대로.
* 정답 라벨이 `timetable`이나 `schedules`를 고치면 수집 항목을 정답 시간표로 맞춘다(정답이 빈 목록이면 수집 항목을 모두 지운다. 손 항목은 그대로).

### 트랙

* 수집한 트랙 이름이 활동의 어느 구분에든 같은 이름(대소문자 · 공백 정리)의 구분 항목으로 있으면 그 항목을 대상(`trackIds`)으로 잇는다.
* 없으면 골라 담기(`PICK`) 구분 "트랙"(종류 `TRACK`)에 항목으로 더한다. 그 구분이 없으면 만든다(`CollectedActivityService.ensureCollectedTracks`). 장소 · 정원 · 덮어쓰기 없음.
* 고른 까닭: 처음에는 구분을 만들지 않고 트랙 이름을 표시 이름(`label`)이나 장소로 남기려 했으나, 그러면 같은 시간에 열리는 트랙 세션들이 모두 공통 항목(대상 없음)이 되어 시간표 규칙 "대상이 똑같은 항목끼리 겹칠 수 없다"에 걸린다. 컨퍼런스의 트랙은 계약상 골라 담기 구분이 기본이고(계약 "참가자의 트랙을 정하는 방식"), 격자의 가로도 구분 항목으로 그린다. 그래서 수집 반영이 그 구분을 만든다. 운영자는 이름 · 장소를 고치거나 지울 수 있다(지우면 그 트랙이 붙어 있던 항목에서 대상이 떨어진다).
* 다시 수집해 트랙 이름이 바뀌면(실제 수집: 드로이드나이츠 2026의 "메인홀" → "Track 1" · 장소 "메인홀") 전에 수집 항목만 쓰던 트랙 가운데 이제 아무 시간표 항목도 쓰지 않는 것을 골라 담기 구분에서 지운다(`CollectedActivityService.removeUnusedPickTracks`). 일정그룹이 대상으로 붙인 트랙, 손 항목이 쓰는 트랙, 운영자가 만들고 수집 항목이 쓴 적 없는 트랙은 지우지 않는다. 항목이 모두 빠진 구분은 지운다.
* 구분은 활동에 5개, 항목은 구분마다 20개까지라 넘으면 반영이 400으로 실패한다.

### 반영 미리 보기

모든 결과 응답에 `preview`가 실린다(확인 대기 `PENDING`만, 아니면 null). 운영자가 공개 전에 "무엇이 무엇으로 바뀌는지" 본다. 많은 결과를 한 번에 바꿀 때 결과마다 이것을 뽑아 보면 된다(`GET /v1/collection/items?status=PENDING&runId=…`).

```json
"preview": {
  "summary": "일정 4개가 블록 1개와 시간표 23개로 바뀝니다",
  "replacements": [
    {"block": "우아콘 2026", "schedules": [
      {"id": "d1b8…", "title": "오프닝 키노트", "from": "2026-10-28 10:00", "to": "2026-10-28 10:30"},
      {"id": "3ae6…", "title": "오전 세션", "from": "2026-10-28 10:50", "to": "2026-10-28 12:30"}]}
  ],
  "timetable": {"total": 23, "added": 23, "reused": 0, "removed": 0, "kept": 0, "fromSchedules": 1, "skipped": 0}
}
```

* `replacements`: 블록마다 대신해 지울 옛 일정(위 "블록이 대신하는 옛 일정").
* `timetable`: 반영 뒤 수집 항목 수(`total` = `added` + `reused`), 새로 넣을 것 · 이어 쓸 것(id 유지) · 지울 옛 수집 항목 · 그대로 둘 손 항목(`kept`) · 옛 일정에서 옮길 것(`fromSchedules`, `added`에 듦) · 손 항목과 겹쳐 넣지 않을 것(`skipped`).
* `summary`: 화면이 그대로 보일 한 줄. 바뀔 것이 없으면 null.
* 반영 전 활동으로 계산한다(블록 일정이 아직 없으니 블록 제목과 날짜가 붙은 시각으로 짝짓는다). 계산이 실패하면(값이 규칙에 맞지 않음 등) null.
* 활동 고치기와 같은 잠금 · 규칙(이름 중복 409, 고른 일정을 지움 409 등)을 따른다.
* 반영한 뒤 활동에 수집 출처(결과의 `sourceUrl` · `collectedAt`)와 일정마다의 원문 링크를 적는다(아래 "활동에 싣는 수집 정보"). 정답 라벨이 일정을 고치면 정답의 원문 링크로 다시 적는다.
* 지금 "공개"는 활동을 만드는 것이다. 확인 대기 중인 새 기수는 아직 활동이 아니어서 어디에도 보이지 않는다(활동마다의 숨김 칸을 두지 않았다).

## 가져온 수집 결과 반영

운영 서버 밖(로컬 서버 등 같은 스키마의 다른 DB)에서 돌리고 사람이 검사한 수집 결과를 운영에 넣는 길이다. 활동을 SQL로 바로 넣으면 활동 만들기가 하는 일(일정 묶음 · 주소 정규화 · 검증 · 임베딩 대상)을 건너뛰므로, **수집 기록만** 데이터 마이그레이션으로 넣고 활동 반영은 서버가 한다.

* 데이터 마이그레이션이 `collection_runs`(닫힌 실행) · `collection_items`(확인 대기 `PENDING`) 행을 넣고, 그 실행을 `collection_import_runs`에 등록한다(`applied_at`은 비워 둔다).
* 서버가 다 뜬 뒤(`ApplicationReadyEvent`, `CollectionImportRunner` → `CollectionImportApplier`) `applied_at`이 빈 실행을 등록한 차례로 돌며, 실행의 `PENDING` 결과를 만든 차례(`created_at`)로 하나씩 위 "반영"과 같은 경로(`CollectionApplier.apply`, 배치 행위자 · `decidedBy` 없음)로 반영한다. 어드민의 공개하기 · 확인 없이 공개와 같다.
* 결과마다 잠그고(`select … for update`) 아직 `PENDING`인지 다시 본 뒤 그 트랜잭션에서 반영한다. 반영하면 `APPLIED`(활동 id가 이어진다).
* 반영이 실패하면(같은 이름의 활동 409, 값이 활동 규칙에 맞지 않음, 이어진 활동이 없음 등) 활동 쓰기는 되돌아가고 결과는 `PENDING`으로 남으며 `error`에 이유가 적힌다(확인 없이 공개와 같다). 운영자가 어드민에서 보고 고쳐 공개하거나 버린다. 나머지 결과는 계속 반영한다.
* 실행을 다 돌면 실패한 결과가 있어도 `applied_at`을 채운다. 다시 떠도 되풀이하지 않는다(실패한 결과는 어드민에서 처리한다).
* 반영할 실행이 없으면 조회 한 번으로 끝난다. 무엇이 실패해도 서버 기동은 막지 않고 로그만 남긴다(`Imported collection …`).
* 운영은 한 대라 서버 사이 잠금은 두지 않는다.

## 정답 라벨

`PUT /v1/collection/items/{id}/label` `{correct, markedCorrect, comment}` → 200 결과. 결과마다 하나이고 다시 부르면 바꾼다.

* `correct`: 운영자가 정한 정답 **전체**(수집한 활동 모양). 화면은 반영할 값(`effective`, 같은 실수 보정 · 지난 라벨이 들어간 값)으로 채운 편집기를 보여 주고 고친 것을 통째로 보낸다. 빼면 원본 그대로다. 정답도 활동 규칙으로 확인한다(400).
* 원본과 다른 칸이 고친 칸(`correctedFields`)이다. 단 **서버가 채운 값을 운영자가 그대로 둔 칸은 고친 칸이 아니다**(2026-11-24): 정답이 라벨 전의 반영할 값(`effective`)과 같고, 그 값이 같은 실수 보정(`autoCorrectedFields`)이나 이 결과의 지난 라벨에서 온 것이 아닌 칸은 뺀다. 새 기수를 올릴 때 서버가 공식 안내(`officialUrl`, 비어 있으면 출처 주소)와 소개 원문 주소를 채워 두는데, 편집기가 `effective`로 채워지므로 원본(빈 값)과 견주면 손대지 않은 `officialUrl`이 고친 칸으로 들어갔다(실제 검사 루프: 애드컬리지 · 클클콘). 이 목록을 같은 실수 보정 · 방법 알아내기 요청 · 힌트의 틀린 횟수 · 일치율이 모두 쓴다. 판정(`verdict`): 고친 칸이 있으면 `CORRECTED`, 없고 `markedCorrect`면 `CORRECT`("이 결과는 맞음"), 없고 `comment`만 있으면 `COMMENT`(글 피드백). 셋 다 없으면 400. 글은 2000자까지.
* 라벨은 원본 수집값(`original`)과 출처 주소를 함께 보관한다(무엇이 틀렸는지 비교 · 최적화 데이터).
* 고친 칸이 있으면 결과의 반영할 값(`effective`)에도 덮어쓴다. 결과가 이미 활동에 반영됐으면(`APPLIED` · `UNCHANGED`) **그 활동도 고친다**(운영자 수정과 같은 `applyCollected` 경로, 고친 칸은 비운 값도 그대로 넣고 일정은 정답 목록으로 맞춘다). 같은 정답을 다시 저장하면 지난 라벨 뒤로 바뀐 칸만 다시 넣는다.
* 확인 대기(`PENDING`) 결과는 활동이 없으니 반영할 값만 바뀌고, 공개할 때 그 값이 들어간다.
* `DELETE /v1/collection/items/{id}/label` → 204(활동에 넣은 값은 그대로).
* **방법 알아내기 요청**(2026-11-24): 저장한 라벨에 새로 고친 칸(지난 라벨 뒤로 정답이 바뀐 칸, 처음이면 고친 칸 전부)이 있으면 그 칸들로 방법 알아내기를 요청해 둔다(아래 "확인하며 되풀이하기"). 같은 결과에 아직 가져가지 않은 요청이 있으면 칸을 합친다. 응답은 그대로 결과이고, 요청 상태는 흐름 상태(`latestLearning`)로 본다.

## 다음 수집에 반영

`GET /v1/collector/programs/{id}/context?feedbackLimit=10`(1~30)의 `feedback`이 그 시리즈의 최근 라벨이다: `{itemId, activityName, sourceUrl, verdict, comment, corrections: [{field, collected, correct}], labelledAt}`. 배치는 이것을 프롬프트의 "지난 수집의 실수와 정답" 절로 넣는다(분량 상한 `COLLECTION_FEEDBACK_MAX_CHARS`, 기본 6000자). 같은 실수 보정(위)은 서버가 한 번 더 지킨다.

## 지침과 판

수집 지침(스킬)은 모든 시리즈에 쓰는 **공통 지침**(`COMMON`)과 시리즈마다의 **시리즈 지침**(`PROGRAM`)으로 나뉜다. 배치는 공통 지침을 시스템 프롬프트로, 시리즈 지침을 요청의 "시리즈 지침" 절로 넣는다.

* 범위마다 판(`version`, 1부터)을 쌓는다. 상태: `CANDIDATE`(후보) · `ACTIVE`(적용 중, 범위마다 하나) · `RETIRED`(물러남) · `DISCARDED`(버림). 출처: `SEED`(V84의 공통 지침 1판 = 1세대 WORKFLOW.md를 옮긴 것, V92의 2판 = 첫 실제 수집에서 본 실수를 막는 절을 더한 것, V99의 3판 = 실제 검사 루프에서 자주 틀린 것을 막는 절을 더하고 수집 범위를 넓힌 것, V101의 4판 = 일정은 블록으로 · 세부는 시간표로, 지난 기수 페이지) · `OPERATOR`(운영자가 씀) · `OPTIMIZER`(최적화가 만듦) · `LEARNED`(방법 알아내기가 만들어 바로 적용, 시리즈 지침만, V93). `baseId`는 어느 판을 고친 것인지다.
* `GET /v1/collection/instructions?scope=COMMON` 또는 `?scope=PROGRAM&programId=…` → `{versions(새 판 먼저), activations(적용 기록)}`.
* `POST /v1/collection/instructions {scope, programId, body, note, activate}` → 201 판. 운영자가 직접 쓴 새 판(`activate: true`면 바로 적용). 본문 60000자, 메모 500자까지.
* `POST /v1/collection/instructions/{id}/activate` → 적용. 지금 적용 중인 판은 `RETIRED`. **되돌리기**는 물러난 판을 다시 적용하는 것이다. 버린 판은 409 `INSTRUCTION_DISCARDED`. 적용 기록(`activations`: 판 · 그때 물러난 판 · 누가 · 언제)이 남는다.
* `POST /v1/collection/instructions/{id}/discard` → 후보를 버린다(후보가 아니면 409 `INSTRUCTION_NOT_CANDIDATE`).
* 실행 기록은 그때 쓴 판(`commonInstructionId` · `programInstructionId`)을 남긴다.

## 지침 최적화

1. 운영자가 요청한다: `POST /v1/collection/optimizations {programId}`(빼면 공통 지침을 모든 시리즈의 라벨로). 정답 라벨(`CORRECT` · `CORRECTED`)이 없으면 409 `NO_LABELS`, 같은 범위가 기다리거나 돌면 409 `OPTIMIZATION_IN_PROGRESS`.
2. 배치가 가져간다: `POST /v1/collector/optimizations/claim` → 200 데이터 또는 204. 데이터: 고칠 범위의 지금 판(`base`), 함께 쓰는 판(`common`, `programInstructions`), 라벨 최근 40개(`original` · `truth`(정답) · 출처 · 시리즈 출처들). 라벨이 6개보다 적으면 `fewLabels: true`.
3. 배치가 잰다(실제 Claude 호출, 올리지 않는 시험 수집):
    * 라벨을 학습용 · 확인용으로 나눈다(라벨 id 해시로 고정, 확인용 약 30%). 라벨이 6개 미만이면 나누지 않고 모두 학습용(`fewLabels`, 화면에 "라벨이 적음"을 보인다).
    * (a) 라벨 단 출처를 지금 판으로 다시 수집해 정답과 칸별로 견준다. 날짜는 날짜 · 시각을 정리해 같아야 맞고, 목록은 줄마다 정리해 같은 모임이면, 글은 정리 뒤 같거나 비슷하면(문자 2-gram Dice 0.85 이상) 맞다. 다시 수집한 결과 가운데 이름이 가장 비슷한 것과 견주고, 못 찾으면 모든 칸이 틀린 것이다.
    * (b) 학습용에서 틀린 칸 목록(원본 · 정답 · 이번 값)을 Claude에 주어 지침 수정안(새 판 본문)을 받는다.
    * (c) 새 판으로 다시 잰다.
4. 배치가 결과를 올린다: `POST /v1/collector/optimizations/{id}/result {status, baseline, candidate, candidateBody, trainCount, holdoutCount, note, error}`. 일치율 모양 `{train: {overall, fields: {name: 0.8, …}, count}, holdout: {…} | null}`.
5. 서버가 조건을 다시 본다(`CollectionOptimization.improved`): 학습용 전체 일치율이 나아지고, 확인용이 있으면 확인용도 나아져야 후보다. 그때만 후보 판(`CANDIDATE`, `OPTIMIZER`)을 만들고 최적화는 `CANDIDATE`, 아니면 `NO_IMPROVEMENT`.
6. 운영자가 어드민에서 전후 칸별 일치율과 바뀐 지침(줄 단위 비교)을 보고 적용하거나 버린다.

* `GET /v1/collection/optimizations?programId=`(빼면 공통 지침의 것) · `GET /v1/collection/optimizations/{id}`.
* 3시간 넘게 `RUNNING`이면 다음 claim 때 `FAILED`로 닫는다.

## 확인하며 되풀이하기

계약 "확인하며 되풀이하기(2026-11-24)": 수집 → 운영자 확인(맞음 · 칸별 정답) → 수집기가 정답을 찾는 방법을 스스로 알아내 시리즈 지침(스킬)의 새 판으로 바로 적용 → 다시 수집 → 다시 확인 …을 맞을 때까지 되풀이한다.

```
운영자: 정답 라벨 PUT /v1/collection/items/{id}/label   ─┐ 고친 칸이 있으면 방법 알아내기 요청(REQUESTED)
운영자: 다시 수집 POST /v1/programs/{id}/collection/requests ─┤ 바로 눌러도 된다: 방법 알아내기가 끝날 때까지 서버가 내주지 않는다
배치(15초 안): learnings/claim → 페이지 다시 받기 → Claude 한 번 → learnings/{id}/result → 새 판 적용(LEARNED)
배치(같은 확인): due?manualOnly=true → 새 판으로 수집 → 결과마다 앞 결과와 견줌(comparison)
운영자: 흐름 상태 GET /v1/collection/programs/{id}/loop 로 다시 확인 …
```

### 다시 수집(= 지금 수집하기)

"다시 수집"과 기존 "지금 수집하기"는 **같은 것**이다(`POST /v1/programs/{id}/collection/requests`, 실행 `trigger: MANUAL`). 두 버튼을 두지 않는다.

* 운영자가 누른 수집은 **하루 한 번에 걸리지 않는다**. 하루 한 번은 정기 수집(`SCHEDULE`)만이다(유일 색인 `collection_runs_once_a_day`를 V93이 `trigger = 'SCHEDULE'`로 좁혔다). 이 요청은 더 이상 409 `ALREADY_COLLECTED_TODAY`를 내지 않는다.
* 실수로 여러 번 돌지 않게: 시리즈마다 하루 **10번**(실패하지 않은 `MANUAL` 실행, 서버 상수 `MANUAL_RUNS_PER_DAY`)을 넘으면 409 `MANUAL_LIMIT_REACHED`. 그 시리즈의 수집이 도는 중이면 409 `COLLECTION_IN_PROGRESS`. 이미 요청해 두었으면(`requestedAt`이 있음) 그대로 200.
* 기다리거나 도는 방법 알아내기가 있으면 그것이 끝난 뒤에 돈다(`due`가 내주지 않는다). 그래서 정답을 저장하고 바로 "다시 수집"을 눌러도 새 판으로 수집한다.
* **얼마나 빨리**: 배치는 짧은 확인(`COLLECTION_ACTIVE_POLL_INTERVAL`, 기본 15초)마다 방법 알아내기와 운영자가 누른 수집만 본다(정기 수집 · 최적화는 5분마다). 로컬 확인에서 누른 뒤 약 12초에 수집이 시작됐고, 정답 저장 → 방법 알아내기(가짜 에이전트) → 다시 수집이 15초 안에 이어졌다. 실제 수집 한 번은 25~30초, 실제 방법 알아내기 한 번은 약 11초였다.
* 정기 수집(`SCHEDULE`)은 그대로다: 켰고 그날 실행이 아예 없고 주기가 지난 것.

### 방법 알아내기

정답을 받은 칸마다 "이 시리즈에서 이 칸을 찾는 방법"을 Claude가 글로 쓴다. 한 번 = Claude 한 번(도구 없음, 한 차례).

1. 요청: 정답 라벨에 새로 고친 칸이 있을 때(`trigger: LABEL`), 또는 운영자가 힌트를 적거나 고칠 때 그 칸에 정답을 남긴 가장 최근 결과로(`HINT`).
2. 배치가 가져간다(`POST /v1/collector/learnings/claim`). 그새 라벨이 지워졌거나 고친 칸이 없어졌으면 서버가 `FAILED`로 닫고 다음 것을 준다. 30분 넘게 `RUNNING`이면 다음 claim 때 `FAILED`.
3. **페이지 글은 저장하지 않고 다시 받는다.** 서버는 실행 `stats.calls`에 남은 주소(그 실행에서 받은 `fetch_page` 가운데 "받음"인 것)와 결과의 출처(`sourceUrl`, 맨 앞)를 `pageUrls`(15개까지)로 준다. 배치는 `COLLECTION_LEARN_MAX_PAGES`×2(기본 8)개까지 다시 받아(본문이 빈 페이지는 렌더링 규칙 그대로) 정답 값이 든 수(날짜는 `20261120` · `11월20일` 꼴, 글은 정리한 앞 30자)가 많은 페이지부터 `COLLECTION_LEARN_MAX_PAGES`(기본 4)쪽, 글 합계 `COLLECTION_LEARN_MAX_CHARS`(기본 3만 자)까지 넣는다. 원문을 DB에 오래 두지 않으려는 선택이고(개인정보 · 저작권), 그사이 페이지가 바뀌었으면 정답을 찾지 못함으로 끝난다. 다시 받지 못하면 Claude를 부르지 않고 `FAILED`("페이지를 다시 받지 못함").
4. Claude에게 주는 것: 시리즈 · 기수 · 지난 출처 · 근거 구절 · 운영자 글, 칸마다 **지난 수집 값 · 정답 · 운영자 힌트 · 지금 지침에 적힌 그 칸의 방법**, 다시 받은 페이지 글. 시스템 프롬프트는 `batch/src/main/resources/prompts/learn-system.md`. 모델은 `COLLECTION_OPTIMIZER_MODEL`(기본 `claude-sonnet-5-5`), 비용 상한 `COLLECTION_LEARN_MAX_BUDGET_USD`(기본 0.30달러), 차례 1번. 실제 한 번(카카오테크 부트캠프, 두 칸, 페이지 1쪽 15,468자): 0.084달러 · 10.8초.
5. 답(`<result>{"fields": [...]}</result>`)의 칸마다 `found`면 `method`(지시문, 1200자까지) · `quote`(정답이 적힌 원문 구절) · `pageUrl` · `whyWrong`, 아니면 `reason`. **지어내지 않게**: `found`인 칸의 `quote`를 다시 받은 페이지 글과 근거 구절 대조와 같은 정리(글자 · 숫자만)로 견주어 없으면 `found: false`, `reason` "근거 구절이 다시 받은 페이지 글에 없어 지어낸 것일 수 있음(방법을 버림): …"으로 바꾼다. 다른 페이지에 있으면 `pageUrl`을 그 페이지로 고친다. 답에 없는 칸은 "결과에 이 칸이 없음", 방법 글이 빈 칸은 "방법 글이 비어 있음".
   * **정답이 "없음"(null · 빈 목록)인 칸**(2026-11-24): "이 시리즈는 이 칸을 비운다"가 방법이다. Claude는 지난 수집이 잘못 읽어 온 구절(예: DDD의 "03 온라인 인터뷰"는 선발 단계의 면접 방식이라 활동 장소가 아니다)을 `quote`로 내고, `method`에 비우는 까닭과 어떤 글이 있을 때만 채우는지를 쓴다(`learn-system.md` 규칙 6). 대조는 같다(그 구절이 다시 받은 페이지에 있어야 한다). 이때 페이지 고르기는 정답 대신 지난 수집 값이 든 페이지를 앞에 둔다. 전에는 근거 구절이 없다고 `found: false`로 끝났다.
6. 서버(`POST /v1/collector/learnings/{id}/result`): 찾은 칸이 하나라도 있으면 시리즈 지침 새 판(`LEARNED`, 메모 "방법 알아내기: recruitment (결과 <itemId>)")을 만들어 **바로 적용**(적용 기록 `activatedBy: null`)하고 `APPLIED`. 하나도 없으면 `NOT_FOUND`(판을 만들지 않음, 까닭은 `results[].reason`). 바뀐 글이 없으면 판을 만들지 않고 지금 판을 `instructionId`로 둔다. 새 본문이 6만 자를 넘으면 `FAILED`.
7. 되돌리기 · 고치기는 기존 "지침과 판"과 같다: 물러난 판을 다시 적용하거나, 운영자가 새 판을 쓴다(`POST /v1/collection/instructions`).

#### 새 판의 짜임(칸별 찾는 방법 절)

방법 알아내기는 지침 전체를 다시 쓰지 않는다. 시리즈 지침 안의 `## 칸별 찾는 방법` 절에서 **그 칸의 소제목(`### <칸 이름>`) 하나만 더하거나 갈아 끼운다**(`FieldMethods`). 절 밖의 글(운영자 · 최적화가 쓴 것), 다른 칸의 방법, 운영자가 절 안에 직접 쓴 칸은 그대로 둔다. 되풀이해도 지침이 무너지지 않게 하려는 짜임이다.

* 절: `## 칸별 찾는 방법` 줄부터 다음 `## ` 제목(또는 끝)까지. 없으면 본문 끝에 만든다(시리즈 지침이 없으면 이 절만으로 1판).
* 칸: `### ` 뒤 첫 낱말이 칸 이름(`recruitment` 등)인 소제목부터 다음 `### `까지. 칸이 없으면 절 끝에 더한다.
* 칸 글: 방법(제목 기호 `#`는 지움) + 근거 줄 `- 근거: <pageUrl> "<quote 200자>" (<날짜> 알아냄)`.
* 운영자는 이 절을 고쳐도 되지만 소제목 모양은 지킨다. 다음 방법 알아내기 요청에는 지금 적힌 그 칸의 방법이 `currentMethod`로 들어가 Claude가 고쳐 쓴다.

실제 방법 알아내기 한 번이 만든 1판(카카오테크 부트캠프 5기, 지난 수집이 페이지 맨 위의 지난 기수 배너 "지원 일정 26.2.26 (목) - 26.3.22 (일)"을 모집 기간으로 옮긴 경우):

```
## 칸별 찾는 방법
(방법 알아내기가 운영자의 정답으로 칸마다 더하거나 갈아 끼우는 절이다. 이 절의 방법이 위의 일반 규칙보다 앞선다. 운영자가 고쳐도 되지만 "### 칸 이름" 소제목은 그대로 둔다)

### recruitment (모집 기간)
https://kakaotechbootcamp.com/fullstack 페이지 중간의 '풀스택 지원 일정 안내' 표에서 '1차 전형ㅣ지원서 제출 일정' 줄을 읽는다. 이 줄의 앞 날짜가 모집 시작, 뒤 날짜가 모집 마감이다.
날짜는 'YY.M.D(요일)' 형식이므로 앞에 20을 붙여 YYYY-MM-DD로 바꾼다. 예: 26.10.19(월) ~ 26.11.15(일)은 2026-10-19부터 2026-11-15까지이다. 시각이 없으면 time은 null이다.
페이지 맨 위 요약의 '지원 일정'은 이전 기수 값이 남아 있을 수 있으니 쓰지 않는다. …
- 근거: https://kakaotechbootcamp.com/fullstack "풀스택 지원 일정 안내 1차 전형ㅣ지원서 제출 일정 26.10.19(월) ~ 26.11.15(일)" (2026-11-24 알아냄)
```

#### 지침 최적화와의 관계

| | 방법 알아내기(이 절) | 지침 최적화(위) |
| --- | --- | --- |
| 언제 | 정답을 남길 때마다 저절로(결과 하나, 고친 칸만) | 운영자가 요청할 때(라벨이 쌓인 뒤) |
| 고치는 범위 | 그 시리즈 지침의 "칸별 찾는 방법" 절, 칸 하나씩 | 시리즈 지침 전체 또는 **공통 지침** |
| 확인 | 근거 구절이 원문에 있는지만(다시 재지 않음) | 라벨 출처를 다시 수집해 칸별 일치율 전후 비교 |
| 적용 | 바로 적용(`LEARNED`), 운영자가 다시 수집해 확인 | 나아진 판만 후보, 운영자가 적용 |
| 비용 | Claude 한 번(0.3달러 상한) | 라벨마다 시험 수집 두 번 + 수정안 |

* 공통 지침은 방법 알아내기가 건드리지 않는다. 여러 시리즈에 두루 쓰일 방법을 공통 지침으로 올리는 것은 지금처럼 공통 지침 최적화(전후 일치율 비교 → 운영자 적용)만 한다.
* 시리즈 지침 최적화는 `LEARNED` 판도 지금 판(`base`)으로 받아 전체를 고칠 수 있다. 최적화 수정안이 "칸별 찾는 방법" 절을 지우면 다음 방법 알아내기가 절을 다시 만든다.

### 앞 결과와 견줌(`comparison`)

모든 결과 응답(`GET /v1/collection/items`, `…/items/{id}`, 라벨 · 공개 응답, 흐름 상태의 `items`)에 `comparison`이 실린다. 같은 기수(이름 키나 기수 키가 같은)의 앞 결과도, 앞서 정답을 남긴 라벨도 없으면 null.

```json
"comparison": {
  "previousItemId": "4fa248ea-…",            // 같은 기수의, 다른 실행의 바로 앞 결과(없으면 null)
  "previousRunId": "37222204-…",
  "changedFields": ["applyUrl"],             // 앞 결과와 원본 수집값(collected)이 다른 칸(견주기 규칙)
  "correctionLabelItemId": "4fa248ea-…",     // 견준 정답 라벨이 달린 결과(같은 기수, 이 결과보다 먼저 만든 결과의 가장 최근 고친 라벨)
  "corrections": [                           // 그 라벨에서 정답을 남긴 칸마다
    {"field": "recruitment", "fixed": true, "autoCorrected": false,
     "collected": {"from": {"date": "2026-09-21", "time": null}, "to": {"date": "2026-10-04", "time": null}},
     "correct":   {"from": {"date": "2026-09-21", "time": null}, "to": {"date": "2026-10-04", "time": null}}},
    {"field": "applyUrl", "fixed": false, "autoCorrected": true, "collected": null, "correct": "https://dddstudy.kr/recruit"}
  ]
}
```

* 견주기는 **뜻이 같은지 너그럽게** 본다(2026-11-24, `CollectedActivity.sameMeaning`): 소개(`description`) · 참가비(`fee`)는 글자 · 숫자만(공백 · 구두점 · 대소문자 무시), 자격 · 우대 · 혜택은 그렇게 정리한 줄의 모임(순서 무시), 일정(`schedules`)은 항목의 모임으로 견주고 **묶음 · 시작 · 끝(날짜 · 시각)이 같으면 제목이 달라도 같은 항목**이고, 시간표(`timetable`)도 항목의 모임으로 견주어 **블록 · 트랙 · 시작 · 끝이 같으면 제목 · 발표자 · 소개 · 장소가 조금 달라도 같은 항목**이다(시작이 없는 항목은 묶음 · **괄호 설명을 뗀** 제목 · 글자 날짜: "프리 코스 (웹 개발 기초 학습, 5주)"와 "프리 코스 (웹 개발 기초 학습)"는 같은 항목이다. 제목의 머리는 남겨 같은 달의 다른 일정이 합쳐지지 않게 한다. 괄호는 `(…)` · `[…]` · 전각 괄호, 떼고 남는 것이 없으면 제목 전체). 나머지 칸은 위 "견주기"와 같다. 실제 검사 루프에서 정답 라벨의 일정 제목 "교육 기간"과 다시 수집한 "교육 일정"(같은 날짜)이 달라 묶음을 맞게 고쳤는데도 `fixed: false`가 되고, 뜻이 같은 소개 · 자격의 말바꿈이 늘 `changedFields`에 떴기 때문이다. `changedFields` · `fixed`와 힌트의 틀린 횟수가 이 견주기를 쓰고, 운영자가 고친 칸(`correctedFields`) · 같은 실수 보정 · 반영 판정은 지금처럼 엄격하게 본다.
* `fixed`: 이번 **원본** 수집값이 정답과 같음(스킬로 맞힘). `autoCorrected`: 원본은 틀렸지만 서버의 같은 실수 보정이 반영할 값(`effective`)을 정답으로 바꿔 둠(스킬로는 아직 못 맞힘). 화면은 `fixed`를 "이번에 맞음", `autoCorrected`를 "틀렸지만 지난 정답으로 보정함"으로 보이면 된다.

### 흐름 상태

`GET /v1/collection/programs/{id}/loop` (ADMIN) → 200. 어드민의 시리즈 화면이 이것 하나로 단계 · 결과 · 견줌 · 힌트 안내를 그린다. 몇 초마다 다시 불러 보면 된다.

```json
{
  "programId": "92614b27-…", "programName": "DDD",
  "state": "AWAITING_REVIEW",
  "requestedAt": null,                 // 다시 수집을 요청해 둔 시각(배치가 가져가면 null)
  "manualRunsToday": 3, "manualRunsLimit": 10,
  "latestRun": { "…": "실행(아래 '설정 · 실행 기록'의 실행 모양)" },
  "items": [ { "…": "결과(comparison 포함)" } ],   // 마지막 실행의 결과들
  "unreviewedCount": 1,                // 그 가운데 라벨이 없는 PENDING · APPLIED · UNCHANGED 수
  "latestLearning": { "…": "방법 알아내기(아래)" },
  "programInstruction": { "…": "지금 적용 중인 시리즈 지침 판(지침 판 모양) 또는 null" },
  "hintsNeeded": [ { "…": "힌트 상태(아래 '힌트'), needsHint인 칸만" } ]
}
```

`state`(위에서부터 먼저 맞는 것):

| 값 | 뜻 | 화면 |
| --- | --- | --- |
| `COLLECTING` | 마지막 실행이 도는 중 | 수집 중 |
| `LEARNING` | 방법 알아내기가 기다리거나 도는 중 | 방법 알아내는 중 |
| `QUEUED` | 다시 수집을 요청해 둠(곧 시작) | 다시 수집 대기 |
| `SKILL_APPLIED` | 마지막 실행 뒤에 요청된 방법 알아내기가 새 판을 적용함 | 스킬 새 판 적용됨 → "다시 수집" |
| `NOT_FOUND` | 그 방법 알아내기가 정답을 원문에서 찾지 못함 | 찾지 못한 까닭(`latestLearning.results[].reason`) · 힌트 적기 |
| `LEARNING_FAILED` | 그 방법 알아내기가 실패함 | `latestLearning.error` |
| `IDLE` | 실행이 없음 | |
| `RUN_FAILED` | 마지막 실행이 실패함 | `latestRun.error` |
| `AWAITING_REVIEW` | 마지막 실행의 결과 가운데 확인하지 않은 것이 있음 | 확인 대기 |
| `REVIEWED` | 모두 확인함(또는 결과 없음) | |

### 방법 알아내기 응답

`GET /v1/collection/learnings?programId=`(최근 30개, 새 것 먼저) · `GET /v1/collection/learnings/{id}` (ADMIN):

```json
{
  "id": "…", "programId": "…", "itemId": "1d946bb3-…", "runId": "d5c25827-…",
  "trigger": "LABEL",                  // LABEL | HINT
  "status": "APPLIED",                 // REQUESTED | RUNNING | APPLIED | NOT_FOUND | FAILED
  "fields": ["recruitment", "applyUrl"],
  "results": [
    {"field": "recruitment", "found": true, "pageUrl": "https://kakaotechbootcamp.com/fullstack",
     "quote": "풀스택 지원 일정 안내 1차 전형ㅣ지원서 제출 일정 26.10.19(월) ~ 26.11.15(일)",
     "whyWrong": "지난 수집은 페이지 상단 요약의 '지원 일정 26.2.26 (목) - 26.3.22 (일)'을 읽었다. …",
     "method": "https://kakaotechbootcamp.com/fullstack 페이지 중간의 '풀스택 지원 일정 안내' 표에서 …", "reason": null},
    {"field": "applyUrl", "found": false, "pageUrl": null, "quote": null, "whyWrong": null, "method": null,
     "reason": "다시 받은 /fullstack 페이지 글에는 신청 링크 주소가 없다. … 받지 않은 /apply/ 아래 페이지에 있을 수 있다."}
  ],
  "baseInstructionId": null,           // 가져갈 때 적용 중이던 시리즈 지침 판
  "instructionId": "d3b454ec-…",       // 만든(적용한) 판. NOT_FOUND · FAILED면 null
  "model": "claude-sonnet-5-5",
  "stats": {"durationMs": 10820, "costUsd": 0.084,
            "pages": [{"url": "https://kakaotechbootcamp.com/fullstack", "hits": 1, "sentChars": 15468, "error": null}],
            "usage": {"inputTokens": 2, "outputTokens": 1289, "cacheCreationInputTokens": 17778, "cacheReadInputTokens": 0, "webSearchRequests": 0}},
  "error": null,
  "requestedBy": "…", "requestedByUser": {"id": "…", "handle": "…", "name": "…"},
  "requestedAt": "…", "startedAt": "…", "finishedAt": "…"
}
```

* `results`는 끝나기 전 null. `stats.pages[].hits`는 정답 값이 그 페이지 글에 든 수, `sentChars`는 Claude에게 넣은 글 수(0이면 넣지 않음), `error`는 다시 받지 못한 까닭.

## 힌트

계약 "힌트(2026-11-24)": 같은 시리즈의 같은 칸이 서로 다른 수집 결과에서 두 번 이상 고쳐지면(수집기가 스스로 방법을 알아내지 못함) 운영자에게 그 칸의 힌트를 적으라고 안내한다.

* 힌트는 시리즈 · 칸마다 하나, 500자까지의 글이다. 칸 이름은 위 "칸 이름"과 같다(틀리면 400 "요청 값이 올바르지 않습니다: field").
* **틀린 횟수**(`wrongCount`): 그 시리즈의 고친 라벨(`CORRECTED`, 결과마다 하나라 곧 서로 다른 결과의 수) 가운데 그 칸을 고친 것(원본과 정답이 위 "앞 결과와 견줌"의 너그러운 견주기로도 다른 것, 2026-11-24)으로, 라벨을 저장한 시각(`updatedAt`)이 `countedFrom`보다 뒤인 것. `countedFrom`은 힌트를 적거나 고친 시각(한 번도 없으면 null = 처음부터). 지운 힌트는 다시 세지 않는다.
* **힌트가 필요한 칸**(`needsHint`): 틀린 횟수 2 이상이고, 건너뛰지 않았거나 건너뛴 뒤에 또 틀렸을 때. `reason`: 힌트가 없으면 `NO_HINT`("힌트를 적어 주세요"), 있으면 `HINT_NOT_WORKING`("힌트를 고쳐 주세요"). 두 번이 되기 전에도 언제든 적을 수 있다.
* 힌트는 (1) **다음 수집 요청**에 "운영자 힌트(칸별)" 절로(배치 `context`의 `hints`), (2) **방법 알아내기**에 칸마다 "운영자 힌트"로 넘어간다. 힌트를 적거나 고치면 그 칸에 정답을 남긴 가장 최근 결과로 방법 알아내기를 요청해(`trigger: HINT`) 스킬에도 반영한다.

| 메서드 · 경로 | 인가 | 요청 | 성공 응답 |
| --- | --- | --- | --- |
| GET /v1/programs/{id}/collection/hints | ADMIN | 없음 | 200 모든 칸(13개, 칸 차례)의 힌트 상태 |
| PUT /v1/programs/{id}/collection/hints/{field} | ADMIN | `{body}` | 200 그 칸의 힌트 상태. 글이 비었거나 500자 넘으면 400 `body` |
| DELETE /v1/programs/{id}/collection/hints/{field} | ADMIN | 없음 | 204. 힌트가 없으면 404 `HINT_NOT_FOUND` |
| POST /v1/programs/{id}/collection/hints/{field}/dismiss | ADMIN | 없음 | 200 그 칸의 힌트 상태(건너뛰기: 이번 안내만 닫음) |

힌트 상태:

```json
{
  "field": "applyUrl", "fieldLabel": "신청 링크",
  "hint": {"body": "신청 링크는 모집 페이지 상단 \"지원하기\" 버튼의 주소. …", "updatedAt": "…",
           "updatedBy": "…", "updatedByUser": {"id": "…", "handle": "…", "name": "…"}},   // 글이 없으면 null
  "countedFrom": "2026-11-24T00:50:47+09:00",
  "dismissedAt": null,
  "wrongCount": 2, "lastWrongAt": "…",
  "needsHint": true, "reason": "NO_HINT"            // needsHint가 아니면 reason은 null
}
```

## 수집 대상 찾기

계약 "수집 대상 찾기(2026-11-24)": 어떤 시리즈를 수집할지는 조직마다 **한 번** 키워드 검색으로 찾는다. 배치가 Claude(내장 `WebSearch` + `fetch_page`)로 "조직 이름 + 키워드"를 검색해 그 조직이 열거나 주최하는 시리즈의 후보를 올리고, 운영자가 확인해 시리즈(프로그램)로 만들며 수집을 켠다.

```
배치(짧은 확인 15초마다)                      POST /v1/collector/discoveries/claim?auto=false   운영자가 누른 "다시 찾기" 하나
배치(정기 확인 5분마다, COLLECTION_DISCOVER_ENABLED일 때)
                                              POST /v1/collector/discoveries/claim?auto=true    자동 찾기 차례의 조직(COLLECTION_DISCOVER_PER_POLL개)
  → Claude CLI(WebSearch, fetch_page · submit_candidate · finish)
       submit_candidate 한 번 = POST /v1/collector/discoveries/{id}/candidates (서버 판정이 Claude에게 돌아간다)
  → POST /v1/collector/discoveries/{id}/finish   찾은 것이 있으면 FOUND, 없으면 NONE(제외), 실패면 FAILED
어드민
  → 현황 GET /v1/collection/discovery/overview, 조직 목록 GET /v1/collection/discovery/organizations
  → 후보 확인: 시리즈로 만들기 POST /v1/collection/candidates/{id}/approve · 버리기 …/dismiss
  → 조직: 다시 찾기 POST …/organizations/{id}/requests · 제외 풀기 DELETE …/organizations/{id}/exclusion
  → 키워드 GET · PUT /v1/collection/discovery/keywords
```

### 찾기 대상

등록된 조직은 운영에 5만 개 남짓이다(가져오기로 들어온 학교 · 학과 · 회사 · 정부기관, 2026-11-24 공개 목록 52,540개). 모두 찾으면 구독 사용량으로 감당할 수 없어 **찾기 대상**을 이렇게 정했다(`JooqCollectionDiscoveryRepository.target`):

* 확인된 조직(`verified`) 가운데
* 운영자가 등록한 조직(가져오기로 들어오지 않은 조직, `import_snapshot`이 없음), **또는** 연합동아리(`kind = CLUB`), **또는** 프로그램이 하나라도 있는 조직, **또는** 이미 찾기 상태가 있는 조직(운영자가 "다시 찾기"를 누른 조직).
* 그래서 가져오기로 들어온 학교 · 학과 · 회사 · 정부기관은 프로그램이 없으면 자동으로 찾지 않는다. 운영자는 어느 확인된 조직이든 "다시 찾기"로 찾게 할 수 있고, 그때부터 찾기 대상이 된다. 미확인 조직은 찾지 않는다(409 `ORGANIZATION_UNVERIFIED`, 프로그램을 붙일 수 없어서).
* 자동 찾기 차례: 상태 행이 없는(아직 안 찾은) 대상 조직을 프로그램이 있는 조직 → 연합동아리 → 나머지, 같으면 먼저 등록된 조직부터 고른다. **새로 등록된 조직은 다음 차례에 한 번** 찾는다(상태 행이 없으므로).

### 조직의 찾기 상태

조직마다 하나(`collection_org_discoveries`). 응답의 `status` · `statusLabel`(화면 문구) · `excluded`:

| `status` | 화면 문구 | 뜻 | 다음 |
| --- | --- | --- | --- |
| `NOT_SEARCHED` | 아직 안 찾음 | 상태 행이 없음 | 자동 찾기 차례가 오면 찾는다 |
| `QUEUED` | 찾기 대기 | 운영자가 "다시 찾기"를 누름(`requestedAt`) | 다음 짧은 확인(15초)에 찾는다. 자동 찾기가 꺼져 있어도 |
| `RUNNING` | 찾는 중 | 배치가 가져감 | 한 시간 넘게 그대로면 다음 claim 때 `FAILED` |
| `FOUND` | 후보 있음 | 새 후보 · 이미 있는 시리즈 · 이미 올라온 후보 가운데 하나라도 찾음 | 다시 찾지 않는다 |
| `NONE` + `excluded: true` | 찾아 봤지만 없음(제외) | 찾은 것이 하나도 없음(이미 있는 시리즈에 이어진 것도 없음) | **다음 찾기에서 제외**. 다시 찾지 않는다 |
| `NONE` + `excluded: false` | 찾아 봤지만 없음(제외 풀림) | 운영자가 제외를 풂 | 다시 찾지는 않는다(필요하면 "다시 찾기") |
| `FAILED` | 실패 | 인증 · 한도 · 오류로 끝났고 찾은 것이 없음(`lastRun.error`) | "없음"으로 치지 않는다. 자동 찾기가 6시간 뒤 다시 고른다(이어서 3번 실패하면 그 뒤로는 운영자의 "다시 찾기"만, `failureCount`) |

* **한 번 찾아 본 조직은 다시 찾지 않는다**(`FOUND` · `NONE`). 운영자의 "다시 찾기"만 다시 돈다. 실패한 실행이라도 그 전에 찾은 것이 있으면(제출이 올라감) `FOUND`다(결과가 있으니 다시 찾지 않는다, 실행에는 `FAILED`와 이유가 남는다).
* **제외의 뜻**(2026-11-24 사용자가 정리한 흐름 "시리즈가 없는 경우 다음 검색에서 제외"): 제외는 **찾기에만** 해당한다. 그 조직은 자동 찾기에서 빠지고(다시 찾지 않음), 어드민의 대상 목록에서 `excluded=true`로 걸러 볼 수 있다. **이미 켜 둔 시리즈 수집은 끄지 않는다**: 후보가 없었다는 것은 그 조직의 이미 있는 시리즈도 이번 검색에서 못 찾았다는 뜻이지만, 운영자가 손으로 켠 수집을 자동으로 끄면 놀랍고, 검색 한 번의 결과로 수집을 끊을 만큼 찾기가 확실하지 않다.
* 제외 풀기는 표시만 바꾼다(`excluded: false`). 다시 찾으려면 "다시 찾기"를 누른다. 다시 찾아 무언가 나오면 제외가 풀리고, 또 없으면 다시 제외된다.

### 키워드

* 기본값: 대회 · 공모전 · 동아리 · 컨퍼런스 · 해커톤 · 부트캠프 · 교육 과정 · 세미나 · 밋업 · 연수 · 인재 양성 · 아카데미 · 멘토링 · 서포터즈(앞의 아홉은 V94, 뒤의 다섯은 V100이 더함 — "연수생 모집"으로 알리는 SW 마에스트로가 앞의 아홉으로는 잡히지 않았다. V100은 운영자가 고치지 않은 기본값 그대로일 때만 바꾼다). Claude는 비슷한 키워드를 두세 개씩 묶어 검색한다(검색 한도 16번 안에서). 운영자가 고친다(`PUT /v1/collection/discovery/keywords {keywords}`, 1~20개, 하나에 1~20자, 앞뒤 공백을 지우고 같은 것은 하나로, 틀리면 400 `keywords`).
* 실행은 시작할 때의 키워드를 `keywords`로 남긴다. 키워드를 바꿔도 이미 찾은 조직을 다시 찾지 않는다(필요한 조직은 "다시 찾기").

### Claude에게 주는 것

* 시스템 프롬프트: `batch/src/main/resources/prompts/discover-system.md`. 조직이 **직접 열거나 주최하는** 것만(후원 · 협찬 · 상금 · 심사 · 장소 제공 · 참가 · 수상 · 강연자 파견 제외, 공동 주최는 주최 · 주관에 이름이 있을 때만). **주최와 운영이 다른 시리즈**(2026-11-24, 사용자 결정): 그 조직이 주최(사업 주체 · 주무 부처)하고 산하 · 위탁 기관 · 재단 · 협회가 주관 · 운영하는 시리즈도 그 조직의 후보다(예: 과학기술정보통신부의 SW 마에스트로, 운영 한국정보산업연합회). 공식 사이트에 조직 이름이 없으면 주최를 확인한 페이지(보도 자료 · 사업 공고 · 공식 사이트의 다른 페이지)를 받아 그 구절을 근거로 남기고, `websiteUrl`은 그대로 시리즈의 공식 사이트다. 실제 찾기(2026-11-24, 로컬, 기본 모델 haiku, 과학기술정보통신부 한 곳): AI·SW마에스트로(근거: swmaestro.ai의 사업 소개 페이지 "과학기술정보통신부와 정보통신기획평가원, 한국정보산업연합회에서는 … 운영하고 있습니다")와 한이음 드림업("과학기술정보통신부가 주최하고 …")이 근거 확인(`evidenceVerified: true`)으로 올라왔다. 비용 0.24달러, 차례 34, 페이지 14. 비슷한 키워드는 묶어 검색, **되풀이되는 시리즈**만(일회성 행사 제외, 확실하지 않으면 `recurring: false`), **공식 사이트를 `fetch_page`로 받아 확인한 것**만, 채용 공고 · 제품 홍보 · 고객 이벤트 · 투자 · 사업 공고 · 뉴스 기사 자체 · 다른 조직의 것 · 버린 후보 제외, 하위 조직(계열사 · 부서)이 여는 것은 그 조직 차례에(단 이 조직의 브랜드를 달고 여는 것은 냄), 상위 조직의 것은 새 후보로 내지 않음(이미 있는 시리즈면 가리켜 냄), **이름이 조금 달라도 이미 있는 시리즈와 같으면 `existingProgramId`로 그 시리즈를 가리켜 냄**(약칭 · 영문 이름 · 조직 이름 붙음 · 상위 · 하위 조직에 걸침 · 공식 사이트의 회차 꼬리 · 이미 있는 시리즈의 한 기수 · 과정, 예와 함께), 대상(어린이 · 청소년) · 해외 현지 · 최근에 열리지 않음으로 거르지 않음(2026-11-24, 사용자 결정), 지역 지부 · 트랙은 시리즈 하나로(따로 운영되는 별개 프로그램이면 각각), 이름은 회차 · 연도를 뺀 공식 표기.
* 요청(`DiscoveryRunner.request`): `조직: <이름>`, 종류, 홈페이지, 상위 조직, 하위 조직(조직 이름이 든 것 먼저, 30개까지), 키워드, 정부기관(`GOVERNMENT`) 조직이면 "추가 검색"(산하 · 위탁 기관이 운영하는 인재 양성 사업을 찾는 검색을 한두 번 더, 예: "<조직> 주최 인재 양성 사업", "<조직> 지원 SW 교육 연수생 모집"), 한도(검색 · 페이지 · 차례), "이미 있는 시리즈"(조직 가족 — 그 조직 · 상위 조직 · 하위 조직 — 의 프로그램과 숨긴 프로그램. 줄마다 id, 다른 조직의 것이면 조직 이름, 숨김 표시, 기수(활동) 이름 5개까지. 찾으면 `existingProgramId`로 가리켜 다시 제출: 서버가 이어 기록), "이미 올라온 후보"(확인 대기 · 만듦), "버린 후보"(내지 않는다).
* 도구: `WebSearch`(내장), `fetch_page`(수집과 같은 규칙 · SSRF 검사 · 렌더링, 페이지 한도 `COLLECTION_DISCOVER_MAX_PAGES`), `submit_candidate`, `finish`.

### 후보 올리기와 대조

`submit_candidate {name, kind, websiteUrl, description, recurring, evidence: [{url, quote}], existingProgramId}`를 배치(`DiscoveryToolbox`)가 먼저 본다:

1. `name` · `kind` · `websiteUrl` · `evidence`가 없으면 모양 오류.
2. **공식 사이트 확인**: `websiteUrl`을 이번 실행에서 `fetch_page`로 받지 않았으면(요청 주소 · 리다이렉트 뒤 주소, 끝의 `/` · 조각 무시) 올리지 않고 "받아서 확인한 뒤 다시 제출하라, 받을 수 없으면 내지 않는다"를 돌려준다. 그래서 공식 사이트를 받을 수 없는 후보는 올라오지 않는다(실제 카카오 찾기에서 Claude가 "공식 사이트 주소 접근 불가"로 넷을 내지 않았다).
3. **근거 구절 대조**: 근거마다 `quote`를 그 근거의 `url` 페이지(공식 사이트가 아니어도 된다: 주최를 확인한 보도 자료 · 사업 공고)를 비롯해 이번 실행에서 `fetch_page`로 받은 페이지 글과 수집의 "근거 구절 대조"와 같은 정리(글자 · 숫자만)로 견준다. 다른 받은 페이지에 있으면 `url`을 그 주소로 고친다. 근거마다 `verified`가 붙는다. 하나라도 맞으면 `evidenceVerified: true`로 올린다. 하나도 맞지 않으면 **처음 한 번은 올리지 않고** 다시 내게 하고, 같은 이름이 또 맞지 않으면 `evidenceVerified: false`(근거 미확인)로 올린다.
4. 서버(`POST /v1/collector/discoveries/{id}/candidates`)가 값을 확인한다(400 `detail`에 칸 이름: `name` 1~100자, `kind`는 프로그램 종류 값, `websiteUrl` https 500자, `evidence` 1~5개 · 구절 500자로 자름, `description` 200자로 자름, `existingProgramId`는 요청의 "이미 있는 시리즈" 가운데 하나). 거절 수는 배치가 세어 닫을 때 올린다.

### 중복

그 조직의 **조직 가족**(그 조직 · 상위 조직 · 하위 조직) 안에서 견준다(`DiscoveryKeys`, 2026-11-24에 가족으로 넓힘 — 실제 찾기에서 "삼성 / SSAFY"가 있는데 "삼성전자 / 삼성청년SW·AI아카데미(SSAFY)", "에스케이쉴더스 / SK쉴더스 루키즈"가 있는데 상위 조직 "쉴더스 / SK쉴더스 루키즈"가 새 후보로 올라왔다):

* **이름 열쇠**: 호환 정규화(NFKC) · 소문자, 앞뒤의 회차 · 연도 꼬리("제12회" · "15기" · "3차" · "2026" · "2026년" · "'25" · "시즌 3" · "season 3" · "vol.2" · "3rd", 괄호에 든 것도)를 떼고 글자 · 숫자만. 떼고 남는 것이 없으면 꼬리째. 예: "카카오테크 부트캠프 5기" = "카카오 테크 부트캠프" = "카카오테크부트캠프", "FEConf 2025" = "feconf", "제12회 공개SW 개발자대회" = "공개SW개발자대회".
* **다른 이름**(`nameAliases`): 이름 열쇠와 함께 괄호를 뗀 이름의 열쇠, 괄호 속 영문 대문자 약칭(3~10자)도 견준다. 예: "삼성청년SW·AI아카데미(SSAFY)" = "SSAFY". "(온라인)" 같은 설명 괄호는 약칭으로 치지 않는다. 그 밖의 다른 이름("SLASH"와 "TOSS SLASH", "SCPC"와 "Samsung Collegiate Programming Challenge")은 Claude가 `existingProgramId`로 가리킨다.
* **공식 사이트 열쇠**: 호스트(소문자, 앞의 `www.` 뗌) + 경로(소문자, 끝의 `/` · `index.html|htm|do|php|jsp` 뗌), 질의 · 조각 빼고. 가족 조직의 홈페이지 도메인(`homepageDomain`)만 가리키는 열쇠는 견주지 않는다(조직 첫 화면을 공식 사이트로 낸 다른 시리즈가 모두 같아지므로). 열쇠가 같거나 **줄기**(`websiteStem`: 경로 끝의 숫자 · 연도 꼬리를 뗀 것)가 같으면 같은 사이트다. 꼬리는 글자에 붙은 숫자(`slash-24` · `slash24` · `slash_2024`)와 연도만인 마지막 마디(`/2025`)만 떼고, 숫자만인 다른 마디(`/events/123`, 글 번호일 수 있음)는 두며, 경로가 없는 열쇠는 그대로다. 예: `toss.im/slash` = `toss.im/slash-24`.
* 판정(먼저 맞는 것):
    1. 배치가 `existingProgramId`로 가리킨 프로그램이 있거나, 가족 조직의 **프로그램**(숨긴 것 포함, 그 조직의 것 먼저)과 이름(다른 이름 포함)이나 공식 사이트가 같으면 → `LINKED`: 그 시리즈에 이어 기록한다(찾았다는 사실 · 근거만, 프로그램 · 수집 설정은 건드리지 않음). 그 프로그램을 가리키는 후보 행(만든 후보 `APPROVED`나 이음 `LINKED`)이 있으면 그 행의 `seenCount` · `lastSeenAt` · `lastRunId`를 늘리고, 없으면 `LINKED` 행을 만든다.
    2. 그 조직에 이미 올라온 **후보**(`LINKED` 밖)와 이름(다른 이름 포함)이나 공식 사이트가 같으면: 버린 후보(`DISMISSED`)면 → `DISMISSED`(받지 않음, 찾은 수에 세지 않는다, "운영자가 버린 후보와 같다. 다시 내지 않는다"), 아니면 → `KNOWN`(그 후보에 이어 기록, 새 근거는 주소가 다르면 5개까지 더함).
    3. 아니면 → `NEW`: 새 후보(`PENDING`).
* 그래서 **버린 후보는 다시 올라오지 않는다**. 같은 조직에서 이름 열쇠는 하나뿐이다(`LINKED` 제외, 유일 색인).

### 후보 확인(운영자)

* 시리즈로 만들기(승인, `POST /v1/collection/candidates/{id}/approve`): 확인 대기(`PENDING`)만(아니면 409 `CANDIDATE_NOT_PENDING`). 본문은 모두 선택이고 빼면 후보 값 · 기본값이다.
    1. **프로그램 만들기**(`ProgramService.create`, 운영자로): 조직 = 후보의 조직, 이름 · 종류 · 설명 · 공식 사이트 = 후보 값(본문 `name` · `kind` · `description` · `websiteUrl`로 고침), 공개 범위는 조직 프로그램 기본(`PUBLIC`), 태그 · 이미지 없음. 같은 이름의 프로그램이 있으면 409 `PROGRAM_NAME_TAKEN`(후보는 그대로 확인 대기).
    2. **수집 설정**(`CollectionService.saveSettings`): `enabled` 기본 true, `intervalDays` 기본 7, `sourceUrls` 기본 `[공식 사이트]`, `autoPublish` 기본 false.
    3. 후보를 `APPROVED`(`programId`, `decidedAt` · `decidedBy`)로.
    4. `collectNow: true`면 이어서 "지금 수집하기"(`requestNow`, 다음 짧은 확인에 수집).
    * 프로그램 만들기는 자기 트랜잭션에서 돈다(업로드를 붙이는 쪽). 2 · 3이 실패하면 프로그램은 남는다(드묾: 설정 값이 틀린 경우 400).
* 버리기(`POST /v1/collection/candidates/{id}/dismiss`): `DISMISSED`. 다시 올라오지 않는다(위 "중복" 2).
* 근거 미확인(`evidenceVerified: false`) 후보는 어드민이 표시해 운영자가 근거 주소를 열어 보고 판단한다.

### API

운영자(ADMIN):

| 메서드 · 경로 | 요청 | 성공 응답 |
| --- | --- | --- |
| GET /v1/collection/discovery/overview | 없음 | 200 전체 현황(아래) |
| GET /v1/collection/discovery/keywords | 없음 | 200 `{keywords, updatedAt, updatedBy, updatedByUser}` |
| PUT /v1/collection/discovery/keywords | `{keywords: ["대회", …]}` | 200 같은 모양. 틀리면 400 `keywords` |
| GET /v1/collection/discovery/organizations?status=&excluded=&q=&page=&size= | 없음 | 200 `{items: [대상 조직], totalCount}` 이름 순. `status`는 위 표의 값(`NOT_SEARCHED` 포함), `excluded` true · false, `q`는 이름에 든 글(100자까지). `size` 1~100(기본 50) |
| GET /v1/collection/discovery/organizations/{id} | 없음 | 200 조직 하나(아래). 없는 조직 404 |
| POST /v1/collection/discovery/organizations/{id}/requests | 없음 | 200 조직 하나(`status: QUEUED`). 다시 찾기 = 지금 찾기. 찾는 중이면 409 `DISCOVERY_IN_PROGRESS`, 미확인 조직 409 `ORGANIZATION_UNVERIFIED`. 이미 대기면 그대로 200 |
| DELETE /v1/collection/discovery/organizations/{id}/exclusion | 없음 | 200 조직 하나. 제외되지 않은 조직 409 `NOT_EXCLUDED` |
| GET /v1/collection/discovery/runs?organizationId=&page=&size= | 없음 | 200 `{items: [찾기 실행], totalCount}` 최신순 |
| GET /v1/collection/discovery/runs/{id} | 없음 | 200 찾기 실행. 없으면 404 `DISCOVERY_NOT_FOUND` |
| GET /v1/collection/candidates?organizationId=&status=&page=&size= | 없음 | 200 `{items: [후보], totalCount}` 최신순. `status`: `PENDING` · `APPROVED` · `DISMISSED` · `LINKED` |
| GET /v1/collection/candidates/{id} | 없음 | 200 후보. 없으면 404 `CANDIDATE_NOT_FOUND` |
| POST /v1/collection/candidates/{id}/approve | 선택 `{name, kind, websiteUrl, description, enabled, intervalDays, sourceUrls, autoPublish, collectNow}` | 200 후보(`APPROVED`, `programId` · `programName`) |
| POST /v1/collection/candidates/{id}/dismiss | 없음 | 200 후보(`DISMISSED`) |

전체 현황:

```json
{
  "targetCount": 41,                  // 찾기 대상 조직 수(위 "찾기 대상")
  "searchedCount": 12,                // 찾아 본 수(FOUND + NONE)
  "excludedCount": 4,                 // 제외된 수(excluded)
  "statusCounts": {"NOT_SEARCHED": 27, "QUEUED": 1, "RUNNING": 0, "FOUND": 8, "NONE": 4, "FAILED": 1},
  "candidateCounts": {"PENDING": 5, "APPROVED": 2, "DISMISSED": 1, "LINKED": 9},
  "keywords": ["대회", "공모전", "동아리", "컨퍼런스", "해커톤", "부트캠프", "교육 과정", "세미나", "밋업", "연수", "인재 양성", "아카데미", "멘토링", "서포터즈"]
}
```

대상 조직(목록의 한 줄, 조직 하나의 `target`):

```json
{
  "organizationId": "92c53351-…", "organizationName": "카카오", "organizationKind": "COMPANY", "parentName": null,
  "programCount": 2,
  "status": "FOUND", "statusLabel": "후보 있음", "excluded": false,
  "requestedAt": null, "requestedBy": null, "requestedByUser": null,   // 다시 찾기를 누른 운영자(가져가면 requestedAt은 null)
  "failureCount": 0,                     // 이어서 실패한 수(성공하면 0)
  "searchedAt": "2026-11-24T01:31:26+09:00",   // 마지막으로 끝까지 찾은 시각
  "updatedAt": "…",
  "lastRun": { "…": "찾기 실행(아래)" },
  "candidateCounts": {"PENDING": 1, "APPROVED": 0, "DISMISSED": 0, "LINKED": 2}
}
```

조직 하나: `{target: 대상 조직, runs: [찾기 실행 최근 10개], candidates: [그 조직의 후보 모두(LINKED 포함), 먼저 찾은 것부터]}`.

찾기 실행:

```json
{
  "id": "…", "organizationId": "…", "organizationName": "카카오",
  "trigger": "MANUAL",                  // AUTO(자동 찾기 차례) | MANUAL(운영자의 다시 찾기)
  "status": "SUCCEEDED",                // RUNNING | SUCCEEDED | FAILED
  "keywords": ["대회", "…"],
  "foundCount": 3,                       // candidateCount + linkedCount + knownCount. 0이면 찾아 봤지만 없음
  "candidateCount": 1, "linkedCount": 2, "knownCount": 0, "rejectedCount": 0,
  "model": "claude-haiku-5-5",
  "stats": {"durationMs": 87588, "turns": 34, "costUsd": 0.196, "pages": 12, "renderedPages": 0, "submitted": 3,
            "outcomes": {"NEW": 1, "LINKED": 2}, "evidence": {"verified": 3, "unverified": 0, "retried": 0},
            "maxTurnsHit": false, "stopReason": "finish: 검색: 카카오 대회·공모전, … 미제출: …",
            "usage": {"inputTokens": 22, "outputTokens": 11955, "cacheCreationInputTokens": 63069, "cacheReadInputTokens": 422580, "webSearchRequests": 0},
            "calls": [{"name": "fetch_page", "url": "https://kakaotechbootcamp.com/", "result": "받음"},
                      {"name": "submit_candidate", "url": "https://www.kakaoairookiecamp.com/", "result": "받음: 새 후보(운영자 확인 대기)"}]},
  "error": null,
  "requestedBy": "…", "requestedByUser": {"id": "…", "handle": "…", "name": "…"},
  "startedAt": "…", "finishedAt": "…"
}
```

* `stats`는 수집 실행 `stats`와 같은 키에 `submitted`(서버에 넘긴 제출) · `outcomes`(서버 판정별 수)를 더한 것이다. `calls[].name`은 `fetch_page` · `submit_candidate` · `finish`. `stopReason`의 `finish:` 뒤는 Claude가 적은 "무엇을 검색했고 무엇을 왜 내지 않았는지"다(화면에 그대로 보이면 운영자가 판단하기 좋다).
* **검색 횟수는 재지 못한다**: 내장 `WebSearch`는 배치가 보지 못하고, CLI의 `usage.webSearchRequests`도 실제 찾기에서 0이었다(Claude가 검색했는데도). 검색 한도(`COLLECTION_DISCOVER_MAX_SEARCHES`)는 요청에 적어 지키게 하고, 실제로는 차례 · 비용 · 시간 한도가 묶는다. 실제 수는 `stopReason`의 Claude 보고(예: "약 12회")로 본다.

후보:

```json
{
  "id": "…", "organizationId": "…", "organizationName": "카카오",
  "status": "PENDING",                 // PENDING 확인 대기 | APPROVED 시리즈로 만듦 | DISMISSED 버림 | LINKED 이미 있는 시리즈에 이음
  "name": "카카오 AI 루키 캠프", "kind": "BOOTCAMP", "websiteUrl": "https://www.kakaoairookiecamp.com/",
  "description": "…", "recurring": true,
  "evidence": [{"url": "https://www.kakaoairookiecamp.com/", "quote": "카카오 AI 루키 캠프 공식 홈페이지. …", "verified": true}],
  "evidenceVerified": true,            // false면 "근거 미확인"
  "programId": null, "programName": null,   // APPROVED · LINKED면 그 시리즈
  "runId": "…", "lastRunId": "…",      // 처음 찾은 실행 · 마지막으로 찾은 실행
  "seenCount": 1, "createdAt": "…", "lastSeenAt": "…",
  "decidedAt": null, "decidedBy": null, "decidedByUser": null
}
```

화면 문구(후보 `status`): `PENDING` 확인 대기, `APPROVED` 시리즈로 만듦, `DISMISSED` 버림, `LINKED` 이미 있는 시리즈. 종류(`kind`)의 화면 이름은 [프로그램 API](program.md) "종류".

배치(서비스 토큰):

| 메서드 · 경로 | 요청 | 성공 응답 |
| --- | --- | --- |
| POST /v1/collector/discoveries/claim?auto= | 없음 | 200 찾기 데이터(아래) · 204. 운영자가 요청한 조직이 먼저, `auto=true`면 그다음 자동 찾기 차례(아직 안 찾은 대상 조직, 또는 실패가 3번보다 적고 6시간 지난 조직). 한 시간 넘게 `RUNNING`인 실행은 먼저 `FAILED` |
| POST /v1/collector/discoveries/{id}/candidates | `{name, kind, websiteUrl, description, recurring, evidence: [{url, quote, verified}], evidenceVerified, existingProgramId}` | 201 `{candidateId, outcome(NEW · LINKED · KNOWN · DISMISSED), status, programId, programName}`. 닫힌 실행 409 `DISCOVERY_FINISHED`, 값이 틀리면 400 |
| POST /v1/collector/discoveries/{id}/finish | `{status(SUCCEEDED · FAILED), rejectedCount, error, model, stats}` | 200 찾기 실행. 이미 닫혔으면 그대로 |

```json
{
  "discoveryId": "…", "trigger": "MANUAL",
  "organization": {"id": "…", "name": "카카오", "kind": "COMPANY", "homepageDomain": null, "parentName": null,
                   "childNames": ["카카오게임즈", "카카오뱅크", "…"]},
  "keywords": ["대회", "…"],
  "knownPrograms": [{"id": "…", "name": "카카오테크 부트캠프", "kind": "BOOTCAMP", "websiteUrl": "https://kakaotechbootcamp.com/",
                     "organizationId": "…", "organizationName": "카카오", "hidden": false,
                     "roundNames": ["카카오테크 부트캠프 3기", "카카오테크 부트캠프 2기"]}],
  "candidates": [{"name": "카카오 AI 루키 캠프", "status": "PENDING", "websiteUrl": "https://…", "programId": null}]
}
```

### 속도와 한도

* 한 번의 확인에 조직 하나씩: 짧은 확인(15초)마다 운영자 요청 하나, 정기 확인(5분)마다 자동 찾기 `COLLECTION_DISCOVER_PER_POLL`(기본 1)개. 대상 조직 40개면 자동 찾기로 3시간 남짓이다.
* 조직 하나의 한도: 차례 `COLLECTION_DISCOVER_MAX_TURNS`(32), 페이지 `COLLECTION_DISCOVER_MAX_PAGES`(15), 검색 `COLLECTION_DISCOVER_MAX_SEARCHES`(16, 프롬프트로만), 비용 환산 `COLLECTION_DISCOVER_MAX_BUDGET_USD`(0.50달러), 시간 `COLLECTION_DISCOVER_TIMEOUT`(10분). 모델 `COLLECTION_DISCOVER_MODEL`(비면 수집 모델 `COLLECTION_MODEL`, 기본 haiku).
* **켜는 값**: `COLLECTION_DISCOVER_ENABLED`(기본 false)는 **자동 찾기만** 켠다. 꺼져 있어도 운영자가 "다시 찾기"를 누른 조직은 돈다(배치 자체 `COLLECTION_ENABLED`가 켜져 있을 때). 운영자가 누른 것은 그 조직 하나에 비용을 쓰겠다는 뜻이고, 자동 찾기를 켜기 전에 몇 조직으로 시험해 볼 수 있어서다("지금 수집하기"가 수집을 켜지 않은 시리즈도 한 번 도는 것과 같다).
* 실제 찾기 두 번(2026-11-24, 로컬, haiku, 운영 데이터를 본뜬 조직):

| 조직 | 결과 | 차례 | 페이지 | 비용 | 시간 |
| --- | --- | --- | --- | --- | --- |
| 카카오(회사, 프로그램 2 · 하위 조직 93) | 새 후보 1(카카오 AI 루키 캠프), 이미 있는 시리즈 2(카카오테크 부트캠프 · if(kakao)), Claude 보고 검색 약 12회, 페이지 한도에 닿음 | 34 | 12 | 0.196달러 | 87.6초 |
| 코테이토(연합동아리, 프로그램 1) | 이미 있는 시리즈 1(코테이토), 검색 3회, 코커톤은 전용 페이지 · 되풀이 흔적이 없어 내지 않음 | 8 | 2 | 0.041달러 | 24.7초 |

### 저장

V94(`V94__collection_discovery.sql`, 2026-11-24): 표 넷을 더하고 설정 한 행을 넣는다. 이미 있는 표 · 행은 건드리지 않는다.

* `collection_discovery_settings`: 한 행(`id = 1`), `keywords` 글 배열(1~20개).
* `collection_discovery_runs`: 찾기 실행. 수(`candidate_count` · `linked_count` · `known_count` · `rejected_count`), `keywords`, `stats` jsonb. 조직을 지우면 함께.
* `collection_org_discoveries`: 조직마다의 찾기 상태(`organization_id` 기본 키). `status`(`QUEUED` · `RUNNING` · `FOUND` · `NONE` · `FAILED`, 행이 없으면 아직 안 찾음), `excluded`, `requested_at` · `requested_by`, `failure_count`, `last_run_id`, `searched_at`.
* `collection_candidates`: 후보 · 이음. `name_key` · `website_key`(위 "중복"), `evidence` jsonb, `program_id`(프로그램을 지우면 null). 유일 색인: `(organization_id, name_key)`(`LINKED` 밖), `(organization_id, program_id)`(`LINKED`만).
* 배포 메모: 표만 더한다. 이전 서버로 되돌려도 뜬다(새 표를 모른다).

## 일치율 추이

`GET /v1/collection/accuracy?programId=` → `{runs, optimizations}`.

* `runs`: 그 시리즈의 최근 실행 30개 가운데 라벨(글 피드백 제외)이 있는 실행마다 `{runId, runDate, labelled, compared, correct, accuracy, commonVersion, programVersion}`. 칸별로 원본이나 정답에 값이 있는 칸을 견준 수(`compared`)와 고치지 않은 칸 수(`correct`). 오래된 것부터.
* `optimizations`: 최적화 실행들(잰 일치율 전후). `programId`를 빼면 공통 지침 최적화만.

## 설정 · 실행 기록

| 메서드 · 경로 | 인가 | 요청 | 성공 응답 |
| --- | --- | --- | --- |
| GET /v1/collection/programs | ADMIN | 없음 | 200 설정이 있는 시리즈들 `[{programId, programName, settings, lastRun, pendingCount}]`. `lastRun`은 실행과 같은 모양이고 `uploadedCount` · `itemCounts`가 채워져 있다 |
| GET /v1/programs/{id}/collection | ADMIN | 없음 | 200 설정(행이 없으면 꺼짐 · 7일) |
| PUT /v1/programs/{id}/collection | ADMIN | `{enabled, intervalDays, sourceUrls, autoPublish}` | 200 설정 |
| POST /v1/programs/{id}/collection/requests | ADMIN | 없음 | 200 설정(`requestedAt`). 다시 수집 = 지금 수집하기(위 "다시 수집") |
| GET /v1/collection/programs/{id}/loop | ADMIN | 없음 | 200 흐름 상태(위 "흐름 상태") |
| GET /v1/collection/learnings?programId= · GET …/{id} | ADMIN | 없음 | 200 방법 알아내기(위 "방법 알아내기 응답") |
| GET · PUT · DELETE /v1/programs/{id}/collection/hints/…, POST …/{field}/dismiss | ADMIN | 위 "힌트" | |
| GET /v1/collection/runs?programId=&page=&size= | ADMIN | 없음 | 200 `{items: [실행], totalCount}` 최신순 |
| GET /v1/collection/runs/{id} | ADMIN | 없음 | 200 실행 |
| GET /v1/collection/items?programId=&status=&runId=&page=&size= | ADMIN | 없음 | 200 `{items: [결과], totalCount}` 최신순(`runId`면 올린 순) |
| GET /v1/collection/items/{id} | ADMIN | 없음 | 200 결과(라벨 포함) |
| POST /v1/collection/items/{id}/publish | ADMIN | 없음 | 200 결과(`APPLIED`). 확인 대기가 아니면 409 `ITEM_NOT_PENDING`, 반영 실패는 그 오류(이유는 결과 `error`에도) |
| POST /v1/collection/items/{id}/dismiss | ADMIN | 없음 | 200 결과(`DISMISSED`) |
| PUT · DELETE /v1/collection/items/{id}/label | ADMIN | 위 "정답 라벨" | 200 결과 · 204 |
| GET · POST /v1/collection/instructions, GET /v1/collection/instructions/{id}, POST …/{id}/activate · …/{id}/discard | ADMIN | 위 "지침과 판" | |
| GET · POST /v1/collection/optimizations, GET …/{id} | ADMIN | 위 "지침 최적화" | |
| GET /v1/collection/accuracy?programId= | ADMIN | 없음 | 위 "일치율 추이" |
| GET · POST /v1/collector-tokens, DELETE …/{id} | ADMIN | `{name}`(50자) | 201 `{id, name, hint, createdAt, lastUsedAt, revokedAt, token}`(`token`은 발급 응답에만) |

* 설정: `intervalDays` 1~90(기본 7), `sourceUrls` https 500자 10개까지(같은 주소는 하나로), 틀리면 400. 없는 프로그램 404(숨긴 프로그램도 된다).
* 다시 수집(= 지금 수집하기): 켜지 않은 시리즈도 한 번 돈다. 하루 한 번에 걸리지 않는다(2026-11-24 바뀜, 전에는 409 `ALREADY_COLLECTED_TODAY`). 하루 10번을 넘으면 409 `MANUAL_LIMIT_REACHED`, 도는 중이면 409 `COLLECTION_IN_PROGRESS`. 배치가 다음 짧은 확인(기본 15초) 때 가져가며 `requestedAt`을 지운다.
* 실행: `{id, programId, programName, runDate, trigger(SCHEDULE · MANUAL), status(RUNNING · SUCCEEDED · FAILED), startedAt, finishedAt, foundCount(Claude가 제출한 수), rejectedCount(서버가 거절한 수), uploadedCount(받은 결과 수), itemCounts(상태별), error, model, commonInstructionId, programInstructionId, stats}`.
    * `itemCounts`: 그 실행이 올린 결과의 상태별 수 `{PENDING: 2, APPLIED: 1, UNCHANGED: 3, …}`. 수가 0인 상태는 키가 없다. `uploadedCount`는 그 합이다. 어느 목록(`GET /v1/collection/programs`의 `lastRun` 포함)에서나 같은 값이다(2026-11-23 고침: 시리즈 목록의 `lastRun`은 비어 왔다).
    * `stats`: 아래 "실행 `stats`". 실행이 열려 있는 동안 · 옛 실행은 null이다.

### 실행 `stats`

배치(`CollectionRunner`)가 실행을 닫을 때(`POST /v1/collector/runs/{id}/finish`의 `stats`) 올리는 값이고 서버는 모양을 가리지 않고 그대로 보관한다. 키는 아래와 같다.

| 키 | 모양 | 뜻 | 없을 때 |
| --- | --- | --- | --- |
| `durationMs` | 정수(밀리초) | 요청 만들기부터 Claude가 끝날 때까지 걸린 시간 | 항상 있다 |
| `pages` | 정수 | 받은 페이지 수(`fetch_page` 성공, 한도 `COLLECTION_MAX_PAGES`) | 항상 있다 |
| `stopReason` | 글 | 끝난 까닭: `finish: <Claude가 적은 이유>` · `finish 없이 끝남` · `차례 한도(<COLLECTION_MAX_TURNS>)` | 항상 있다 |
| `calls` | 목록 | 도구 호출 기록, 80개까지(아래) | 항상 있다(빈 목록일 수 있다) |
| `turns` | 정수 | Claude의 차례 수(`num_turns`) | Claude 실행이 실패하면 없다 |
| `costUsd` | 소수(달러) | 비용 환산(`total_cost_usd`) | Claude 실행이 실패하거나 CLI가 주지 않으면 없다(null) |
| `maxTurnsHit` | 참 · 거짓 | 차례 한도에 닿아 멈췄는지 | Claude 실행이 실패하면 없다 |
| `usage` | 객체 | 토큰 · 검색 수(아래) | Claude 실행이 실패하면 없다 |
| `renderedPages` | 정수 | `pages` 가운데 브라우저로 그린 페이지 수(아래 "브라우저 렌더링") | 2026-11-24 전 실행에는 없다 |
| `evidence` | 객체 | 근거 구절 대조 수 `{verified, unverified, retried}`: 맞아서 올림 · "근거 미확인"으로 올림 · 맞지 않아 올리지 않고 다시 내게 함(아래 "근거 구절 대조") | 2026-11-24 전 실행에는 없다 |

* `calls[]`: `{name, url, result}`. `name`은 `fetch_page` · `submit_activity` · `finish`(내장 `WebSearch`는 배치가 보지 못해 기록되지 않는다), `url`은 받은 주소나 제출의 `sourceUrl`(없으면 null), `result`는 도구 결과 글 300자까지(받은 페이지는 "받음" · 브라우저로 그렸으면 "받음(렌더링)", 제출은 "받음: 새 기수 · 운영자 확인 대기"나 "거절됨 (코드): 이유", 근거를 확인하지 못해 올리지 않은 제출은 "올리지 않음: …", 근거 미확인으로 올린 제출은 결과 글 뒤에 "근거 미확인: …").
* `usage`: `{inputTokens, outputTokens, cacheCreationInputTokens, cacheReadInputTokens, webSearchRequests}`(모두 정수). 로컬 확인용 `fixture` 에이전트는 빈 객체와 비용 0을 준다.
* 화면은 키가 없을 수 있다고 보고 그리면 된다. 실행의 찾은 수 · 거절 수 · 오류는 `stats`가 아니라 실행 본문(`foundCount` · `rejectedCount` · `error`)에 있다.

### 사람 칸(이름 함께 주기)

기록에 남은 운영자 id 칸마다 같은 이름 · 모양의 짝 객체 `…User`가 함께 온다(2026-11-23 더함): `{id, handle, name}`. `id`는 계정 id, `handle` · `name`은 지금 프로필의 핸들 · 닉네임이다. 프로필이 없거나 탈퇴했으면 `handle` · `name`이 null이고, 계정이 지워져 id 칸이 null이면 짝 객체도 null이다. 배치 API 응답에는 채우지 않는다(`handle` · `name`이 null).

| 응답 | id 칸 | 짝 객체 |
| --- | --- | --- |
| 결과 | `decidedBy` | `decidedByUser` |
| 결과의 `label` | `labelledBy` | `labelledByUser` |
| 지침 판 | `createdBy` | `createdByUser` |
| 지침 적용 기록(`activations[]`) | `activatedBy` | `activatedByUser` |
| 최적화(일치율 추이 안의 것 포함) | `requestedBy` | `requestedByUser` |

배치가 올리는 결과 · 자동 반영의 `decidedBy`는 null이라 `decidedByUser`도 null이다. 서비스 토큰 응답에는 만든 사람 칸이 없다.
* 결과: `{id, runId, programId, programName, activityId, kind(NEW · UPDATE), status(PENDING · APPLIED · UNCHANGED · DISMISSED · SUPERSEDED), roundKey, name, sourceUrl, evidenceQuote, collected(원본), effective(반영할 값), autoCorrectedFields, error, collectedAt, createdAt, decidedAt, decidedBy, label, evidenceVerified, comparison}`.
    * `comparison`(2026-11-24 더함): 같은 기수의 앞 결과 · 앞선 정답과 견준 것(위 "앞 결과와 견줌"). 없으면 null.
    * `evidenceVerified`(2026-11-24 더함): 근거 구절이 그 실행에서 받은 `sourceUrl` 페이지 글에 있었는지. `true` 확인함, `false` **근거 미확인**(어드민이 결과 목록 · 상세에 표시해 운영자가 원문을 보고 판단한다), `null` 대조하지 않은 결과(이 칸 전의 결과).

## 근거 구절 대조

1세대 `ActivityVerifier`의 원문 대조를 옮겼다(2026-11-23 결정). 제출의 `evidenceQuote`가 **이번 실행에서 실제로 받은**(`fetch_page`) `sourceUrl` 페이지의 글에 있는지 배치(`AgentToolbox`)가 본다. 서버는 결과를 받아 보관하고 공개만 막는다.

* 견주는 글: 호환 정규화(NFKC) · 소문자로 바꾸고 **글자와 숫자만** 남긴다. 그래서 공백 · 줄바꿈 · 구두점 · 따옴표 · 줄표 · 기호 차이는 무시한다("examples — without needing permission!"도 "examples without needing permission"과 맞다). 정리한 구절이 5자보다 짧으면 맞지 않는 것으로 본다.
* 페이지: 요청한 주소와 리다이렉트 뒤 주소를 모두 기억하고, 조각(`#…`)과 끝의 `/`는 빼고 맞춘다. 브라우저로 그린 페이지는 그린 글, 본문이 거의 빈 페이지는 덧붙인 데이터 글(아래 "브라우저 렌더링")과 견준다. 실행 사이에는 기억하지 않는다.
* 맞으면 `evidenceVerified: true`로 올린다.
* 맞지 않으면 **처음 한 번은 올리지 않고** Claude에게 오류 결과("올리지 않음: <까닭>. sourceUrl 페이지 본문에서 … 그대로 복사해 다시 제출하라")를 돌려준다. 까닭은 "근거 구절이 sourceUrl 페이지 본문에 없음", "sourceUrl은 이번 실행에서 받은 페이지가 아님", "근거 구절은 다른 받은 페이지(<주소>)에 있음. sourceUrl을 그 주소로", "근거 구절이 없거나 너무 짧음" 가운데 하나다. 찾은 수 · 거절 수에 세지 않는다.
* 같은 기수(`roundKey`, 없으면 이름)가 **다시 맞지 않으면 `evidenceVerified: false`로 올린다**("근거 미확인"). 결과는 남고(사실은 맞을 수 있다: 이미지 속 글, 그린 뒤에만 보이는 글 등), 확인 없이 공개인 시리즈여도 운영자 확인을 기다린다.
* 고른 까닭: 1세대는 거절만 했다(저장은 초안이라 운영자가 다시 봤다). 지금은 "확인 없이 공개"가 있어 근거 없는 값이 바로 공개될 수 있고, 반대로 무조건 거절하면 대조가 틀렸을 때(그린 글 · 표 등) 결과를 잃는다. 그래서 한 번은 Claude가 고칠 기회를 주고(대부분 구절을 바꿔 쓴 실수다), 그래도 안 되면 운영자에게 넘긴다. 한 기수에 차례를 최대 한 번 더 쓴다.
* 최적화의 시험 수집도 같은 대조를 지난다(올리지 않는 것만 다르다).

## 브라우저 렌더링

스크립트로 그리는 페이지(받은 HTML의 본문이 거의 빈 페이지)의 글을 얻는 길. 1세대는 Playwright(Java) + Chromium을 이미지에 늘 넣었다.

1. **가벼운 길(늘 켜짐)**: `fetch_page`가 받은 HTML의 본문 글이 300자보다 짧으면 HTML에 이미 실린 데이터를 덧붙인다: 제목 · 메타 설명(`description` · `og:title` · `og:description`), `noscript`, JSON-LD(`application/ld+json`)와 Next.js · Nuxt의 페이지 데이터(`__NEXT_DATA__` · `__NUXT_DATA__`)에 든 글 값(공백이나 한글이 든 것, 주소 · 경로 제외, 2만 자까지). 도구 결과에는 "[페이지에 실린 데이터]" 아래에 붙는다. 브라우저 없이 Next.js · Nuxt처럼 데이터를 HTML에 싣는 사이트는 대개 이것으로 읽힌다.
2. **브라우저(선택, 기본 꺼짐)**: `COLLECTION_RENDER_ENABLED=true`이고 이미지에 브라우저가 있으면, 본문이 짧은 페이지를 헤드리스 Chromium(chrome-headless-shell)으로 실행해 그려진 글(`document.body.innerText`)과 링크를 쓴다. 한 쪽으로 센다(`pages`), 그린 수는 `renderedPages`. 그리지 못하면(시간 초과 등) 1의 글에 "(렌더링 실패: …)"를 붙여 돌려준다.

브라우저 쪽에서 고른 것과 까닭:

* **이미지에 넣는 것은 빌드 인자**(`batch/Dockerfile`의 `INSTALL_BROWSER`, compose는 `.env.production`의 `COLLECTOR_INSTALL_BROWSER`, 기본 false). 기본 이미지는 지금과 같다(로컬 빌드 1.24GB 그대로). 넣으면 Playwright CLI(고정 판 1.52.0, Node.js에 딸린 `npm exec`)로 그 플랫폼(amd64 · arm64)의 chrome-headless-shell과 apt 의존 패키지를 설치해 `/usr/local/bin/chrome-headless-shell`로 잇는다. 로컬(arm64) 빌드에서 1.24GB → 2.19GB(압축 345MB → 595MB). 운영 `collector`는 배포 때 저절로 다시 빌드 · 기동하므로 기본을 바꾸지 않았다.
* **켜는 것은 실행 변수**(`COLLECTION_RENDER_ENABLED`, 기본 false). 켰는데 브라우저가 없으면 뜰 때 "브라우저 렌더링: 브라우저가 없음(…)"만 남기고 렌더링 없이 돈다(기동은 깨지지 않는다).
* **Playwright 라이브러리를 쓰지 않는다.** jar에 플랫폼별 드라이버(수백 MB)가 실리고, Playwright의 `route`는 리다이렉트 뒤 요청을 다시 보여 주지 않아 아래 SSRF 규칙을 지킬 수 없다. 대신 DevTools 프로토콜(CDP)을 Java 웹소켓으로 직접 부른다(`BrowserRenderer`). 
* **메모리**: 브라우저는 그 시리즈에서 처음 그릴 때 띄우고 시리즈 수집이 끝나면 내린다(늘 떠 있지 않다). 한 번에 한 쪽만 그린다. 이미지 · 글꼴 · 미디어는 받지 않는다. 컨테이너(1GB 한도)에서 그린 뒤 188MiB였다. 그리는 동안의 꼭대기는 재지 못했다(Chromium 한 탭이면 보통 수백 MB).
* 한도: 첫 그리기 20초 · 네트워크가 0.8초 잠잠해질 때까지 최대 5초 더 기다림, 요청 150개 · 요청 하나 5MB · 합계 20MB, 그린 글 3백만 자.

**SSRF 방지**(렌더링 경로에도 `fetch_page`와 같은 규칙: https만, 사설 · 내부 주소로 풀리는 호스트 금지, 리다이렉트 뒤 주소도 검사):

* 브라우저의 **모든 요청을 CDP `Fetch` 도메인으로 가로채** 배치가 `PageFetcher.exchange`로 대신 보내고 응답을 넣어 준다(`Fetch.fulfillRequest`). 그래서 첫 문서 · 스크립트 · XHR · fetch 요청마다, 리다이렉트를 한 번 따라갈 때마다 https · 사설 주소(루프백 · 사설 · 링크 로컬 · 모든 주소 · 멀티캐스트 · IPv6 고유 로컬) 검사를 지난다. 걸리면 그 요청만 실패시킨다(`BlockedByClient`).
* 브라우저 자신은 네트워크에 닿지 않게 **닿지 않는 프록시**(`--proxy-server=http://127.0.0.1:9`, 루프백 예외 없음)로 띄운다. 가로채지 못하는 요청(웹소켓 등)은 실패한다.
* 쿠키 · 압축 머리는 넘기지 않고 보내는 방식은 GET · HEAD · POST만이다. 빈 프로필(실행마다 새 임시 폴더, 내릴 때 지움), 디버깅 포트는 127.0.0.1 임의 포트다.
* 샌드박스 없이 띄운다(`--no-sandbox`: 컨테이너의 일반 사용자라 Chromium 샌드박스를 쓸 수 없다. Playwright도 기본이 이렇다). 렌더러 취약점이면 배치 컨테이너 권한(서비스 토큰 · Claude 인증 변수)에 닿을 수 있다는 뜻이라 기본을 꺼 두었다.

## 활동에 싣는 수집 정보

계약 02 "수집한 정보": 활동 페이지에 출처 링크 · 수집한 날짜를 표시하고, 일정 · 시간표 항목의 상세에 "원문 보기", 원문 링크가 없는 항목은 활동의 출처 링크로. 활동 응답에 **칸을 더하기만** 했다([활동 API](activity.md) "수집한 정보").

* 활동의 `collected: {sourceUrl, collectedAt} | null`: 자동 수집이 이 활동에 **마지막으로 반영(`APPLIED`)하거나 같다고 확인(`UNCHANGED`)한** 결과의 출처 페이지와 수집 시각(UTC). 공개하기 · 확인 없이 공개 · 정답 라벨(일정을 고친 때) · `UNCHANGED` 판정이 적는다.
* 일정의 `sourceUrl`: 수집한 일정의 원문 링크. 반영 때 수집한 일정과 활동의 기본 일정을 일정 합치기와 같은 짝짓기(같은 묶음 · 같은 제목)로 이어 적는다. 수집에 원문 링크가 없는 일정은 이미 적힌 링크를 지우지 않는다.
* 둘 다 활동 본문(만들기 · 고치기)에 없는 칸이다: 운영자 · 호스트가 활동을 고쳐도 지워지지 않고 바꿀 수도 없다(수집만 쓴다).
* 시간표 항목의 원문 링크는 수집한 시간표의 `sourceUrl`이 항목의 `sourceUrl`로 들어간다(위 "수집한 시간표").
* V91이 이미 반영된 결과(활동마다 가장 늦은 `APPLIED` · `UNCHANGED`)로 두 칸을 채웠다.

## 배치 API

| 메서드 · 경로 | 요청 | 성공 응답 |
| --- | --- | --- |
| GET /v1/collector/due?manualOnly= | 없음 | 200 `[{programId, name, trigger}]`. `manualOnly=true`면 운영자가 요청한 것(`MANUAL`)만 |
| GET /v1/collector/programs/{id}/context?feedbackLimit= | 없음 | 200 `{program: {id, name, kind, description, websiteUrl, organizationName}, sourceUrls, commonInstruction, programInstruction, feedback, knownActivities: [{id, activity}], hints: [{field, body}], previousResults: [{itemId, name, roundKey, description, eligibility, preferredEligibility, fee, benefits}]}` |
| POST /v1/collector/runs | `{programId, trigger, model, commonInstructionId, programInstructionId}` | 201 실행. 정기 수집(`SCHEDULE`)인데 오늘 실패하지 않은 정기 실행이 있으면 409 `ALREADY_COLLECTED_TODAY` |
| POST /v1/collector/learnings/claim | 없음 | 200 방법 알아내기 데이터(아래) · 204 |
| POST /v1/collector/learnings/{id}/result | `{fields: [{field, found, method, quote, pageUrl, whyWrong, reason}], model, stats, error}` | 200 방법 알아내기(위 모양, 사람 이름 없음). 도는 중이 아니면 409 `LEARNING_NOT_RUNNING` |
| POST /v1/collector/runs/{id}/items | 위 "결과 올리기" | 201 |
| POST /v1/collector/runs/{id}/finish | `{status(SUCCEEDED · FAILED), foundCount, rejectedCount, error, stats}` | 200 실행. 이미 닫혔으면 그대로 |
| POST /v1/collector/optimizations/claim | 없음 | 200 데이터 · 204 |
| POST /v1/collector/optimizations/{id}/result | 위 "지침 최적화" 4 | 200 최적화. 도는 중이 아니면 409 `OPTIMIZATION_NOT_RUNNING` |
| POST /v1/collector/discoveries/claim · …/{id}/candidates · …/{id}/finish | 위 "수집 대상 찾기" › "API" | |

* 모두 `X-Collector-Token`. 없거나 틀리면 401.
* 돌 시리즈: 운영자가 수집을 요청했고(`requestedAt`) 그 시리즈에 도는 실행 · 기다리거나 도는 방법 알아내기가 없는 것(`MANUAL`), 또는 요청이 없고 켰고 오늘 실행이 아예 없으며(실패한 날은 다음 날 다시) 마지막 성공 실행 날짜 + 주기 ≤ 오늘(서울)인 것(`SCHEDULE`). 3시간 넘게 `RUNNING`인 실행은 먼저 `FAILED`로 닫는다.
* "정기 수집은 하루에 한 번"은 유일 색인 `collection_runs_once_a_day`(`(program_id, run_date)`, 실패 제외, `trigger = 'SCHEDULE'`만, V93)가 지킨다.
* 방법 알아내기 데이터(claim 응답):

```json
{
  "learningId": "…", "programId": "…", "programName": "카카오테크 부트캠프", "websiteUrl": "https://…",
  "itemId": "…", "runId": "…", "roundKey": "5기", "activityName": "카카오테크 부트캠프 5기",
  "sourceUrl": "https://kakaotechbootcamp.com/fullstack", "evidenceQuote": "…", "comment": null,
  "fields": [{"field": "recruitment", "label": "모집 기간", "collected": {"from": {"date": "2026-02-26", "time": null}, "to": {"date": "2026-03-22", "time": null}},
              "correct": {"from": {"date": "2026-10-19", "time": null}, "to": {"date": "2026-11-15", "time": null}},
              "hint": null, "currentMethod": null}],
  "pageUrls": ["https://kakaotechbootcamp.com/fullstack"],
  "programInstruction": {"id": "…", "version": 1, "body": "…"} 
}
```

## 배치

`batch/`(Gradle 하위 모듈, Spring Boot, 웹 서버 없음). 서버 코드를 참조하지 않고 위 배치 API로만 말한다. DB가 없어 코드 생성 DB 없이 빌드된다.

### 구조

* `CollectionScheduler`: `@Scheduled`(앞 확인이 끝난 뒤 `COLLECTION_ACTIVE_POLL_INTERVAL`, 기본 15초). 확인마다 기다리는 방법 알아내기(한 번에 5개까지)를 먼저 돌리고 운영자가 누른 수집(`due?manualOnly=true`)을 돌린다. `COLLECTION_POLL_INTERVAL`(기본 5분)이 지난 확인만 정기 수집까지 보는 `due`와 최적화 하나를 한다(뜬 뒤 첫 확인은 정기 확인). Claude 준비 확인(`claude --version`)은 5분 동안 기억한다. 켜는 값 · 서비스 토큰 · 에이전트 준비(Claude 인증 · CLI)가 갖춰지지 않으면 아무것도 부르지 않고 그 까닭을 바뀔 때 한 번 로그에 남긴다(뜰 때도 한 번: "수집 대기: …" · "수집 배치 준비됨", 이어서 "브라우저 렌더링: 켜짐(…)" · "꺼져 있음" · "브라우저가 없음(…)"). 갖춰지면 `due`의 시리즈를 차례로 수집하고, 기다리는 최적화를 하나 가져가 돌린다. 한 시리즈의 실패는 다음 시리즈를 막지 않는다. 401(토큰을 거둠 등)이면 그 확인을 멈추고 다음 확인 때 다시 본다.
* **Claude 인증 실패**(2026-11-24): 준비 확인은 `claude --version`만 본다(가벼운 인증 확인 명령이 이 CLI 판에서 확인되지 않아서). 대신 실행 결과가 인증 실패 글("Not logged in", "/login", "Invalid API key", "authentication_error", "OAuth token has expired" 등)이면 그 실행을 `FAILED`(`AgentAuthException: Claude 인증 실패: …`)로 닫고, **그 확인의 남은 시리즈 · 최적화를 열지 않으며**, 60분 동안 "수집 대기: Claude 인증 실패(60분 뒤 다시 봄): …"로 본다(확인마다 `FAILED` 실행이 쌓이지 않게). 60분 뒤 다시 한 시리즈를 열어 본다.
* `CollectionRunner`(시리즈 하나): `context` → 실행 열기(쓴 지침 판 · 모델) → Claude → 실행 닫기(찾은 수 = 모양이 맞아 넘긴 제출, 거절 수 = 서버가 거절한 것, `stats`: 차례 수 · 비용 · 토큰 · 받은 페이지 수 · 걸린 시간 · 끝난 까닭 · 도구 호출 80개까지). 실행을 연 뒤의 실패는 `FAILED`와 이유로 닫는다. 오늘 이미 돈 시리즈(409 `ALREADY_COLLECTED_TODAY`)는 건너뛴다.
* 프롬프트: 공통 지침 본문이 시스템 프롬프트(`--system-prompt-file`)이고, 요청(표준 입력)은 시리즈 · 주최 기관 · 시작 주소(설정의 출처 + 공식 사이트) · 한도, "시리즈 지침", "이미 있는 기수"(20개까지), "앞 수집 결과의 글 칸", "지난 수집의 실수와 정답"(칸마다 수집한 값 → 정답, 운영자 글; `COLLECTION_FEEDBACK_MAX_CHARS`까지)이다.
* "앞 수집 결과의 글 칸"(2026-11-24): `context.previousResults`(바로 앞 수집, 곧 결과를 올린 가장 최근 실행의 결과들 가운데 물러나지 않은 것, 30개까지)의 반영할 값(`effective`: 정답 · 같은 실수 보정이 들어간 값)에서 소개 · 자격 · 우대 · 참가비 · 혜택을 기수마다 싣고(4000자까지), "같은 기수를 다시 낼 때 페이지의 뜻이 바뀌지 않았으면 이 표현을 그대로 쓴다"고 지시한다. 다시 수집할 때마다 같은 뜻의 말이 바뀌어 "바뀐 칸"에 늘 뜨던 것을 줄인다.
* `ClaudeCliAgent`: Claude Code CLI를 하위 프로세스로(`-p --output-format json --model … --max-turns … --max-budget-usd … --strict-mcp-config --setting-sources "" --no-session-persistence`, 내장 도구는 `WebSearch`만). 빈 임시 폴더에서 돌고, 하위 프로세스에는 `HOME` · `PATH` · `LANG` · `LC_ALL` · `TMPDIR` · `USER`와 Claude 인증 변수만 넘긴다(서비스 토큰은 넘기지 않는다). 도구 서버 주소는 소유자만 읽는 `mcp.json`으로 넘긴다.
* `McpToolServer` + `AgentToolbox`: 실행마다 127.0.0.1 임의 포트 · 비밀 경로로 여는 최소 MCP 서버(streamable HTTP). 도구는 `fetch_page {url}`(https만, 사설 · 내부 주소 금지, HTML 3MB까지, 본문 4만 자 · 링크 200개, 시리즈마다 `COLLECTION_MAX_PAGES`쪽, 본문이 거의 빈 페이지는 위 "브라우저 렌더링"), `submit_activity {roundKey, sourceUrl, evidenceQuote, activity}`(위 "근거 구절 대조"를 지난 뒤 한 번 = 업로드 API 한 번. 받으면 "받음: 새 기수 · 운영자 확인 대기"와 같은 실수로 고친 칸을, 거절이면 서버의 `detail`을 오류 결과로 Claude에게 돌려준다), `finish {reason}`.
* `OptimizationRunner`: 위 "지침 최적화" 3 · 4. 라벨은 라벨 id 해시 순으로 `COLLECTION_OPTIMIZE_MAX_LABELS`(기본 12)개까지 잰다(라벨마다 Claude 실행이 판마다 한 번). 시험 수집은 같은 도구를 쓰되 `submit_activity`가 올리지 않고 모아 두기만 하고, 요청에 정답 · 지난 피드백을 넣지 않는다(재는 것이 지침이라서. 라벨의 기수 키는 "찾을 기수"로 준다). 공통 지침 최적화는 시스템 프롬프트를, 시리즈 지침 최적화는 "시리즈 지침"을 바꿔 끼운다. 수정안은 도구 없이 한 번 묻고(`COLLECTION_OPTIMIZER_MODEL`) `<instruction>` 안의 글을 새 판으로 쓴다. 학습용이 모두 맞거나 쓸 만한 수정안이 없으면 `NO_IMPROVEMENT`, 측정 · 수정안 실패는 `FAILED`와 이유.
* `DiscoveryRunner` · `DiscoveryToolbox`(2026-11-24): 위 "수집 대상 찾기". 스케줄러가 짧은 확인마다 운영자가 누른 다시 찾기 하나(`claim?auto=false`), 정기 확인마다 `COLLECTION_DISCOVER_ENABLED`면 자동 찾기 `COLLECTION_DISCOVER_PER_POLL`개(`claim?auto=true`)를 돌린다(차례: 방법 알아내기 → 운영자가 누른 수집 → 다시 찾기 → 정기 수집 → 자동 찾기 → 최적화). 도구 서버(`McpToolServer`)는 도구 묶음(`McpTools`: 수집 `AgentToolbox`, 찾기 `DiscoveryToolbox`)을 받고, CLI `--allowedTools`는 그 묶음의 도구 이름이다. 찾기의 `fetch_page`는 수집과 같은 `AgentToolbox`를 쓴다(같은 SSRF 규칙 · 렌더링 · 대조용 글). 인증 실패는 실행을 `FAILED`로 닫은 뒤 그 확인의 남은 일을 멈춘다(수집과 같다).
* `LearningRunner`: 위 "방법 알아내기" 3~5. 어떤 실패든 `FAILED`와 이유로 올린다(인증 실패는 올린 뒤 스케줄러에 알린다).
* 프롬프트의 "운영자 힌트(칸별)" 절: `context.hints`가 있으면 시리즈 지침 뒤에 "- <칸>: <힌트>"로 넣는다("시리즈 지침과 어긋나면 힌트를 따른다").
* `FixtureAgent`의 찾기(2026-11-24): 고정 결과 파일의 `discovery: [{organization, fetch, candidates, fail}]`에서 요청 첫 줄 `조직: <이름>`과 같은 규칙을 써 `fetch`를 받고 `candidates`를 `submit_candidate`로 낸다("올리지 않음"이면 한 번 다시). `fail`이 있으면 받은 뒤 그 글로 실패한다(실패와 없음을 가르는 확인용). 규칙이 없으면 아무것도 내지 않고 끝난다(찾아 봤지만 없음).
* `FixtureAgent`(`COLLECTION_AGENT=fixture`): 로컬 확인용. Claude를 부르지 않고 고정 결과 파일(`COLLECTION_FIXTURE_PATH`, 모양은 클래스 주석)의 제출을 이번 실행의 MCP 도구 서버에 `tools/call`로 보낸다. 도구 서버 · 업로드 API · 거절 이유 · 최적화까지 운영과 같은 길을 지난다. 규칙의 `fetch`(주소 목록)는 제출 전에 `fetch_page`로 실제로 받고(근거 구절 대조 · 렌더링 확인용, 인터넷이 필요하다), 제출이 "올리지 않음"으로 돌아오면 같은 입력을 한 번 다시 낸다(Claude처럼). 방법 알아내기는 요청의 칸(`<field name="…">`)마다 고정 결과 파일의 `learning[칸]`(`{found, method, quote, pageUrl, whyWrong}` · `{found: false, reason}`)을 그대로 낸다(근거 구절 대조는 실제로 받은 페이지와 한다).

### 설정(환경 변수)

| 변수 | 기본 | 뜻 |
| --- | --- | --- |
| `COLLECTION_ENABLED` | `false` | 켜기. 아니면 기다리기만 한다 |
| `COLLECTOR_TOKEN` | 없음 | 어드민에서 발급한 서비스 토큰(`dct_…`) |
| `CLAUDE_CODE_OAUTH_TOKEN` | 없음 | Claude 인증: `claude setup-token`으로 만든 구독 토큰. API 키(`ANTHROPIC_API_KEY`)는 쓰지 않는다(환경에 있어도 CLI에 넘기지 않아 API 요금으로 돌지 않는다, 2026-11-23). macOS에서 직접 띄우면 키체인 로그인도 된다 |
| `COLLECTOR_API_URL` | `http://localhost:8080` | API 서버(운영 compose는 `http://app:8080`) |
| `COLLECTION_MODEL` · `COLLECTION_OPTIMIZER_MODEL` | `claude-haiku-5-5` · `claude-sonnet-5-5` | 수집 모델 · 지침 수정안 모델 |
| `COLLECTION_MAX_TURNS` · `COLLECTION_MAX_PAGES` · `COLLECTION_MAX_BUDGET_USD` · `COLLECTION_CLI_TIMEOUT` | 15 · 15 · 1.00 · 15m | 실행 한 번의 차례 · 페이지 · 비용 환산 · 시간 한도 |
| `COLLECTION_FEEDBACK_LIMIT` · `COLLECTION_FEEDBACK_MAX_CHARS` | 10 · 6000 | 받을 지난 피드백 수 · 프롬프트 분량 |
| `COLLECTION_OPTIMIZE_ENABLED` · `COLLECTION_OPTIMIZE_MAX_LABELS` | `true` · 12 | 최적화 가져가기 · 잴 라벨 수 |
| `COLLECTION_POLL_INTERVAL` · `COLLECTION_ACTIVE_POLL_INTERVAL` · `COLLECTION_INITIAL_DELAY` | `PT5M` · `PT15S` · `PT30S` | 정기 확인 주기(정기 수집 · 최적화) · 짧은 확인 주기(방법 알아내기 · 운영자가 누른 수집) · 뜬 뒤 첫 확인 |
| `COLLECTION_LEARN_ENABLED` · `COLLECTION_LEARN_MAX_PAGES` · `COLLECTION_LEARN_MAX_CHARS` · `COLLECTION_LEARN_MAX_BUDGET_USD` | `true` · 4 · 30000 · 0.30 | 방법 알아내기 가져가기 · Claude에게 넣을 페이지 수(다시 받는 것은 그 두 배까지) · 넣을 글 합계 · 한 번의 비용 환산 상한. 모델은 `COLLECTION_OPTIMIZER_MODEL` |
| `COLLECTION_RENDER_ENABLED` · `COLLECTION_BROWSER_PATH` | `false` · `chrome-headless-shell` | 브라우저 렌더링 켜기 · 브라우저 실행 파일(위 "브라우저 렌더링"). 이미지에 브라우저를 넣는 것은 빌드 인자 `INSTALL_BROWSER`(compose: `.env.production`의 `COLLECTOR_INSTALL_BROWSER`) |
| `COLLECTION_DISCOVER_ENABLED` · `COLLECTION_DISCOVER_PER_POLL` | `false` · 1 | 자동 찾기 켜기(꺼져 있어도 운영자가 누른 다시 찾기는 돈다) · 정기 확인마다 자동으로 찾을 조직 수 |
| `COLLECTION_DISCOVER_MODEL` | 비어 있음(= `COLLECTION_MODEL`, haiku) | 찾기 모델 |
| `COLLECTION_DISCOVER_MAX_TURNS` · `COLLECTION_DISCOVER_MAX_PAGES` · `COLLECTION_DISCOVER_MAX_SEARCHES` · `COLLECTION_DISCOVER_MAX_BUDGET_USD` · `COLLECTION_DISCOVER_TIMEOUT` | 32 · 15 · 16 · 0.50 · 10m | 조직 하나의 차례 · 페이지 · 검색(프롬프트로만 알림) · 비용 환산 · 시간 한도 |
| `COLLECTION_AGENT` · `COLLECTION_FIXTURE_PATH` · `CLAUDE_CLI_PATH` | `claude` · 없음 · `claude` | 로컬 확인용 |

### 운영

* 이미지: `batch/Dockerfile`(Temurin 25 JRE + Node.js + Claude Code CLI 고정 판, 빌드 인자 `INSTALL_BROWSER=true`면 chrome-headless-shell도). jar는 루트 Dockerfile처럼 호스트의 `./gradlew bootJar`가 만든다(`batch/build/libs/collector.jar`).
* 렌더링 켜기: 배포 폴더의 `.env.production`에 `COLLECTOR_INSTALL_BROWSER=true` → `docker compose -f compose.prod.yaml --env-file .env.production up -d --build collector`(이미지를 다시 만든다) → `.env.collector`에 `COLLECTION_RENDER_ENABLED=true` → 같은 명령. 로그의 "브라우저 렌더링: 켜짐(chrome-headless-shell)" 확인.
* `compose.prod.yaml`의 `collector`: 같은 네트워크의 `app`에 올리고 DB에는 닿지 않는다. 설정은 배포 폴더의 `.env.collector`(`.env.collector.example`, Git 제외)에서만 읽고, 파일이 없어도 뜬다(기다리기만). 배포(`scripts/deploy-prod.sh`)가 함께 다시 띄우고 상태 한 줄을 남긴다.
* 켜는 순서: 어드민 "서비스 토큰"에서 발급 → 배포 폴더에 `.env.collector`(`COLLECTOR_TOKEN`, Claude 인증, 마지막에 `COLLECTION_ENABLED=true`) → `docker compose -f compose.prod.yaml --env-file .env.production up -d collector` → 로그의 "수집 배치 준비됨" 확인 → 어드민에서 시리즈의 수집을 켜거나 "지금 수집하기".
* 끄기: `.env.collector`의 `COLLECTION_ENABLED=false` 뒤 같은 명령(또는 토큰을 거두면 401로 멈춘다).

## 저장

V84(`V84__activity_collection.sql`).

* `collector_tokens`: 해시(유일) · 앞 8자 · 거둔 시각.
* `collection_settings`: 시리즈마다 한 행(프로그램을 지우면 함께).
* `collection_runs`: 실행. `stats`는 jsonb.
* `collection_items`: 결과. `collected` · `effective`는 수집한 활동 jsonb, `activity_id`는 활동을 지우면 null.
* `collection_labels`: 결과마다 하나(`item_id` 기본 키). `original` · `correct` jsonb, `corrected_fields` 글 배열.
* `collection_instructions`: 판. 범위 · 판 번호 유일, 범위마다 `ACTIVE` 하나(부분 유일 색인). V84가 공통 지침 1판을 `ACTIVE`로 넣는다.
* `collection_instruction_activations`: 적용 기록.
* `collection_optimizations`: 최적화. `baseline` · `candidate`는 일치율 jsonb.
* 배포 메모: 표만 더한다. 이전 서버로 되돌려도 뜬다(새 표를 모른다).

V91(`V91__collected_source_links.sql`, 2026-11-24): `activities.collected_source_url` · `collected_at`, `activity_schedules.source_url`(https 확인), `collection_items.evidence_verified`를 더하고 이미 반영된 결과로 앞의 셋을 채운다. 칸만 더하므로 이전 서버로 되돌려도 뜬다(이전 서버의 활동 · 일정 고치기는 이 칸을 건드리지 않아 값이 남는다).

V92(`V92__collection_common_instruction_v2.sql`, 2026-11-24): 공통 지침 2판(`SEED`)을 넣는다. 1판 끝에 "꼭 지킬 것(2판)" 절(날짜 없는 새 기수는 제출하지 않음, 신청 링크 · 일정 원문 링크 찾기, 근거 구절 그대로 복사)을 더한 본문이다. **1판이 적용 중이면 2판을 적용**하고(1판은 물러남, 적용 기록 남김), 운영자가 다른 판을 적용해 두었으면 후보로만 넣는다. 되돌리기는 어드민에서 1판을 다시 적용한다.

V94(`V94__collection_discovery.sql`, 2026-11-24, 수집 대상 찾기): 위 "수집 대상 찾기" › "저장".

V99(`V99__collection_common_instruction_v3.sql`, 2026-11-24): 공통 지침 3판(`SEED`)을 넣는다. 2판 본문의 첫 줄 수집 범위("한국에서 열리는 활동")를 "한국에서 열리거나 한국에서 참여할 수 있는 활동과 그 시리즈의 해외 현지 기수"로 넓히고, 끝에 "꼭 지킬 것(3판)" 절(달까지만 있는 날짜를 지어내지 않음, 일정의 시작 · 끝을 활동 기간에도 · 접수 기간이 있으면 모집 기간을 꼭, 곁 프로그램의 마감 · 링크 · 혜택은 넣지 않음, 자리표시 날짜 · 글 올린 날짜는 일정이 아님, 기수 이름은 원문 표기 · 다른 기수와 같은 모양, 지난 기수 · 해외 현지 · 어린이 · 청소년 대상도 수집 — 항목마다 실제 검사 루프의 예)을 더한 본문이다. V92와 같은 방식이다: 판 번호는 그때 가장 큰 COMMON 판 + 1, **2판이 적용 중이면 3판을 적용**하고(2판은 물러남, 적용 기록 남김) 운영자가 다른 판을 적용해 두었으면 후보로만 넣는다(범위마다 ACTIVE 하나인 유일 색인을 지키는 차례). 2판 행이 없는 DB면 아무것도 넣지 않는다. 되돌리기는 어드민에서 2판을 다시 적용한다. 3판에는 "링커리어 · 티켓타코도 참고한다"도 들어 있다(사용자 요청 2026-11-24): 공식 사이트에서 날짜 · 신청 링크 · 자격 · 비용을 다 찾지 못하면 링커리어(linkareer.com)의 그 기수 모집 공고와 티켓타코(ticketa.co)의 예매 페이지를 검색해 받아 읽고, 공식 사이트와 다르면 공식 사이트를 따른다. 찾기 프롬프트(`discover-system.md`)도 두 사이트를 조직 이름으로 한 번씩 검색해 시리즈의 실마리로 쓰며, 공식 사이트가 따로 없는 조직은 그 조직이 직접 올린 공고 · 주최자 페이지를 `websiteUrl`로 쓸 수 있다.

V101(`V101__collection_timetable.sql`, 2026-11-24, 일정은 블록으로 · 세부는 시간표로): ① `timetable_items.collected`(boolean, 기본 false — 이미 있는 항목은 손 항목) ② `collection_hints_field_check`에 `timetable`을 더한다(넓히는 것) ③ 공통 지침 4판(`SEED`). 3판 본문의 "컨퍼런스는 강연 하나하나가 아니라 큰 블록(오전 세션 · 오후 세션, 날마다)을 일정으로 넣는다"를 "활동 일정은 블록 단위, 블록 안의 순서는 `timetable`"로 바꾸고, 끝에 "블록과 시간표(4판)"(블록 = 한 장소에서 끊김 없이 이어지는 진행, 장소가 다르거나 끊긴 진행은 다른 블록 — 예선과 본선 · 사전 교육 · 온라인 예선도 블록 하나, 같은 장소에서 연속된 날짜의 행사(Day 1 · Day 2)는 여러 날에 걸친 블록 하나에 날짜별 시간표, 선발 일정은 SELECTION 그대로, `timetable` 칸의 모양과 규칙 — 원문에 시각이 붙은 세부 순서가 없으면 비움 · 같은 블록 · 같은 트랙 겹침 금지 · 자정 넘는 항목 · 300개, 우아콘 · 드로이드나이츠 · 대회 · 해커톤 예)와 "지난 기수(4판)"(공식 사이트가 지난 기수 페이지(연도별 주소 · 아카이브)로 이어지면 지금 기수의 일정 · 시간표 다음에 최근 기수부터 받아 기수마다 제출, "이미 있는 기수와 같다"에서 멈추지 않음, 못 받은 기수는 `finish` 이유에) 절을 더한다. V99와 같은 방식이다(**3판이 적용 중이면 4판을 적용**, 운영자가 다른 판을 적용해 두었으면 후보, 3판 행이 없으면 넣지 않음, 되돌리기는 3판을 다시 적용). 배포 메모: 칸 · 행을 더하기만 하므로 이전 서버로 되돌려도 뜬다(이전 서버는 `collected`를 모르고 시간표 PUT의 새 항목은 기본값 false).

* 여러 날 컨퍼런스를 블록 하나로 정한 까닭: 계약 "며칠에 걸친 활동"은 "며칠을 끊김 없이 이어서 진행 → 전체 시간이 여러 날에 걸침", "기간 안에 여러 번 따로 모임 → 모임마다 일정"으로 나눈다. 같은 장소에서 연속된 날짜에 열리는 컨퍼런스는 따로 모이는 모임이 아니라 행사 하나이고(사용자: "이벤트로 분류가 가능한 단위면 한 블록"), 계약은 이벤트의 시간표를 날짜별로 나눠 보여 준다. 밤사이 끊긴다고 날마다 블록으로 나누면 해커톤(밤을 새움)과 2일짜리 컨퍼런스의 모양이 갈리고, 참가자가 하루씩 따로 고르는 것이 아니다. 그래서 같은 장소 · 연속된 날짜면 블록 하나, 날짜 사이에 장소 · 주가 바뀌면 다른 블록이다.

V100(`V100__discovery_keywords_host_operator.sql`, 2026-11-24): 찾기 기본 키워드에 연수 · 인재 양성 · 아카데미 · 멘토링 · 서포터즈를 더한다. 키워드가 V94의 기본값(아홉 개, 같은 차례) 그대로일 때만 열네 개로 바꾸고(`updated_by`는 비움), 운영자가 고친 목록은 그대로 둔다. 표 모양은 그대로라 이전 서버도 읽는다.

V93(`V93__collection_confirm_loop.sql`, 2026-11-24, 확인하며 되풀이하기 · 힌트):

* `collection_runs_once_a_day`를 지우고 `where status <> 'FAILED' and trigger = 'SCHEDULE'`로 다시 만든다(좁히는 것이라 이미 있는 행이 겹치지 않는다).
* `collection_instructions_source_check`에 `LEARNED`를 더한다(넓히는 것).
* `collection_learnings`: 방법 알아내기. `fields` 글 배열, `results` · `stats` jsonb(칸별 결과 · 받은 페이지 주소 · 비용). **페이지 글은 저장하지 않는다**(실행 `stats.calls`의 주소로 다시 받는다). 결과를 지우면 함께 지운다.
* `collection_hints`: `(program_id, field)` 기본 키, `body`(1~500자, null이면 힌트 없음), `counted_from`, `dismissed_at`.
* 배포 메모: 이미 있는 행을 고치지 않는다. 이전 서버로 되돌리면 뜨지만, `LEARNED` 판이 있는 시리즈의 지침을 읽을 때 이전 서버가 모르는 값이라 실패하고, 하루 한 번 제한은 색인이 좁혀진 채로 남는다(이전 서버의 "지금 수집하기"는 자기 확인으로 하루 한 번을 지킨다).

V95(`V95__collection_import_runs.sql`, 2026-11-24, 가져온 수집 결과 반영): `collection_import_runs`(`run_id` 기본 키 · 실행을 지우면 함께, `note` 200자까지, `created_at`, `applied_at` — null이면 아직 반영하지 않음). 표만 더하고 행은 넣지 않는다. 이전 서버로 되돌려도 뜬다(표를 모르고 반영도 하지 않는다).

V96(`V96__import_collected_20261124.sql`, 2026-11-24, 데이터): 로컬 서버에서 돌린 수집 대상 찾기(조직 72곳) · 수집(시리즈 108개) · 검사 루프의 결과를 운영에 넣는다. 새 시리즈 28개와 수집 설정, 검사를 통과한 결과 57건(새 기수 39 · 이미 있는 활동의 빈 칸 · 틀린 칸 보완 18)을 확인 대기로 넣고 `collection_import_runs`에 등록한다(서버가 뜰 때 반영). 알아낸 시리즈 지침 17개 · 힌트 1개, 찾기 기록(실행 72 · 조직 상태 72 · 후보 106: 시리즈로 만든 것 28, 이미 있는 시리즈에 이은 것 41, 확인 대기 29, 버림 8)도 넣는다. 모든 행은 id로 짚고 부모 행(조직 · 시리즈 · 활동)이 있을 때만 들어가므로 개발 · 테스트 DB에서는 아무것도 들어가지 않는다. 만든 스크립트는 저장소 밖(작업 폴더의 `collect-pipeline/export.py`)에 있다.

V97(`V97__import_collected_existing_series.sql`, 2026-11-24, 데이터): V96에서 들어가지 못한 연합동아리 9곳(EIC · TAVE · 포스트유니브 · UFIC · 애드컬리지 · YLC · SOPT · 프로그라피 · CEOS)의 결과 9건을 넣는다. 운영에는 그 조직 아래 같은 이름의 시리즈가 이미 있어(1세대 가져오기가 "가져올 활동이 없어 숨김"으로 둔 시리즈라 공개 조회에 없다) V96의 "같은 이름의 시리즈가 없을 때만" 조건에 걸렸다. 새 시리즈를 만들지 않고 그 시리즈를 조직 + 이름으로 찾아 수집 설정 · 실행 · 결과 · 알아낸 지침(3개) · 후보(이은 것 `LINKED`)를 잇는다. 숨김은 풀지 않는다. 그 시리즈가 없는 DB에서는 0건.

V98(`V98__import_collected_wider_scope.sql`, 2026-11-24, 데이터, 사용자 결정): ① V97에서 활동을 이은 연합동아리 9곳의 숨긴 시리즈에서 숨김을 푼다(활동이나 확인 대기 결과가 있는 것만). ② 넣는 범위를 넓혀 지난 기수 · 해외 현지 행사 · 어린이 · 청소년 대상 결과 37건(출처 대조를 통과한 것)을 더 넣는다: 새 시리즈 11개(NAVER DEVIEW, SEF, Samsung Developer Conference, 우아한테크세미나, U Day Seoul, BOAZ 빅데이터 컨퍼런스, 프로메테우스 AI 해커톤, Microsoft Ignite, AWS re:Invent, 현대키즈모터쇼, 카카오 AI 루키 캠프)와 이미 있는 시리즈 7개의 지난 기수. 시리즈는 id가 아니라 조직 + 이름으로 찾아 잇는다(같은 이름의 숨긴 시리즈가 있을 수 있다). 그 후보는 시리즈로 만든 것(`APPROVED`)으로 바꾸고, 대상 밖으로 잘못 버렸던 후보 하나는 확인 대기로 되돌린다. 부모 행이 없는 DB에서는 0건.

V102(`V102__import_collected_blocks_timetables.sql`, 2026-11-24, 데이터): 공통 지침 4판(블록 일정 · 시간표, V101)으로 로컬에서 다시 수집하고 출처와 대조 검사한 결과 가운데 판정 OK인 64건(새 기수 49 · 이미 있는 활동 15, 시리즈 17개, 시간표 항목 128개)을 V98과 같은 방식으로 넣는다(시리즈는 조직 + 이름으로 찾고, 이미 있는 활동의 결과는 그 활동이 그 시리즈에 있을 때만). 이미 있는 활동에는 수집값이 운영자가 넣은 값을 덮어쓰지 않게 남길 칸을 규칙으로 골랐다: 이름 · 일정 · 시간표는 늘 남기고, 활동 기간은 운영 값이 비었거나 날짜가 같고 수집값이 시각만 더한 것만, 나머지 칸(모집 기간 · 장소 · 신청 링크 · 공식 사이트 · 소개 · 자격 · 우대 · 비용 · 혜택)은 운영 활동의 그 칸이 비어 있을 때만 남기며, 검사에서 "운영값이 맞음"으로 판정한 칸은 뺀다. 블록 전환이 필요 없는데 옛 일정과 겹치는 2027 DF 겨울 시즌 · 이매진컵 2027은 일정 · 시간표를 빼(일정은 운영 그대로) 남은 칸만 넣고, 남는 칸이 이름뿐인 AWS re:Invent 2026은 넣지 않는다. 반영 때 블록이 대신하는 옛 조각 일정은 시간표 항목으로 옮겨지지만("블록이 대신하는 옛 일정"), 시각이 모자라 대신하지 못하는 NDC 2026의 "DAY 1 · 2 · 3"(날짜만)과 KCD x Ceph x OpenInfra Day Korea 2026의 "등록" · "마감"(시작 시각만)은 이 마이그레이션이 id로 짚어 지운다(V90과 같은 방식: 그 활동의 활동 일정 · 선발 단계 없음 · 반복 아님이고 상태 선택지 · 참가자 단계 기록 · 챕터 · 시간표 항목 · 예외 · 보강 · 단계 질문이 하나도 없으며 그 활동의 블록 결과가 확인 대기로 들어갔을 때만, 비게 된 그룹도 함께). 판정 틀림 49건 · 판정 못 함 3건은 넣지 않았다(다시 수집 중). 부모 행이 없는 DB에서는 0건. 만든 스크립트는 저장소 밖(작업 폴더의 `collect-timetable/run2/export-v102.py`)에 있다.

V103(`V103__import_new_series_msit_oliveyoung_imweb.sql`, 2026-11-24, 데이터): 회사 전체 찾기(로컬)에서 새로 찾은 시리즈 5개와 그 결과 8건(모두 새 기수, 시간표 항목 21개)을 넣는다. 새 조직 아임웹(회사, 확인됨, 누리집 `imweb.me`)은 같은 이름의 조직이 없을 때만 만든다. 시리즈는 과학기술정보통신부 아래 AI·SW마에스트로(제15 · 16 · 17기), 씨제이올리브영 아래 define:OMNI(2026) · My First ME:RACLE(1 · 2기), 아임웹 아래 브랜드콘(26) · 아임웹 테크 밋업(테크그라운드 26)이고 수집 설정과 함께 그 조직에 같은 이름의 시리즈(숨긴 것 포함)가 없을 때만 만든다. 뒤의 행은 조직(아임웹은 그 id가 없으면 이름) + 시리즈 이름으로 찾는다. 결과는 검사에서 틀린 값을 정답 라벨로 고친 뒤의 반영할 값이다(define:OMNI 시간표 제목 · 자격, 브랜드콘 공식 사이트 · 시각, 제16기 일정 제목, 제17기 모집 기간 · 센터별 선발 일정 · 신청 링크 · 우대, ME:RACLE 2기 소개). 찾기 기록은 V96처럼 올리브영 · 아임웹의 찾기 실행(`stats`의 `calls` · `usage` 뺌)과 조직 상태(이미 있으면 그대로), 시리즈로 만든 후보(`APPROVED`)를 넣는다. 과학기술정보통신부는 운영 기록(V96)을 두고 새 후보 AI·SW마에스트로만 더한다. 부모 행이 없는 DB에서는 0건. 만든 스크립트는 작업 폴더의 `collect-companies/export-v103.py`(정답 라벨은 `label-v103.py`)다.

V104(`V104__import_collected_round2.sql`, 2026-11-24, 데이터): V102에서 판정이 틀려 넣지 않았던 시리즈를 1회차 검사의 글 피드백 · 힌트와 함께 Sonnet으로 다시 수집(2회차)하고 출처와 대조 검사한 결과 41건(새 기수 26 · 이미 있는 활동 15, 시간표 항목 579개)을 V102와 같은 방식 · 같은 남길 칸 규칙으로 넣는다(우아콘 2026은 운영의 모집 마감이 틀려 모집 기간도 남김). 판정 OK인 것과, 판정 틀림 가운데 고칠 값이 원문에서 분명한 것을 고친 값이다(스프링캠프 시간표 오탈자 · FEConf 2018 소개의 발표자 수 · 삼성 AI 포럼 2026 직함 · 세션 제목 · 쉬는 시간 · KCD Seoul 2025 발표자 · 2026 AI 챔피언 대회 기간 끝). 원문에 없는 트랙 이름을 비우면 병렬 세션이 겹쳐 반영이 거절되는 NAVER DEVIEW 2015와 U Day Seoul 2024 핸즈온은 시간표 없이 블록만 넣는다. 반영하면 같은 진행이 두 번 남는 일정은 결과에서 빼거나(NYPC 2026) 운영 일정의 제목에 맞춰 그 일정을 고친다(SLASH 24 · 2026 AI 챔피언 대회 참가 접수 마감). 새 블록이 대신하는 옛 일정 15개(NYPC 2026 · 이매진컵 2027 · KCD Seoul 2025 · 2026 AI 챔피언 대회 · SCPC 2026)는 V102와 같은 조건으로 id로 짚어 지우고(선발로 잘못 들어간 이매진컵 'MVP 제출 (Round 1)' · SCPC 'Award Ceremony'도), 그 그룹은 지우기 전에 임시 표에 잡아 비었으면 지운다. 2027 DF 겨울 시즌 '첫 활동(오리엔테이션)'의 시작은 원문대로 19:00 → 17:00(V90 방식). 판정이 운영값이 낫다고 한 DF 두 건 · 카카오 AI 루키 캠프 3기와, 더할 것이 없는 if(kakao) 26은 넣지 않았다. 부모 행이 없는 DB에서는 0건. 만든 스크립트는 작업 폴더의 `collect-timetable/run2/export-v104.py`(칸 표 `export-v104-fields.md`)다.

## 1세대와 달라진 점

* DB 직접 쓰기 → 업로드 API(서비스 토큰). 검증 · 중복 · 공개는 서버가 한다.
* Spring Batch(잡 저장소 표 V9) → 스케줄러(`@Scheduled`)만. 실행 기록의 기준은 서버의 `collection_runs`이고 배치는 DB가 없다.
* 저장 즉시 게시 · 초안 → 결과(`collection_items`)를 두고 운영자가 공개(새 기수는 그때 활동이 된다). 시리즈마다 "확인 없이 공개".
* 운영자 피드백(`search_feedback` 도구 · 피드백 종류) → 결과마다의 칸별 정답 라벨 · 맞음 · 글. 다음 수집 프롬프트에 원본 → 정답 쌍으로 넘기고 서버가 같은 실수를 보정한다.
* 작업 절차 파일(`COLLECTION_WORKFLOW_PATH`) → 서버에 판으로 저장한 공통 · 시리즈 지침, 최적화 · 적용 · 되돌리기.
* 모델은 설정값(`COLLECTION_MODEL`, 기본 `claude-haiku-5-5`)이다. 지오코딩(서버의 장소 정규화가 맡는다) · 임베딩은 옮기지 않았다.
* 시간표 하위 수집(2026-11-24 옮김): 1세대는 블록 일정마다 `timetable{tracks, sessions}`를 달고 규칙에 맞지 않으면 그 블록의 시간표만 버렸다. 지금은 활동에 `timetable` 목록 하나(항목마다 블록 제목 · 트랙 이름)이고, 규칙에 맞지 않으면 제출을 거절해 Claude가 고쳐 다시 낸다. 블록 단위 규칙도 바뀌었다(1세대는 오전 · 오후 세션을 블록으로 냈다).
* 근거 구절 대조(ActivityVerifier, 2026-11-24 옮김): 1세대는 맞지 않으면 거절만 했고 원문 받기를 `sourceUrl` 페이지로만 봤다. 지금은 한 번 다시 내게 한 뒤 "근거 미확인"으로 올리고 운영자 확인을 기다리게 하며, 공백 · 마크다운 기호만 무시하던 것을 구두점 · 기호 전체로 넓혔다. 1세대의 신청 주소 대조(`applyUrl`이 원문 링크에 있을 때만)와 장소 · 시간표 제목 대조는 옮기지 않았다(서버가 칸 규칙을 보고 운영자가 라벨로 고친다).
* 브라우저 렌더링(Playwright, 2026-11-24 옮김): 1세대는 프로그램 설정(`renderPages`)과 `render_page` 도구로 골랐고 Chromium이 이미지에 늘 있었다. 지금은 본문이 짧은 페이지만 저절로 그리고(도구가 따로 없다), 브라우저는 빌드 인자 · 실행 변수로 켜는 선택 기능이며, CDP로 모든 요청을 가로채 SSRF 검사를 지난다(1세대는 첫 요청만 보고 리다이렉트 뒤 하위 요청은 보지 못했다).

## 뒤 이슈가 알아야 할 것

* 활동 페이지의 "Dearby가 수집한 정보" 표시 · 수집한 날짜 · 일정 항목의 원문 보기: 서버는 활동 응답의 `collected`와 일정의 `sourceUrl`로 싣는다(위 "활동에 싣는 수집 정보"). 웹 · iOS · Android 화면은 아직이다.
* 어드민: 결과의 `evidenceVerified: false`("근거 미확인") 표시와 걸러 보기, 실행 `stats`의 `evidence` · `renderedPages`, 날짜 없는 새 기수 거절(`UNDATED_ROUND`)은 실행 기록의 `calls`에 보인다.
* 어드민(시간표 수집): 결과 편집기 · 정답 라벨에 `timetable` 칸(항목 목록 편집), 결과의 `preview`(블록이 대신할 옛 일정 · 시간표 수, `summary` 한 줄) 표시, 힌트 칸 목록의 "시간표". 활동의 시간표 화면에서 `collected` 항목 표시("수집", 손으로 고쳐도 다음 수집이 되돌린다는 안내).
* 웹 · iOS · Android: 수집한 컨퍼런스에 골라 담기 구분 "트랙"과 시간표가 생긴다(격자 · 담기). 블록 일정 하나 아래 시간표가 나오는 것은 기존 화면 그대로다.
* 활동마다의 비공개(검토 대기) 칸을 두지 않고 결과 단계에서 막았다. 이미 공개된 활동의 수집 변경도 기본은 확인 대기다.
* 어드민(확인하며 되풀이하기): 시리즈 화면에 흐름 상태(`loop`)의 단계 표시, 결과마다 `comparison`(바뀐 칸 · 앞 정답이 이번에 맞았는지), "다시 수집" 버튼(정답 저장 뒤 바로 눌러도 됨, 409 `MANUAL_LIMIT_REACHED` · `COLLECTION_IN_PROGRESS` 처리), 방법 알아내기 결과(찾은 방법 · 찾지 못한 까닭), 새 판 본문과 앞 판의 차이(기존 지침 화면), `hintsNeeded` 안내와 힌트 적기 · 고치기 · 지우기 · 건너뛰기.
* 방법 알아내기는 페이지 글만 본다: 버튼의 링크 주소(`href`)만 있는 값(신청 링크 등)은 글에 없어 찾지 못함으로 끝나기 쉽다(실제 한 번에서도 Claude가 그렇게 답했다). 받은 링크 목록을 함께 넘길지는 뒤에 본다.
* 어드민(수집 대상 찾기, 위 "수집 대상 찾기"): (1) 현황 카드(`overview`: 대상 · 찾은 · 제외 수, 상태별 수, 후보 상태별 수), (2) 대상 조직 목록(상태 · 제외 거르기, 이름 검색, `statusLabel`, 후보 수, 마지막 실행의 `stopReason` · `error`), (3) 조직 하나(실행 기록과 `stats` · 후보 목록, "다시 찾기"(409 `DISCOVERY_IN_PROGRESS` · `ORGANIZATION_UNVERIFIED`), "제외 풀기"(409 `NOT_EXCLUDED`)), (4) 후보 확인 목록(`status=PENDING`, 근거 주소 · 구절 · `verified`, 근거 미확인 표시, "시리즈로 만들기"(이름 · 종류 · 공식 사이트 · 설명 · 출처 · 주기 · 바로 수집 고치기, 409 `PROGRAM_NAME_TAKEN` · `CANDIDATE_NOT_PENDING`), "버리기"), (5) 키워드 편집. 조직 화면에서 그 조직의 찾기 상태로 넘어가는 길도 있으면 좋다.
* 찾기 대상의 운영 수는 재지 않았다(운영 DB를 보지 않음). 공개 목록으로 본 프로그램이 있는 조직은 41개, 연합동아리 38개이고, 운영자가 등록한 조직(`import_snapshot` 없음) 수는 어드민 현황(`targetCount`)으로 본다.
