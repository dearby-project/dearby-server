-- 팀 초대 메시지 신고(계약 02 "활동 안에서 팀 꾸리기": "초대 메시지는 신고할 수 있습니다", docs/api/report.md "팀 초대").
-- 신고 도메인에 TEAM_INVITATION을 더한다(target_id는 team_invitations.id, 외래 키 없음: 팀이 해체되면 초대 행도 지워진다).
-- 대상이 지워져도 운영자가 무엇을 신고했는지 보게 신고 시점의 신고한 글(초대 · 합류 요청의 메시지, 300자)을 target_content에 남긴다.
-- 기존 행(프로필 신고)은 null이다. 이전 서버는 이 칸을 쓰지 않고 TEAM_INVITATION 행은 그 목록 주소(profiles)에 나오지 않는다
alter table reports
    drop constraint reports_report_domain_check;
alter table reports
    add constraint reports_report_domain_check check (report_domain in ('PROFILE', 'TEAM_INVITATION'));
alter table reports
    add column target_content varchar(300);
