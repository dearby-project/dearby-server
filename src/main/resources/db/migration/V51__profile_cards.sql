-- 명함(docs/api/card.md, dearby-contracts product/05-profile.md "명함"). 2026-11-16 사용자 결정: 프로필 항목 가운데 건넬 것을 골라
-- 묶은 명함을 주인마다 5장까지 둔다. 이 버전은 주인이 명함을 만들고 고치는 데까지다. 건네기(QR 교환, 참가자 목록 공유)와
-- 받은 사람에게 보이기는 다음 단계이고, 그때 건넨 기록 표가 profile_cards.id를 참조한다(그래서 명함에 따로 id를 둔다).
-- 새 표 둘만 더한다. 기존 행은 바꾸지 않는다: 기본 명함은 SQL로 채우지 않고 서버가 주인의 명함을 처음 읽거나 쓸 때 만든다.
-- 명함은 프로필이 있어야 만든다. 주인은 프로필의 기본 키(user_id)로 가리키고 계정 · 프로필 행을 지우면 함께 지워진다(on delete
-- cascade). 탈퇴한 계정의 프로필 행은 핸들을 쥔 채 2년 남으므로 명함은 탈퇴 30일 뒤 서버의 파기 작업이 따로 지운다

-- 명함. name은 주인만 본다(길이는 Card.NAME_MAX와 같다). position은 만든 순서(작을수록 앞, 지우면 빈 번호가 남는다)
create table profile_cards
(
    id         uuid                     not null,
    user_id    uuid                     not null,
    name       varchar(30)              not null,
    is_default boolean                  not null,
    position   integer                  not null,
    created_at timestamp with time zone not null,
    updated_at timestamp with time zone not null,
    constraint profile_cards_pkey primary key (id),
    constraint profile_cards_user_id_fkey foreign key (user_id) references profiles (user_id) on delete cascade
);
create index profile_cards_user_id_position_idx on profile_cards (user_id, position);
-- 기본 명함은 주인마다 하나까지다. 하나 이상인 것은 서버가 지킨다(처음 읽거나 쓸 때 만들고 기본 명함은 지우지 못한다)
create unique index profile_cards_user_id_default_key on profile_cards (user_id) where is_default;

-- 명함에 담은 항목. 값의 사본이 아니라 프로필 항목을 가리키는 표시다: kind는 항목의 종류, ref는 여러 개일 수 있는 종류에서 어느
-- 것인지다. 프로필의 목록은 고칠 때 지우고 다시 넣어 행이 바뀌므로 행이 아니라 바뀌지 않는 값으로 가리킨다(외래 키 없음):
--   CURRENT_JOB: 조직 id, 직무가 있으면 조직 id:직무 분류 id / SOCIAL_LINK · CONTACT: 종류의 API 이름(github, email …)
--   LINK: 주소 / PROJECT: 프로젝트 id / 그 밖의 종류는 하나뿐이라 null
-- 가리키는 것이 프로필에서 없어진 행은 응답에서 빼고, 프로필을 고칠 때 서버가 지운다. 종류를 늘릴 때는 두 check와 CardItemKind를
-- 함께 바꾼다. 고칠 때 지우고 다시 넣는다
create table profile_card_items
(
    card_id uuid        not null,
    kind    varchar(30) not null,
    ref     varchar(500),
    constraint profile_card_items_card_id_fkey foreign key (card_id) references profile_cards (id) on delete cascade,
    constraint profile_card_items_card_id_kind_ref_key unique nulls not distinct (card_id, kind, ref),
    constraint profile_card_items_kind_check check (kind in (
        'REAL_NAME', 'EMPLOYMENT_STATUS', 'CURRENT_JOB', 'DESIRED_JOBS', 'JOB_SEEKING', 'BIO', 'SOCIAL_LINK', 'LINK',
        'CONTACT', 'PARTICIPATING_ACTIVITIES', 'PAST_ACTIVITIES', 'PROJECT'
        )),
    constraint profile_card_items_ref_check check (
        (ref is not null) = (kind in ('CURRENT_JOB', 'SOCIAL_LINK', 'LINK', 'CONTACT', 'PROJECT'))
        )
);
