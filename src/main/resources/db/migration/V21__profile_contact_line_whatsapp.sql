-- 프로필 연락처에 LINE과 WhatsApp을 더한다(fixabley/dearby-server#89). 항목·규칙은 docs/api/profile.md "연락처"
-- 종류마다 하나라 여섯까지다. LINE(LINE ID)과 WhatsApp(국제 형식 전화번호의 숫자만)은 사용자가 넣고 value에 둔다.
-- 기본 키 (user_id, type)과 DISCORD 전용 check는 V12 그대로다. 종류마다의 형식은 서버(ContactType)가 본다.
-- 제약 이름(profile_contacts_type_check)은 V12의 type 칸 인라인 check가 Postgres에서 받는 이름이다(코드 생성 DB에서 확인했다).
alter table profile_contacts
    drop constraint profile_contacts_type_check,
    add constraint profile_contacts_type_check
        check (type in ('EMAIL', 'PHONE', 'INSTAGRAM', 'DISCORD', 'LINE', 'WHATSAPP'));
