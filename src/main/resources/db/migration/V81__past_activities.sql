-- 지난 활동 추가(docs/api/participation.md "지난 활동 추가", dearby-contracts product/05-profile.md "지난 활동 추가", 2026-11-17).
-- 기존 행은 바꾸지 않는다(새 칸은 모두 null · false로 시작한다).

-- 1. 참가 기록에 칸 셋을 더한다.
--   attended_at: 수집한 활동(바깥 신청)에 "참여했어요"를 누른 때. 본인 기록의 참가 확정이고 선발 단계 기록과 관계없이 참가자다.
--     지원함이고 앱 참여 신청이 아닌 기록에만 둔다
--   confirmation_request: 호스트가 연 활동(앱 참여)에 "참여했어요"로 낸 참여 확인 요청이다(신청 칸을 같이 쓴다: 대기 → 호스트가 확인 · 거절).
--     신청(approval_status)이 있는 기록에만 true다
--   requested_completion: 참여 확인 요청에 "수료했어요"를 함께 골랐는지. 호스트가 확인하면 수료 표시가 된다
alter table activity_participations
    add column attended_at          timestamptz,
    add column confirmation_request boolean not null default false,
    add column requested_completion boolean not null default false,
    add constraint activity_participations_attended_check check (
        attended_at is null or (save_type = 'APPLIED' and approval_status is null)),
    add constraint activity_participations_confirmation_request_check check (
        (not confirmation_request or approval_status is not null) and
        (not requested_completion or confirmation_request));

-- 2. 목록에 없는 지난 활동의 등록 요청. 적자마자 그 회원의 활동 기록에 개인 기록("본인이 기록함")으로 나오고,
-- 운영자가 수집한 활동으로 만들거나 이미 있는 활동에 이으면(LINKED) 그 활동의 참가 기록이 대신한다. 반려(REJECTED)해도 개인 기록으로 남는다.
--   organization_id: 고른 조직(없으면 자유 글). organization_name: 자유 글이거나 고른 조직의 그때 이름(조직이 지워져도 남는다)
--   start_month · end_month: 기간의 시작 · 끝 달(그 달 1일로 둔다). 끝은 비울 수 있다(아직 하는 중)
--   activity_id: 이은 활동. 활동이 지워지면 null(요청은 LINKED로 남고 개인 기록으로 돌아오지 않는다)
create table past_activity_requests
(
    id                uuid         not null,
    user_id           uuid         not null,
    name              varchar(100) not null,
    organization_id   uuid,
    organization_name varchar(100) not null,
    program_kind      varchar(20)  not null,
    start_month       date         not null,
    end_month         date,
    url               varchar(500),
    completed         boolean      not null default false,
    status            varchar(20)  not null default 'PENDING',
    activity_id       uuid,
    reason            varchar(500),
    decided_by        uuid,
    decided_at        timestamptz,
    created_at        timestamptz  not null,
    updated_at        timestamptz  not null,
    constraint past_activity_requests_pkey primary key (id),
    constraint past_activity_requests_user_id_fkey foreign key (user_id) references users (id) on delete cascade,
    constraint past_activity_requests_organization_id_fkey foreign key (organization_id) references organizations (id) on delete set null,
    constraint past_activity_requests_activity_id_fkey foreign key (activity_id) references activities (id) on delete set null,
    constraint past_activity_requests_decided_by_fkey foreign key (decided_by) references users (id) on delete set null,
    constraint past_activity_requests_status_check check (status in ('PENDING', 'LINKED', 'REJECTED')),
    constraint past_activity_requests_kind_check check (program_kind in
        ('BOOTCAMP', 'CLUB', 'CONTEST', 'HACKATHON', 'STUDY', 'OTHER', 'CONFERENCE', 'MEETUP', 'LECTURE', 'WORKSHOP')),
    constraint past_activity_requests_months_check check (
        extract(day from start_month) = 1 and
        (end_month is null or (extract(day from end_month) = 1 and end_month >= start_month))),
    constraint past_activity_requests_decision_check check ((status = 'PENDING') = (decided_at is null))
);
create index past_activity_requests_user_id_idx on past_activity_requests (user_id);
create index past_activity_requests_status_idx on past_activity_requests (status, created_at);
create index past_activity_requests_activity_id_idx on past_activity_requests (activity_id);
