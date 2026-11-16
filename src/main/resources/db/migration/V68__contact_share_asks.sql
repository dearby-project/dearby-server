-- 참가자 목록에서 공유의 "처음 들어가면 묻기"를 이미 물었는지(docs/api/contact-share.md "처음 들어가면 묻기").
-- 물은 사람만 행이 있다. 기기를 바꿔도 다시 묻지 않게 서버에 둔다. 참가 기록을 지우면(신청 취소 · 빼기 · 탈퇴 파기) 함께 지워진다
create table activity_contact_share_asks
(
    user_id     uuid        not null,
    activity_id uuid        not null,
    asked_at    timestamptz not null,
    constraint activity_contact_share_asks_pkey primary key (user_id, activity_id),
    constraint activity_contact_share_asks_participation_fkey foreign key (user_id, activity_id)
        references activity_participations (user_id, activity_id) on delete cascade
);
