-- 참가자 목록에서 공유(docs/api/contact-share.md, 계약 02 "참가자 목록에서 공유").
-- activity_contact_share_settings: 활동마다 호스트가 켠 연락처 공유(contactShareEnabled). 행이 없으면 꺼짐이다.
-- 활동 본문(PUT /v1/activities/{id})과 따로 둔다: 그 칸을 모르는 관리 화면의 고치기가 끄지 않게
create table activity_contact_share_settings
(
    activity_id uuid        not null,
    enabled     boolean     not null,
    updated_by  uuid,
    updated_at  timestamptz not null,
    constraint activity_contact_share_settings_pkey primary key (activity_id),
    constraint activity_contact_share_settings_activity_id_fkey foreign key (activity_id) references activities (id) on delete cascade,
    constraint activity_contact_share_settings_updated_by_fkey foreign key (updated_by) references users (id) on delete set null
);

-- activity_contact_shares: 그 활동의 참가자 목록에 나를 보이기(켠 사람만 행이 있다, 기본은 꺼짐).
-- 참가 기록을 지우면(신청 취소 · 빼기 · 탈퇴 파기) 함께 지워진다
create table activity_contact_shares
(
    user_id     uuid        not null,
    activity_id uuid        not null,
    created_at  timestamptz not null,
    constraint activity_contact_shares_pkey primary key (user_id, activity_id),
    constraint activity_contact_shares_participation_fkey foreign key (user_id, activity_id)
        references activity_participations (user_id, activity_id) on delete cascade
);
create index activity_contact_shares_activity_id_idx on activity_contact_shares (activity_id);
