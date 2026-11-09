-- 2026-11-09 사용자 결정(fixabley/dearby-server#29): 조직은 id로만 가리킨다(API /v1/organizations/{id}, 웹 /organizations/{id}).
-- slug 칸을 지운다. 그 칸의 형식 check와 유일 키(organizations_slug_key)는 칸과 함께 지워진다. 예약어는 서버 코드에서 지웠다
alter table organizations drop column slug;

-- 소개(description)는 시안에 없는 칸이라 지운다(#29)
alter table organizations drop column description;
