-- 활동 안 팀 꾸리기의 "초대 받지 않기"(dearby-contracts 02 "활동 안에서 팀 꾸리기", docs/api/team.md "초대 받지 않기").
-- 켠 참가자는 팀 찾기 목록에서 빠지고 초대를 받지 않는다. 참가 기록을 지우면(신청 취소) 함께 지워진다. 새 표만 더한다
create table team_opt_outs
(
    user_id     uuid                     not null,
    activity_id uuid                     not null,
    created_at  timestamp with time zone not null,
    primary key (user_id, activity_id),
    foreign key (user_id, activity_id) references activity_participations (user_id, activity_id) on delete cascade
);
