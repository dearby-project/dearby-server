-- 쓰지 않게 된 공개 파일 지우기(fixabley/dearby-server#167, docs/api/uploads.md "공개 파일 지우기"): 지울 공개 키의 대기열.
-- 파일 칸을 바꾸거나 뗀 저장, 자원을 지우는 트랜잭션이 옛 키를 함께 넣는다. 커밋 뒤 저장소에서 지우면 행을 지우고, 실패하면 남겨
-- 하루 한 번 작업이 다시 지운다. 공개 키에는 사용자 id가 없어 개인정보가 아니다
create table discarded_files
(
    file_key     varchar(200)             not null,
    discarded_at timestamp with time zone not null,
    constraint discarded_files_pkey primary key (file_key)
);
