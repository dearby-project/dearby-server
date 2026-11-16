-- 팀으로 지원하기(docs/api/team.md "팀으로 지원하기"): 팀장이 지원하면 팀원마다 신청이 생기고 같은 팀에 묶인다(계약 02 "팀으로 지원하기").
-- 칸 하나만 더한다(기존 행은 null, 개인 신청). 팀을 지우면 비워진다(지원한 팀은 지원을 취소하기 전에 지울 수 없다)
alter table activity_participations
    add column team_id uuid references teams (id) on delete set null,
    add constraint activity_participations_team_check check (team_id is null or approval_status is not null);

create index activity_participations_team_id_idx on activity_participations (team_id) where team_id is not null;
