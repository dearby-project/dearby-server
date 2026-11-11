-- 직무 분류 겹침 정리(2026-11-11 사용자 결정, 추천안): 운영에서 어드민으로 "개발 › 프론트엔드" 아래에 더한
-- iOS · android · 크로스플랫폼 앱 · PC를 지운다. iOS · Android · 크로스플랫폼 앱은 "개발" 바로 아래에 이미 있고,
-- PC는 "개발 › 응용 SW · SI"(별칭 데스크톱)와 겹친다.
-- 누군가 고른 노드(희망 직무 · 조직별 직업)와 아래 노드가 있는 노드는 지우지 않고 남긴다(그런 경우는 어드민에서 옮긴 뒤 지운다).
-- 그런 노드가 없는 DB(로컬 · 새 DB)에서는 아무것도 하지 않는다.
delete from job_categories c
using job_categories frontend, job_categories dev
where c.parent_id = frontend.id
  and frontend.parent_id = dev.id
  and dev.parent_id is null
  and dev.name ->> 'ko' = '개발'
  and frontend.name ->> 'ko' = '프론트엔드'
  and lower(c.name ->> 'ko') in ('ios', 'android', '크로스플랫폼 앱', 'pc')
  and not exists (select 1 from job_categories child where child.parent_id = c.id)
  and not exists (select 1 from profile_desired_jobs d where d.job_category_id = c.id)
  and not exists (select 1 from organization_jobs o where o.job_category_id = c.id);
