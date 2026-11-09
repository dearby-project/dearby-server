-- 프로필 정리(2026-11-09 사용자 결정). 항목·규칙은 docs/api/profile.md

-- 옛 핸들 30일 기록을 없앤다("handle_history 필요 없어"): 핸들을 바꾸면 옛 핸들은 바로 풀리고 옛 핸들로 찾으면 없는 프로필이다.
-- 탈퇴한 계정의 핸들을 막는 일은 soft delete(#22)에서 지운 프로필 행이 핸들을 쥐는 방식으로 한다
drop table handle_history;

-- 소개 링크 하나(bio_link)를 없애고("bio link는 없어도 괜찮을 것 같아") 링크 여러 개(profile_links)를 둔다.
-- 개인 사이트·블로그처럼 소셜 링크 종류에 없는 주소다. 고치기는 통째 저장이라 profile_social_links처럼 지우고 다시 넣고 순서(position)가 키다.
-- 길이는 서버 규칙(ProfileFields)과 같다: url 500, title 30. 개수(5개까지)는 서버가 본다
alter table profiles drop column bio_link;

create table profile_links
(
    user_id  uuid         not null references profiles (user_id) on delete cascade,
    position integer      not null,
    url      varchar(500) not null,
    title    varchar(30),
    primary key (user_id, position)
);
