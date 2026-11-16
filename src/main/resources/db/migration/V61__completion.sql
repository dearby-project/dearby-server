-- 수료(docs/api/participation.md "수료", dearby-contracts product/02-states-policies.md "수료", 01-domain `completedAt`).
-- 참가 기록에 칸 셋을 더한다. 기존 행은 모두 null(수료 표시 없음)이다.
--   completed_at: 수료로 표시한 시각
--   completion_source: 누가 남겼는지. HOST(호스트가 표시, 앱 참여 활동) · SELF(본인 기록, 바깥 신청 활동)
--   completed_by: 표시한 사람(계정 행을 지우면 null)
alter table activity_participations
    add column completed_at      timestamptz,
    add column completion_source varchar(10),
    add column completed_by      uuid,
    add constraint activity_participations_completed_by_fkey foreign key (completed_by) references users (id) on delete set null,
    add constraint activity_participations_completion_check check (
        (completed_at is null and completion_source is null) or
        (completed_at is not null and completion_source in ('HOST', 'SELF') and save_type = 'APPLIED'));
