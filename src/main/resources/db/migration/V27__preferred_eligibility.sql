-- 우대 조건(fixabley/dearby-server#138, docs/api/activity.md "항목"): 자격을 필수와 우대로 나눈다. 지금의 eligibility는 필수 조건으로
-- 읽고 이름은 그대로 둔다. 우대 조건은 새 칸으로 더한다: activities와 activity_tracks에 null 허용 칸 하나씩. 기존 행은 바꾸지 않는다.
-- 제약 이름은 직접 적는다(저장소가 이름으로 가린다)

-- 활동의 우대 조건(자격 카드의 우대 줄, 보이는 순서). 규칙은 eligibility와 같다(20줄, 줄마다 100자).
-- null은 빈 목록으로 읽는다: V27 전의 행과 이전 서버(V26까지 아는 서버)가 만든 행이 null이다
alter table activities
    add column preferred_eligibility varchar(100)[];

-- 항목의 우대 조건 덮어쓰기. null이면 덮어쓰지 않는다(필수 조건 eligibility와 따로 덮어쓴다). 덮어쓴 목록은 비어 있지 않다
alter table activity_tracks
    add column preferred_eligibility varchar(100)[],
    add constraint activity_tracks_preferred_eligibility_check check (cardinality(preferred_eligibility) > 0);
