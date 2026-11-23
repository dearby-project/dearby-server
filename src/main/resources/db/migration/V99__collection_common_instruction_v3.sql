-- 수집 공통 지침 3판(docs/api/collection.md "지침과 판", 계약 "수집 규칙 보강(공통 지침 3판)"). 실제 검사 루프(2026-11-24, 결과 113건)에서
-- 자주 틀린 것을 막는 절을 2판(V92) 끝에 더하고, 첫 줄의 수집 범위("한국에서 열리는 활동")를 계약대로 넓힌다.
-- V92와 같은 방식이다: 판 번호는 그때의 가장 큰 COMMON 판 + 1(운영자가 그새 다른 판을 만들었어도 겹치지 않는다).
-- 2판이 적용 중이면 3판을 적용하고(2판은 물러남, 적용 기록을 남긴다) 운영자가 다른 판을 적용해 두었으면 후보로만 넣는다(어드민에서 비교 · 적용).
-- 범위마다 ACTIVE는 하나(부분 유일 색인)라 적용 기록 → 2판 물러남 → 3판 적용 차례로 한다.
-- 되돌리기는 어드민에서 2판을 다시 적용하면 된다. 2판 행이 없는 DB면 아무것도 넣지 않는다. 표 모양은 그대로다

insert into collection_instructions (id, scope, program_id, version, body, status, source, base_id, note, created_at, activated_at)
select '8c0b6b1e-5f0a-4f39-9d55-2a8c4f1a0005',
       'COMMON',
       null,
       (select max(version) + 1 from collection_instructions where scope = 'COMMON'),
       replace(v2.body,
               '한국에서 열리는 활동(',
               '한국에서 열리거나 한국에서 참여할 수 있는 활동과 그 시리즈의 해외 현지 기수(') || $add$

## 꼭 지킬 것(3판)

- **달까지만 적힌 날짜를 1일 · 말일로 지어내지 않는다.** 원문이 "2026.09 ~ 2027.01", "1월 시작"처럼 달까지만 알리면 그 기간 칸(모집 기간 · 활동 기간)은 비우고, 일정에 글자 날짜(`dateLabel`, 예: "2026년 9월 ~ 2027년 1월")로 남긴다. 예: SOPT · SSAFY의 활동 기간 "2026.09 ~ 2027.01"을 2026-09-01 ~ 2027-01-31로 넣은 것은 틀렸다.
- **일정에 교육 · 행사의 시작과 끝 날짜가 있으면 활동 기간(`period`)에도 넣는다.** 일정에만 날짜를 넣고 활동 기간을 비우지 않는다. 예: 일정에 "본선 10/27~10/28"이 있는 대회는 활동 기간도 2026-10-27 ~ 2026-10-28이다. 본문에 접수 · 지원 · 신청 기간이 있으면 모집 기간(`recruitment`)을 꼭 채운다.
- **행사 안의 곁 프로그램은 그 기수의 값이 아니다.** 행사 안에서 따로 받는 이벤트 · 상담 · 발표자 모집 · 이력서 접수의 마감 · 신청 링크 · 혜택은 그 기수의 모집 기간 · 신청 링크 · 혜택 · 선발 일정에 넣지 않는다. 예: 컨퍼런스 페이지의 "Call for Resume 지원 마감"은 컨퍼런스 참가 신청의 모집 기간이 아니다.
- **자리표시 날짜와 글이 올라온 날짜는 일정이 아니다.** 모든 단계(서류 · 면접 · 발표 · 활동)가 같은 날("09.17")로 찍힌 표는 아직 정해지지 않은 자리표시 값으로 보고 넣지 않는다. 기사 · 블로그 · 공지 글이 올라온 날짜를 일정 날짜로 쓰지 않는다.
- **기수 이름은 원문의 기수 표기를 따른다.** "4기B", "6기"처럼 원문에 적힌 그대로 쓰고, 요청의 "이미 있는 기수"와 같은 모양(예: "시리즈 이름 + 기수")으로 쓴다. "4기B"를 "4기"로 줄이거나 다른 기수와 다른 모양으로 쓰지 않는다.
- **수집 범위를 좁히지 않는다.** 지난 기수(이미 끝난 기수), 해외 현지에서 열리는 기수 · 행사, 어린이 · 청소년 대상 활동도 그 시리즈의 기수면 제출한다. 넣을지는 운영자가 확인할 때 정한다.
- **링커리어 · 티켓타코도 참고한다.** 시작 주소(공식 사이트)에서 날짜 · 신청 링크 · 자격 · 비용을 다 찾지 못했거나 본문을 읽지 못했으면, `WebSearch`로 링커리어(linkareer.com)의 그 기수 모집 공고와 티켓타코(ticketa.co)의 그 행사 예매 페이지를 찾아(예: "TAVE 18기 링커리어", "FEConf 2026 티켓타코") `fetch_page`로 받아 읽는다. 동아리 · 대외활동 · 교육 과정 모집은 링커리어에, 컨퍼런스 · 밋업 예매는 티켓타코에 자주 올라온다. 그 시리즈의 그 기수 글이 맞는지(이름 · 기수 · 주최) 확인하고 쓴다. 공식 사이트와 값이 다르면 공식 사이트를 따른다. 값의 근거가 그 페이지에 있으면 `sourceUrl`과 `evidenceQuote`도 그 페이지에서 가져오고, 예매 · 지원 페이지 주소는 `applyUrl`로 쓴다(`officialUrl`은 공식 사이트).
$add$,
       'CANDIDATE',
       'SEED',
       v2.id,
       '실제 검사 루프(113건)에서 자주 틀린 것: 달까지만 있는 날짜 · 빈 활동 · 모집 기간 · 곁 프로그램 · 자리표시 날짜 · 기수 이름 · 수집 범위 · 링커리어 · 티켓타코 참고',
       now(),
       null
from collection_instructions v2
where v2.id = '8c0b6b1e-5f0a-4f39-9d55-2a8c4f1a0003';

-- 2판이 적용 중이었으면 3판으로 바꾼다
insert into collection_instruction_activations (id, instruction_id, previous_id, scope, program_id, activated_by, activated_at)
select '8c0b6b1e-5f0a-4f39-9d55-2a8c4f1a0006', '8c0b6b1e-5f0a-4f39-9d55-2a8c4f1a0005', v2.id, 'COMMON', null, null, now()
from collection_instructions v2
where v2.id = '8c0b6b1e-5f0a-4f39-9d55-2a8c4f1a0003'
  and v2.status = 'ACTIVE'
  and exists (select 1 from collection_instructions where id = '8c0b6b1e-5f0a-4f39-9d55-2a8c4f1a0005');

update collection_instructions
set status = 'RETIRED'
where id = '8c0b6b1e-5f0a-4f39-9d55-2a8c4f1a0003'
  and exists (select 1 from collection_instruction_activations where id = '8c0b6b1e-5f0a-4f39-9d55-2a8c4f1a0006');

update collection_instructions
set status       = 'ACTIVE',
    activated_at = now()
where id = '8c0b6b1e-5f0a-4f39-9d55-2a8c4f1a0005'
  and exists (select 1 from collection_instruction_activations where id = '8c0b6b1e-5f0a-4f39-9d55-2a8c4f1a0006');
