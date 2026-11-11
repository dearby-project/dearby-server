-- 앱 참여 신청 · 승인 · 거절(fixabley/dearby-server#117 1단계, docs/api/participation.md "앱 참여 신청").
-- 참가 기록(activity_participations)에 칸만 더하고 기존 행의 값은 바꾸지 않는다(모두 null: 지금까지의 본인 기록).
-- 번호는 V35(직무 겹침 정리 #179) 다음이다. 제약 이름은 직접 적는다
alter table activity_participations
    -- 앱 참여 활동(INSTANT · APPROVAL)에 신청한 기록의 상태. null이면 신청이 아닌 본인 기록(지원함 · 찜 · 캘린더에만)
    add column approval_status varchar(20),
    -- 신청한 시각(승인 대기열의 순서). 다시 신청하면 그 시각으로 바뀐다
    add column applied_at      timestamp with time zone,
    -- 승인 · 거절한 사람과 시각(바로 참여는 신청한 사람 자신이 아니라 null이고 시각만 있다). 결정한 사람의 계정 행을 지우면 비운다
    add column decided_by      uuid,
    add column decided_at      timestamp with time zone,
    add constraint activity_participations_decided_by_fkey foreign key (decided_by) references users (id) on delete set null,
    add constraint activity_participations_approval_status_check
        check (approval_status in ('PENDING', 'APPROVED', 'REJECTED')),
    -- 신청이면 신청 시각이 있고 지원함이다. 결정 시각은 결정된 신청에만
    add constraint activity_participations_application_check check (
        (approval_status is null and applied_at is null and decided_at is null and decided_by is null)
            or (approval_status is not null and applied_at is not null and save_type = 'APPLIED'
            and ((approval_status = 'PENDING') = (decided_at is null)))
        );
-- 정원 셈(활동마다 승인된 신청 수)과 참가자 목록(활동마다 신청 순)
create index activity_participations_applications_idx on activity_participations (activity_id, applied_at)
    where approval_status is not null;
