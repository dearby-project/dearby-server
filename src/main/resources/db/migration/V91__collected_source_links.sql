-- 수집한 정보의 출처 표시와 일정 항목의 원문 링크(dearby-contracts product/02-states-policies.md "수집한 정보", docs/api/collection.md
-- "활동에 싣는 수집 정보"), 근거 구절 대조 결과(docs/api/collection.md "근거 구절 대조"). 칸만 더한다: 이전 서버는 이 칸들을 모르고
-- 쓰지 않는다(활동 · 일정 고치기의 upsert도 이 칸을 건드리지 않으므로 이전 서버로 되돌려도 값이 남는다).

-- 활동: 자동 수집이 마지막으로 반영하거나(APPLIED) 같다고 확인한(UNCHANGED) 결과의 출처 페이지와 수집 시각. 수집이 아닌 활동은 null
alter table activities
    add column collected_source_url varchar(500),
    add column collected_at         timestamp with time zone,
    add constraint activities_collected_source_url_check check (collected_source_url ~ '^https://\S+$');

-- 일정: 그 항목만의 원문 링크(세션 상세 페이지 등). 수집 반영만 쓴다(활동 고치기 본문에는 없다)
alter table activity_schedules
    add column source_url varchar(500),
    add constraint activity_schedules_source_url_check check (source_url ~ '^https://\S+$');

-- 수집 결과: 근거 구절이 그 실행에서 받은 페이지 글에 있었는지(배치가 대조). null은 대조하지 않은 결과(이 칸 전의 결과)
alter table collection_items
    add column evidence_verified boolean;

-- 이미 반영된 수집 결과로 채운다(활동마다 가장 늦게 만든 APPLIED · UNCHANGED 결과)
update activities a
set collected_source_url = latest.source_url,
    collected_at         = latest.collected_at
from (select distinct on (activity_id) activity_id, source_url, collected_at
      from collection_items
      where activity_id is not null
        and status in ('APPLIED', 'UNCHANGED')
      order by activity_id, created_at desc) latest
where a.id = latest.activity_id;

-- 일정의 원문 링크: 그 결과의 반영한 값(effective)의 일정 가운데 같은 묶음 · 같은 제목(공백 정리 · 소문자)인 기본 일정에
update activity_schedules s
set source_url = matched.url
from (select distinct on (sc.id) sc.id, item_schedule ->> 'sourceUrl' as url
      from (select distinct on (activity_id) activity_id, effective
            from collection_items
            where activity_id is not null
              and status in ('APPLIED', 'UNCHANGED')
            order by activity_id, created_at desc) latest
               cross join lateral jsonb_array_elements(coalesce(latest.effective -> 'schedules', '[]'::jsonb)) item_schedule
               join activity_schedule_groups g on g.activity_id = latest.activity_id
               join activity_schedules sc on sc.group_id = g.id
          and sc.phase = item_schedule ->> 'phase'
          and lower(regexp_replace(btrim(sc.title), '\s+', ' ', 'g')) =
              lower(regexp_replace(btrim(item_schedule ->> 'title'), '\s+', ' ', 'g'))
      where item_schedule ->> 'sourceUrl' ~ '^https://\S+$'
        and length(item_schedule ->> 'sourceUrl') <= 500
      order by sc.id) matched
where s.id = matched.id;
