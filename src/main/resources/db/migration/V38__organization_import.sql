-- 조직 가져오기(fixabley/dearby-server#176, docs/api/organization.md "가져오기"): 가져오기가 지난번에 쓴 값을 칸별로 둔다.
-- 다음 가져오기는 지금 값이 이 값과 같을 때만 새 값으로 바꾼다(그사이 사람이 고쳤으면 둔다). 어느 응답에도 싣지 않는다.
-- 가져오기로 만든 조직은 만든 사람(created_by)이 없다
alter table organizations
    add column import_snapshot jsonb,
    add constraint organizations_import_snapshot_check check (jsonb_typeof(import_snapshot) = 'object');
