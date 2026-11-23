-- 맞춤 대기열의 취향 유사도(docs/api/recommendation.md "취향 유사도" · "저장", dearby-contracts 02 "맞춤 대기열의 추천" 2026-11-23,
-- 포스터 RECOMMENDATION ①): 활동 · 직무 분류의 임베딩(KURE-v1, 1024차원)을 pgvector에 둔다. 운영 · 개발 · 테스트 DB 모두 pgvector/pgvector:pg17이다.
-- 새 표 둘만 더한다(이전 서버는 이 표를 모르고, 표가 비어 있으면 대기열은 지금처럼 내용 관심 BM25로 매긴다). 채우기는 서버가 뜬 뒤 색인 작업이 한다
create extension if not exists vector;

-- 활동 임베딩. 모델을 바꿀 때 새 모델 벡터를 다 만든 뒤 옛 모델 행을 지우도록 (활동, 모델)마다 한 행을 둔다(activities 행을 읽을 때 2KB 벡터를 끌고 다니지 않는다).
-- source_hash = sha256(모델 + 임베딩 글): 글(활동 · 프로그램 · 조직 · 태그 이름, 소개, 대상, 지역, 설명)이 바뀐 활동만 다시 임베딩한다.
-- 예전 dearby-api의 activity_embeddings(V52)와 같은 모양이다. 대기열은 메모리에서 코사인을 재므로 벡터 색인은 두지 않는다
create table activity_embeddings
(
    activity_id uuid                     not null,
    model       varchar(200)             not null,
    embedding   halfvec(1024)            not null,
    source_hash char(64)                 not null,
    updated_at  timestamp with time zone not null,
    constraint activity_embeddings_pkey primary key (activity_id, model),
    constraint activity_embeddings_activity_id_fkey foreign key (activity_id) references activities (id) on delete cascade
);

-- 직무 분류 임베딩(기록이 없는 회원의 취향 = 희망 직무 · 현직업의 직무 분류 벡터 평균. 예전의 추천 설정 태그 벡터 대신)
create table job_category_embeddings
(
    job_category_id uuid                     not null,
    model           varchar(200)             not null,
    embedding       halfvec(1024)            not null,
    source_hash     char(64)                 not null,
    updated_at      timestamp with time zone not null,
    constraint job_category_embeddings_pkey primary key (job_category_id, model),
    constraint job_category_embeddings_job_category_id_fkey
        foreign key (job_category_id) references job_categories (id) on delete cascade
);
