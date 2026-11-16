-- 지원서 질문과 답변(docs/api/participation.md "지원서 질문과 답변", dearby-contracts product/01-domain.md "지원서 질문과 답변").
-- 새 표 둘만 더한다. 기존 표와 행은 바꾸지 않는다.

-- 질문: 앱에서 신청받는 활동에 호스트가 두는 질문 목록. 순서(position)가 지원서의 순서다
create table activity_questions
(
    id          uuid          not null,
    activity_id uuid          not null,
    position    integer       not null,
    kind        varchar(20)   not null,
    title       varchar(200)  not null,
    description varchar(1000),
    required    boolean       not null,
    options     varchar(100)[] not null default '{}',
    created_at  timestamptz   not null,
    constraint activity_questions_pkey primary key (id),
    constraint activity_questions_activity_id_fkey foreign key (activity_id) references activities (id) on delete cascade,
    constraint activity_questions_kind_check check (kind in ('SHORT_TEXT', 'LONG_TEXT', 'SINGLE_CHOICE', 'MULTIPLE_CHOICE', 'LINK'))
);
create index activity_questions_activity_id_idx on activity_questions (activity_id, position);

-- 답: 신청(참가 기록)마다 질문 하나에 하나. 참가 기록을 지우면(취소, 탈퇴 파기) 함께 지워진다. 질문을 가리키는 외래 키는 기본(no action)이라
-- 답이 있는 질문은 지울 수 없다(신청이 있으면 서비스가 먼저 막는다, 이것은 마지막 방어다)
create table activity_application_answers
(
    user_id     uuid           not null,
    activity_id uuid           not null,
    question_id uuid           not null,
    text_value  varchar(5000),
    choices     varchar(100)[] not null default '{}',
    answered_at timestamptz    not null,
    constraint activity_application_answers_pkey primary key (user_id, activity_id, question_id),
    constraint activity_application_answers_participation_fkey foreign key (user_id, activity_id)
        references activity_participations (user_id, activity_id) on delete cascade,
    constraint activity_application_answers_question_id_fkey foreign key (question_id) references activity_questions (id)
);
create index activity_application_answers_activity_id_idx on activity_application_answers (activity_id, user_id);
create index activity_application_answers_question_id_idx on activity_application_answers (question_id);
