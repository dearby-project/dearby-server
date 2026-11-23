-- 수집 공통 지침 2판(docs/api/collection.md "지침과 판"). 첫 실제 수집(2026-11-23)에서 본 실수를 막는 절을 1판(V84의 SEED) 끝에 더한다:
-- 날짜가 하나도 없는 새 기수를 제출함(서버도 거절한다: UNDATED_ROUND), 신청 링크 · 일정 원문 링크를 비움, 근거 구절 대조(배치가 한다).
-- 1판이 아직 적용 중이면 2판을 적용하고(1판은 물러남, 적용 기록을 남긴다) 운영자가 다른 판을 적용해 두었으면 후보로만 넣는다(어드민에서 비교 · 적용).
-- 되돌리기는 어드민에서 1판을 다시 적용하면 된다.
-- 1판 행이 없는 DB면 아무것도 넣지 않는다. 이전 서버도 이 행을 그대로 읽는다(표 모양은 그대로다)

insert into collection_instructions (id, scope, program_id, version, body, status, source, base_id, note, created_at, activated_at)
select '8c0b6b1e-5f0a-4f39-9d55-2a8c4f1a0003',
       'COMMON',
       null,
       (select max(version) + 1 from collection_instructions where scope = 'COMMON'),
       seed.body || $add$

## 꼭 지킬 것(2판)

- **날짜를 하나도 찾지 못한 새 기수는 제출하지 않는다.** 모집 기간 · 활동 기간 · 일정의 날짜 가운데 하나도 본문에 없으면 그 기수는 아직 공지되지 않은 것이다(서버도 거절한다). 요청의 "이미 있는 기수"에 바뀐 값이 있을 때만 날짜 없이 낼 수 있다.
- **신청 링크(`applyUrl`)를 찾아 넣는다.** 본문의 "지원하기 · 신청하기 · 접수하기 · 참가 신청" 단추나 글의 주소를 링크 목록에서 찾는다. 구글 폼 · 외부 접수 사이트 · 같은 사이트의 신청 페이지 모두 된다. 링크 목록에 없을 때만 null이다.
- **일정마다 원문 링크(`schedules[].sourceUrl`)를 찾아 넣는다.** 그 일정을 따로 알리는 페이지(세션 상세 · 전형 안내 · 일정 공지)가 링크 목록에 있으면 그 주소를, 그 일정이 출처(`sourceUrl`)와 다른 받은 페이지에 적혀 있으면 그 페이지 주소를 쓴다. 출처 페이지에만 있으면 null이다(화면이 출처로 보낸다).
- **근거 구절(`evidenceQuote`)은 `sourceUrl` 페이지 본문을 한 글자도 바꾸지 않고 복사한다.** 배치가 이번에 받은 그 페이지 글과 대조한다(공백 · 구두점 차이만 봐준다). 맞지 않으면 "올리지 않음"이 돌아오니 본문에서 다시 복사해 제출한다. 두 번째도 맞지 않으면 "근거 미확인"으로 운영자 확인을 기다린다.
$add$,
       'CANDIDATE',
       'SEED',
       seed.id,
       '첫 실제 수집에서 본 실수(날짜 없는 기수 · 빈 신청 링크 · 일정 원문 링크) · 근거 구절 대조',
       now(),
       null
from collection_instructions seed
where seed.id = '8c0b6b1e-5f0a-4f39-9d55-2a8c4f1a0001';

-- 1판이 적용 중이었으면 2판으로 바꾼다. 범위마다 ACTIVE는 하나(부분 유일 색인)라 적용 기록 → 1판 물러남 → 2판 적용 차례로 한다
insert into collection_instruction_activations (id, instruction_id, previous_id, scope, program_id, activated_by, activated_at)
select '8c0b6b1e-5f0a-4f39-9d55-2a8c4f1a0004', '8c0b6b1e-5f0a-4f39-9d55-2a8c4f1a0003', seed.id, 'COMMON', null, null, now()
from collection_instructions seed
where seed.id = '8c0b6b1e-5f0a-4f39-9d55-2a8c4f1a0001'
  and seed.status = 'ACTIVE'
  and exists (select 1 from collection_instructions where id = '8c0b6b1e-5f0a-4f39-9d55-2a8c4f1a0003');

update collection_instructions
set status = 'RETIRED'
where id = '8c0b6b1e-5f0a-4f39-9d55-2a8c4f1a0001'
  and exists (select 1 from collection_instruction_activations where id = '8c0b6b1e-5f0a-4f39-9d55-2a8c4f1a0004');

update collection_instructions
set status       = 'ACTIVE',
    activated_at = now()
where id = '8c0b6b1e-5f0a-4f39-9d55-2a8c4f1a0003'
  and exists (select 1 from collection_instruction_activations where id = '8c0b6b1e-5f0a-4f39-9d55-2a8c4f1a0004');
