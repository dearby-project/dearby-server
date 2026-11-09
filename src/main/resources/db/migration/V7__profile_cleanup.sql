-- 프로필 정리(2026-11-09 사용자 결정). 항목·규칙은 docs/api/profile.md

-- 옛 핸들 30일 기록을 없앤다("handle_history 필요 없어"): 핸들을 바꾸면 옛 핸들은 바로 풀리고 옛 핸들로 찾으면 없는 프로필이다.
-- 탈퇴한 계정의 핸들을 막는 일은 soft delete(#22)에서 지운 프로필 행이 핸들을 쥐는 방식으로 한다
drop table handle_history;
