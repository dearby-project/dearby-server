-- 운영에 수집해 넣은 활동의 일정 데이터 바로잡기(2026-11-23). 행을 id로 짚어 고친다: 그 행이 없는 DB(개발 · 테스트)에서는 아무것도 바뀌지 않는다.

-- 1. 카카오테크 부트캠프 5기 세 활동(클라우드 네이티브 · 풀스택 · AI 실무 개발): "2차 전형 - 인성검사"(11월 25~29일)가 맨 뒤(교육 시작 뒤)에 있었다.
--    날짜 순서대로 "1차 합격자 발표"와 "2차 전형 - 면접" 사이로 옮긴다. 뒤의 네 일정은 한 자리씩 밀린다
update activity_schedules
set position = 2
where id in ('f8783fa4-6e57-42eb-8729-681c2960aafd', '0b92ef45-fb6c-4260-8935-6b68e607b4d3',
             'f4a921e8-fc91-4b76-baa3-85501745ac4e')
  and position = 6;

update activity_schedules
set position = position + 1
where id in (
    -- 클라우드 네이티브 5기: 면접, 최종 합격자 발표, HRD-Net 수강신청, 교육 시작
             '82d98a47-2d1f-4d8e-9e08-5992e8eaec1e', 'f5f1f5b1-78fe-4b29-885c-5177a2998b64',
             '05eea982-6fc4-459a-9862-9b821f3139e4', 'f4a3975e-09ea-4206-bd64-1b34ec00d4a0',
    -- 풀스택 5기
             '2a2a13a0-398b-48b9-bc8b-dce6a401ef5b', '8ca2bce4-dc30-42b8-83d3-17577507cd47',
             'fa8db2b0-27e7-4dd3-a529-0138cf6f534e', '03c02a02-7f5d-405f-a4e9-53f7c13a781e',
    -- AI 실무 개발 5기
             'da901fda-2a8a-4087-8bba-7682af7662bf', 'f5ea4af3-c19f-4f9b-a9a2-10817e9f2e1c',
             '07ac095f-654f-4ceb-8c0c-b2290ba4a35f', '4200afc9-a757-402b-be4a-6303725f3955')
  and position between 2 and 5;

-- 2. DDD 14기: 활동 기간의 "중간 발표"(2027년 1월 2일)와 "최종 발표"(2027년 2월 27일)가 선발 과정으로 들어 있었다. 활동 일정으로 바꾼다.
--    상태 선택지 · 선발 단계가 붙지 않은 행만(활동 일정에는 둘 다 둘 수 없다)
update activity_schedules s
set phase = 'ACTIVITY'
where s.id in ('2eac2da4-6cb3-40e4-8970-41f6d1e4212e', '1fb223dd-a251-462c-88f0-8bc7b7292174')
  and s.phase = 'SELECTION'
  and s.stage_id is null
  and not exists(select 1 from activity_schedule_status_options o where o.schedule_id = s.id);
