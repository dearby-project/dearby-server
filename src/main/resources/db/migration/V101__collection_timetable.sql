-- 일정은 블록으로, 세부는 시간표로(계약 "한 블록의 단위" · "일정은 블록으로, 세부는 시간표로", 2026-11-24 사용자 결정, docs/api/collection.md "수집한 시간표").
-- 1. 시간표 항목에 수집으로 들어온 항목인지(collected)를 더한다. 다시 수집해 반영하면 수집 항목만 수집값으로 맞추고 손으로 넣은 항목은 그대로 둔다.
--    이미 있는 항목은 모두 손 항목(false)이다(지금까지 수집은 시간표를 채우지 않았다).
-- 2. 운영자 힌트의 칸 목록에 timetable을 더한다(넓히는 것이라 이미 있는 행은 그대로 맞는다).
-- 3. 수집 공통 지침 4판(SEED). 3판(V99)의 "컨퍼런스는 큰 블록(오전 세션 · 오후 세션)을 일정으로 넣는다"를 블록 단위 규칙으로 바꾸고 끝에 "블록과 시간표(4판)" ·
--    "지난 기수(4판)"(지난 기수 페이지를 최근 것부터 받아 기수마다 제출, "이미 있는 기수와 같다"에서 멈추지 않음) 절을 더한다.
--    V92 · V99와 같은 방식이다: 판 번호는 그때의 가장 큰 COMMON 판 + 1, 3판이 적용 중이면 4판을 적용하고(3판은 물러남, 적용 기록을 남긴다)
--    운영자가 다른 판을 적용해 두었으면 후보로만 넣는다. 3판 행이 없는 DB면 넣지 않는다. 되돌리기는 어드민에서 3판을 다시 적용한다.
-- 배포 메모: 칸 · 행을 더하기만 한다. 이전 서버로 되돌려도 뜬다(이전 서버는 collected를 모르고, 시간표 PUT으로 새로 넣는 항목은 기본값 false다).

alter table timetable_items
    add column collected boolean not null default false;

alter table collection_hints
    drop constraint collection_hints_field_check;

alter table collection_hints
    add constraint collection_hints_field_check
        check (field in ('name', 'recruitment', 'period', 'place', 'applyUrl', 'officialUrl', 'description', 'eligibility',
                         'preferredEligibility', 'fee', 'benefits', 'schedules', 'timetable'));

insert into collection_instructions (id, scope, program_id, version, body, status, source, base_id, note, created_at, activated_at)
select '8c0b6b1e-5f0a-4f39-9d55-2a8c4f1a0007',
       'COMMON',
       null,
       (select max(version) + 1 from collection_instructions where scope = 'COMMON'),
       replace(v3.body,
               '- 컨퍼런스는 강연 하나하나가 아니라 큰 블록(오전 세션 · 오후 세션, 날마다)을 일정으로 넣는다.',
               '- 일정(`schedules`)의 활동 일정(`ACTIVITY`)은 **블록** 단위다: 한 장소에서 끊김 없이 이어지는 진행 하나가 일정 하나다. 블록 안의 순서(등록 · 기조연설 · 세션 · 점심 · 쉬는 시간 · 네트워킹 · 발표 · 시상)는 일정으로 나누지 않고 `timetable`에 넣는다(아래 "블록과 시간표(4판)").') || $add$

## 블록과 시간표(4판)

일정은 블록으로, 블록 안의 세부 순서는 시간표(`timetable`)로 낸다. 지금까지는 컨퍼런스 하루를 "오프닝 키노트 · 오전 세션 · 쉬는 시간 · 오후 세션"처럼 일정 여러 개로 냈는데 틀렸다.

### 블록(일정 하나)

- **블록 = 그것만 떼어도 행사 하나로 부를 수 있는 단위.** 한 장소에서 끊김 없이 이어지는 진행이 블록 하나다. 예: 컨퍼런스의 하루, 데모데이, 하루짜리 교육 세션, 2박 3일 · 무박 2일 해커톤(여러 날에 걸친 블록 하나).
- **장소가 다르거나 사이가 끊긴 진행은 다른 블록이다.** 예: 대회의 예선과 본선(날짜 · 장소가 다름 — 온라인 예선도 블록 하나), 해커톤 본 행사와 다른 날의 사전 교육, 서로 다른 도시에서 따로 열리는 행사.
- **같은 장소에서 연속된 날짜로 열리는 행사(Day 1 · Day 2)는 블록 하나다.** 블록의 `from`은 첫날 시작, `to`는 마지막 날 끝이고, 날짜별 순서는 `timetable`의 날짜로 나뉜다. 예: "FEConf 2026" 10/24~10/25 같은 장소 → 일정 "FEConf 2026" 2026-10-24 10:00 ~ 2026-10-25 18:00 하나. 날짜 사이에 다른 장소 · 다른 주가 끼면 다른 블록이다.
- 블록의 제목은 행사를 부르는 이름이다(예: "우아콘 2026", "본선", "온라인 예선", "사전 교육 1회차"). "오전 세션" · "점심"처럼 블록 안의 순서 이름을 블록 제목으로 쓰지 않는다.
- 블록의 시작 · 끝은 그날 진행의 처음과 끝이다(등록 시작부터 마지막 순서 끝까지). 원문에 시각이 없으면 날짜만 쓴다.
- 선발 과정의 일정(접수 마감 · 서류 발표 · 면접 · 합격 발표 · 결과 발표)은 지금처럼 `SELECTION` 일정이다. 블록이 아니다.
- 블록이 하나뿐인 행사도 그 블록을 `schedules`에 넣는다(시간표 항목이 그 제목을 가리킨다).

### 시간표(`timetable`)

- 원문(행사 페이지 · 세션 목록 · 프로그램 표)에 블록 안의 세부 순서가 시각과 함께 있으면 항목마다 넣는다. **원문에 세부 순서가 없으면 `timetable`은 빈 목록이다(지어내지 않는다).** 시각이 없는 순서도 넣지 않는다. 동아리 모집 · 교육 과정처럼 세부 순서가 없는 활동은 비운다.
- 항목: `{"schedule": 블록 제목, "title", "kind": "ITEM" | "BREAK", "start": {"date", "time"}, "end": {"date", "time"}, "place": 홀 · 방 이름, "track": 트랙 이름, "speakers": [{"name", "affiliation"}], "description", "sourceUrl"}`.
  - `schedule`은 그 항목이 딸린 블록의 `schedules[].title`을 **글자 그대로** 쓴다. 블록이 없고 활동 기간 전체에 딸린 항목이면 비운다(이때는 활동 기간 `period`의 시작이 있어야 한다).
  - `start` · `end`는 날짜와 시각 모두 있어야 하고 블록 안이어야 한다. 자정을 넘는 항목(해커톤의 밤샘 개발 22:00~다음 날 06:00)은 `end`의 날짜를 다음 날로 쓴다.
  - `kind`: 점심 · 식사 · 쉬는 시간 · 휴식은 `BREAK`(제목과 시각만 남는다), 나머지(등록 · 개회 · 키노트 · 세션 · 발표 · 심사 · 시상 · 네트워킹)는 `ITEM`.
  - `track`: 같은 시간에 따로 열리는 갈래(발표장 · 트랙 · 홀)가 있으면 그 이름("Track A", "1홀"). 모든 트랙에 걸친 항목(키노트 · 점심 · 시상)과 한 줄로 진행되는 시간표는 비운다. **같은 블록 · 같은 트랙(비운 것끼리도)의 항목은 시간이 겹칠 수 없다**(서버가 거절한다). 트랙은 20개까지.
  - 시간표 페이지가 트랙(발표장)마다 묶어 보이면(트랙 머리 — "트랙 타입 · 장소", "Track 1 / 메인홀", 열 머리 — 아래에 시간 · 제목 · 발표자가 이어짐) 그 머리의 이름이 아래 항목들의 `track`이고 장소가 `place`다. 트랙 이름이 따로 적혀 있지 않아도 묶음의 머리(장소 이름)가 있으면 그것을 `track`으로 쓴다. 같은 시간에 열리는 세션이 여럿인데 묶음 머리가 정말 없을 때만 그날을 비운다. 예: if(kakao) 26 `time-table?tab=day1`은 "트랙 타입 LIVE | AI 방향성 | 장소 B1F Team room 3 4 5" 머리 아래 세션이 이어진다 → track "AI 방향성", place "B1F Team room 3 4 5".
  - 원문이 트랙에 이름과 홀을 함께 적으면(예: "Track 1 · 메인홀") `track`은 트랙 이름("Track 1"), `place`는 홀 이름("메인홀")이다. 트랙 이름이 따로 없고 홀만 있으면 홀 이름이 `track`이다.
  - 같은 행사장에서 시각을 정해 따로 열리는 곁 프로그램(이력서 피드백 · 멘토링 · 부스 세션)은 그 이름의 트랙(예: "Program")으로 넣는다(곁 프로그램의 마감 · 신청 링크를 기수의 값으로 쓰지 않는 3판 규칙은 그대로다).
  - `place`는 그 항목만의 홀 · 방 이름(트랙과 같으면 비워도 된다). `speakers`는 원문에 적힌 발표자 이름과 소속 · 직함(10명까지). 정해지지 않았으면 빈 목록.
  - `sourceUrl`: 세션 상세 페이지처럼 그 항목만의 원문 페이지가 링크 목록에 있으면 그 주소, 없으면 null.
  - `description`은 원문의 세션 소개가 있을 때만 사실 위주로 옮긴다.
- 항목은 300개까지다. 세션이 많으면 세션 목록 · 프로그램 표 페이지를 받아(한도 안에서) 빠짐없이 옮긴다.
- **블록 하루의 순서를 처음부터 끝까지 글로 읽었을 때만 그날의 시간표를 넣는다.** 시간 선택 · 탭 화면이라 한 시간대만 글로 보이고 나머지가 이미지(전체 시간표 그림)거나 받지 못한 날이면, 보이는 몇 항목만 넣지 말고 그날은 비운 뒤 `finish`의 `reason`에 까닭을 적는다(예: FEConf 2026은 11:00 시간대만 글이고 전체 시간표는 그림이다). 여러 날 블록이면 다 읽은 날만 넣는다. 날짜 탭 주소(`?tab=day2`)를 받아도 같은 글(첫날)이 오면, 그 글의 머리에 적힌 날(예: "DAY 1 10.13.TUE")의 시간표는 넣고 읽지 못한 날만 비운다.
- 원문의 순서 이름을 그대로 쓴다(예: "Opening Keynote", "점심 시간"). 세션 제목을 지어내거나 줄이지 않는다.

### 예

- 우아콘 2026(2026-10-28, 그랜드 인터컨티넨탈 서울 파르나스): `schedules`에 SELECTION "입장권 추첨 결과 발송"과 ACTIVITY 블록 "우아콘 2026" 2026-10-28 10:00 ~ 17:30 하나. `timetable`에 "오프닝 키노트" 10:00~10:30(track 없음), 트랙마다의 세션들(10:50~12:30, 13:50~17:30, track은 발표장 이름), "점심" 12:30~13:50(BREAK). "오전 세션" · "오후 세션"을 일정으로 내지 않는다.
- 드로이드나이츠 2026: ACTIVITY 블록 "드로이드나이츠 2026" 하나에 `timetable`로 "등록"(ITEM) · 키노트 · 트랙별 세션 · "점심"(BREAK). "등록 · 오전 세션 · 점심 · 오후 세션"을 일정 넷으로 내지 않는다.
- 대회(예: 예선은 온라인, 본선은 서울의 한 장소): SELECTION "참가 접수 마감" · "본선 진출자 발표", ACTIVITY 블록 "온라인 예선"(예선 날짜 · 시각)과 "본선"(본선 날짜 · 시각). 본선 하루의 개회 · 경연 · 심사 · 시상은 `schedule: "본선"`의 `timetable`.
- 해커톤(무박 2일, 같은 장소): ACTIVITY 블록 "본 행사" 토 10:00 ~ 일 14:00 하나. 개회 · 팀 빌딩 · 개발 · 중간 점검 · 밤샘 개발(토 22:00 ~ 일 06:00) · 발표 · 시상은 `timetable`. 다른 날 따로 열리는 "사전 교육"은 다른 블록.

## 지난 기수(4판)

- **"이미 있는 기수와 같다"에서 멈추지 않는다.** 지난 기수도 수집 범위다(3판 "수집 범위를 좁히지 않는다"). 시리즈의 공식 사이트가 지난 기수의 페이지로 이어져 있으면(연도별 주소, 메뉴의 "지난 행사" · "Archive" · 연도 탭, 예: `2025.feconf.kr`, `if.kakao.com/2025`) 페이지 한도 안에서 **최근 기수부터** 받아 기수마다 제출한다. 요청의 "이미 있는 기수"에 있는 기수는 바뀐 값(빠진 시간표 · 일정 · 기간 등)이 있을 때만 다시 낸다.
- 차례: **지금(또는 가장 최근) 기수의 일정 · 시간표가 먼저**다. 그다음 지난 기수를 최근 것부터 받는다. 한도가 모자라 받지 못한 기수가 남으면 다음 수집으로 미루고, `finish`의 `reason`에 "받지 못한 지난 기수: 2023, 2022"처럼 적는다.
- 연도별 주소를 짐작해 받아 볼 수 있다(`2025.<도메인>`, `<사이트>/2025`). 받지 못하면(없는 주소) 넘어간다. 뉴스 · 블로그보다 그 기수의 공식 페이지를 출처로 쓴다.
$add$,
       'CANDIDATE',
       'SEED',
       v3.id,
       '일정은 블록으로, 세부는 시간표로(블록 단위 · timetable 칸 · 우아콘 · 드로이드나이츠 · 대회 · 해커톤 · 여러 날 컨퍼런스 예), 지난 기수 페이지를 최근 것부터',
       now(),
       null
from collection_instructions v3
where v3.id = '8c0b6b1e-5f0a-4f39-9d55-2a8c4f1a0005';

-- 3판이 적용 중이었으면 4판으로 바꾼다(범위마다 ACTIVE 하나: 적용 기록 → 3판 물러남 → 4판 적용)
insert into collection_instruction_activations (id, instruction_id, previous_id, scope, program_id, activated_by, activated_at)
select '8c0b6b1e-5f0a-4f39-9d55-2a8c4f1a0008', '8c0b6b1e-5f0a-4f39-9d55-2a8c4f1a0007', v3.id, 'COMMON', null, null, now()
from collection_instructions v3
where v3.id = '8c0b6b1e-5f0a-4f39-9d55-2a8c4f1a0005'
  and v3.status = 'ACTIVE'
  and exists (select 1 from collection_instructions where id = '8c0b6b1e-5f0a-4f39-9d55-2a8c4f1a0007');

update collection_instructions
set status = 'RETIRED'
where id = '8c0b6b1e-5f0a-4f39-9d55-2a8c4f1a0005'
  and exists (select 1 from collection_instruction_activations where id = '8c0b6b1e-5f0a-4f39-9d55-2a8c4f1a0008');

update collection_instructions
set status       = 'ACTIVE',
    activated_at = now()
where id = '8c0b6b1e-5f0a-4f39-9d55-2a8c4f1a0007'
  and exists (select 1 from collection_instruction_activations where id = '8c0b6b1e-5f0a-4f39-9d55-2a8c4f1a0008');
