-- 가져온 수집 결과 반영(docs/api/collection.md "가져온 수집 결과 반영"). 운영 서버 밖(로컬 서버)에서 돌리고 사람이 검사한 수집 실행을
-- 데이터 마이그레이션으로 넣고, 그 실행을 여기에 등록하면 서버가 뜰 때 실행의 확인 대기(PENDING) 결과를 공개하기와 같은 경로로 한 번 반영한다.
-- 표 하나를 더하기만 한다(이미 있는 표 · 행은 건드리지 않는다). 데이터 행은 넣지 않는다

-- applied_at이 null이면 아직 반영하지 않은 실행이다. 반영을 다 돌면(실패한 결과가 있어도) 채운다. 실행을 지우면 함께 지운다
create table collection_import_runs
(
    run_id     uuid        not null primary key references collection_runs (id) on delete cascade,
    note       text check (note is null or length(note) <= 200),
    created_at timestamptz not null default now(),
    applied_at timestamptz
);
