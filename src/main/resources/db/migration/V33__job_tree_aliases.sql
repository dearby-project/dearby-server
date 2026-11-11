-- 직무 분류 보강(fixabley/dearby-server#173, docs/api/job-category.md): 노드 32개에 새 노드 46개를 더해 78개로 늘리고(새 그룹
-- 엔지니어링 · 설계 포함) 이름 바꿈 4개(PM → 프로덕트 매니저, PO → 프로덕트 오너, 그로스 마케팅 → 퍼포먼스 · 그로스 마케팅,
-- 모션 → 모션 · 영상)를 반영하며 검색용 별칭 칸을 더한다. 지우기 · 옮기기는 없다(기존 노드의 id 유지).
--
-- 별칭(aliases): 고르기 화면이 받은 나무 안에서 이름과 함께 거를 검색 전용 글 목록이다. 노드마다 한국어 · 영어가 섞인 한 목록이고
-- (서버 / Flutter처럼 클라이언트가 이름 · 별칭 모두와 비교하므로 언어를 가르지 않는다), 다른 노드와 겹쳐도 된다(XR). 영어가 없을
-- 때 키가 비는 name과 달리 빈 목록이 기본이라 text[] not null default '{}'다(옛 서버로 되돌려도 insert가 깨지지 않는다).
-- 개수 · 길이 · 형식은 서버가 본다.
alter table job_categories
    add column aliases text[] not null default '{}';

-- 노드는 V28의 이름(부모 아래 한국어 이름, 대소문자 무시)으로 찾는다. 운영자가 API로 이름 · 순서를 고쳤을 수 있어서다.
--  * 있으면 별칭만 채운다(position은 운영자가 고쳤을 수 있어 건드리지 않는다).
--  * 이름 바꿈 노드는 새 이름이 없고 옛 이름이 있을 때만 이름(ko · en)을 바꾼다. 새 이름이 이미 있으면(운영자가 먼저 고침) 그것을 쓰고
--    옛 이름 노드는 그대로 둔다(같은 부모 아래 같은 이름이 둘이 되어 유일 색인에 걸리지 않게).
--  * 없으면 확정안의 position으로 새로 넣는다(같은 부모 · 같은 이름이 이미 있는 경우는 위에서 찾은 것으로 처리되므로 다시 돌려도 안전하다).
-- 값의 열: seq(처리 순서, 부모가 자식보다 앞), level(0 직군 · 1 직무 · 2 그 아래), 한국어 · 영어 이름, 형제 사이 순서,
-- 옛 한국어 · 영어 이름(이름 바꿈만), 별칭
do
$$
    declare
        r         record;
        v_parent  uuid;
        v_found   uuid;
        stack     uuid[] := '{}'; -- stack[level + 1]은 level 단계에서 마지막으로 처리한 노드
    begin
        for r in select *
                 from (values
                 (0, 0, '개발', 'Development', 0, null, null, '{}'::text[]),
                 (1, 1, '프론트엔드', 'Frontend', 0, null, null, '{}'::text[]),
                 (2, 2, '웹 퍼블리싱', 'Web Publishing', 0, null, null, array['퍼블리셔']::text[]),
                 (3, 1, '백엔드', 'Backend', 1, null, null, array['서버', '블록체인']::text[]),
                 (4, 1, '풀스택', 'Full Stack', 2, null, null, '{}'::text[]),
                 (5, 1, 'iOS', 'iOS', 3, null, null, '{}'::text[]),
                 (6, 1, 'Android', 'Android', 4, null, null, '{}'::text[]),
                 (7, 1, '크로스플랫폼 앱', 'Cross Platform App', 5, null, null, array['Flutter', 'React Native']::text[]),
                 (8, 1, '게임', 'Game', 6, null, null, array['게임 클라이언트', '게임 서버', 'Unity', 'Unreal', 'XR']::text[]),
                 (9, 1, '임베디드 · 하드웨어', 'Embedded · Hardware', 7, null, null, array['펌웨어', 'RTOS', '임베디드 리눅스']::text[]),
                 (10, 1, 'DevOps · 인프라', 'DevOps · Infrastructure', 8, null, null, array['플랫폼 엔지니어']::text[]),
                 (11, 2, 'SRE', 'Site Reliability Engineering', 0, null, null, '{}'::text[]),
                 (12, 2, '클라우드', 'Cloud', 1, null, null, '{}'::text[]),
                 (13, 2, '시스템 · 네트워크', 'Systems · Network', 2, null, null, '{}'::text[]),
                 (14, 2, 'DBA', 'Database Administration', 3, null, null, '{}'::text[]),
                 (15, 1, '보안', 'Security', 9, null, null, '{}'::text[]),
                 (16, 2, '모의해킹 · 취약점 진단', 'Offensive Security', 0, null, null, '{}'::text[]),
                 (17, 2, '보안 관제 · 침해 대응', 'Security Operations', 1, null, null, '{}'::text[]),
                 (18, 2, '보안 컨설팅', 'Security Consulting', 2, null, null, '{}'::text[]),
                 (19, 1, 'QA', 'QA', 10, null, null, array['테스트', 'SQA']::text[]),
                 (20, 1, '응용 SW · SI', 'Application Software · SI', 11, null, null, array['소프트웨어 개발', '솔루션 개발', '데스크톱', 'ERP']::text[]),
                 (21, 1, '솔루션 엔지니어', 'Solutions Engineer', 12, null, null, '{}'::text[]),
                 (22, 2, '솔루션즈 아키텍트', 'Solutions Architect', 0, null, null, '{}'::text[]),
                 (23, 2, 'FDE', 'Forward Deployed Engineer', 1, null, null, '{}'::text[]),
                 (24, 1, 'DevRel', 'Developer Relations', 13, null, null, array['Developer Advocate']::text[]),
                 (25, 0, '데이터 · AI', 'Data · AI', 1, null, null, '{}'::text[]),
                 (26, 1, '데이터 분석', 'Data Analysis', 0, null, null, array['데이터 분석가', '프로덕트 분석']::text[]),
                 (27, 2, 'BI', 'Business Intelligence', 0, null, null, '{}'::text[]),
                 (28, 1, '데이터 엔지니어', 'Data Engineer', 1, null, null, array['빅데이터', '데이터 플랫폼']::text[]),
                 (29, 2, '애널리틱스 엔지니어', 'Analytics Engineer', 0, null, null, '{}'::text[]),
                 (30, 1, '데이터 사이언티스트', 'Data Scientist', 2, null, null, '{}'::text[]),
                 (31, 1, 'ML 엔지니어', 'ML Engineer', 3, null, null, '{}'::text[]),
                 (32, 2, 'MLOps', 'MLOps', 0, null, null, '{}'::text[]),
                 (33, 1, 'AI 리서처', 'AI Researcher', 4, null, null, array['AI 연구원', '리서치 엔지니어']::text[]),
                 (34, 1, 'AI 엔지니어', 'AI Engineer', 5, null, null, array['LLM', 'AI 에이전트', 'RAG', 'AI 서비스 개발', '프롬프트 엔지니어']::text[]),
                 (35, 0, '기획 · PM', 'Planning · PM', 2, null, null, '{}'::text[]),
                 (36, 1, '프로덕트 매니저', 'Product Manager', 0, 'PM', 'PM', array['PM']::text[]),
                 (37, 1, '프로덕트 오너', 'Product Owner', 1, 'PO', 'PO', array['PO']::text[]),
                 (38, 1, '서비스 기획', 'Service Planning', 2, null, null, array['웹 기획', '앱 기획']::text[]),
                 (39, 1, '사업 기획', 'Business Planning', 3, null, null, array['경영 기획', '전략 기획']::text[]),
                 (40, 1, '프로젝트 매니저', 'Project Manager', 4, null, null, array['PL', 'PMO', '개발 PM', 'IT PM']::text[]),
                 (41, 1, 'AI 기획 · PM', 'AI Product Manager', 5, null, null, '{}'::text[]),
                 (42, 1, '게임 기획', 'Game Design', 6, null, null, array['레벨 디자인', '시스템 기획']::text[]),
                 (43, 0, '디자인', 'Design', 3, null, null, '{}'::text[]),
                 (44, 1, '프로덕트 디자인', 'Product Design', 0, null, null, array['UI · UX 디자인', '앱 디자인', '디자인 시스템', '디자인 엔지니어']::text[]),
                 (45, 1, 'UX 리서치', 'UX Research', 1, null, null, '{}'::text[]),
                 (46, 1, '그래픽 · 브랜드', 'Graphic · Brand', 2, null, null, array['시각 디자인', 'BX', '편집']::text[]),
                 (47, 1, '모션 · 영상', 'Motion · Video', 3, '모션', 'Motion', array['영상 편집', '모션 그래픽']::text[]),
                 (48, 1, '웹 디자인', 'Web Design', 4, null, null, array['상세페이지', '배너']::text[]),
                 (49, 1, '3D 디자인', '3D Design', 5, null, null, array['XR', '게임 아트']::text[]),
                 (50, 1, '일러스트 · 캐릭터', 'Illustration · Character', 6, null, null, array['원화']::text[]),
                 (51, 1, '제품 · 산업 디자인', 'Industrial Design', 7, null, null, '{}'::text[]),
                 (52, 0, '마케팅 · 비즈니스', 'Marketing · Business', 4, null, null, '{}'::text[]),
                 (53, 1, '퍼포먼스 · 그로스 마케팅', 'Performance · Growth Marketing', 0, '그로스 마케팅', 'Growth Marketing', array['퍼포먼스', '그로스 해킹']::text[]),
                 (54, 1, '콘텐츠 마케팅', 'Content Marketing', 1, null, null, array['SNS', '바이럴']::text[]),
                 (55, 1, '영업 · 사업 개발', 'Sales · BizDev', 2, null, null, '{}'::text[]),
                 (56, 2, '기술 영업', 'Sales Engineering', 0, null, null, array['IT 영업', '프리세일즈']::text[]),
                 (57, 2, '사업 개발 · 제휴', 'BD · Partnerships', 1, null, null, '{}'::text[]),
                 (58, 2, '고객 성공', 'Customer Success', 2, null, null, '{}'::text[]),
                 (59, 1, '브랜드 마케팅', 'Brand Marketing', 3, null, null, '{}'::text[]),
                 (60, 1, 'CRM 마케팅', 'CRM Marketing', 4, null, null, '{}'::text[]),
                 (61, 1, '프로덕트 마케팅', 'Product Marketing', 5, null, null, array['PMM']::text[]),
                 (62, 1, '홍보 · PR', 'PR · Communications', 6, null, null, '{}'::text[]),
                 (63, 1, '광고 기획 · AE', 'Account Executive', 7, null, null, array['광고 대행사', '캠페인 기획']::text[]),
                 (64, 0, '엔지니어링 · 설계', 'Engineering', 5, null, null, '{}'::text[]),
                 (65, 1, '로봇', 'Robotics', 0, null, null, array['로봇 SW', '로봇 제어', 'ROS', 'Physical AI', '휴머노이드']::text[]),
                 (66, 1, '자율주행 · 모빌리티', 'Autonomous Driving · Mobility', 1, null, null, array['인지', '측위', '차량 제어', 'ADAS']::text[]),
                 (67, 1, '반도체', 'Semiconductor', 2, null, null, '{}'::text[]),
                 (68, 2, '반도체 설계', 'Semiconductor Design', 0, null, null, array['회로 설계', '소자']::text[]),
                 (69, 2, '반도체 공정', 'Semiconductor Process', 1, null, null, '{}'::text[]),
                 (70, 2, '반도체 설비 · 장비', 'Semiconductor Equipment', 2, null, null, '{}'::text[]),
                 (71, 2, '반도체 평가 · 패키지', 'Test · Packaging', 3, null, null, '{}'::text[]),
                 (72, 1, '전기 · 전자 · 회로', 'Electrical · Electronics', 3, null, null, array['하드웨어 엔지니어', 'PCB', '아날로그 회로', 'FPGA']::text[]),
                 (73, 1, '기계 · 메카트로닉스', 'Mechanical · Mechatronics', 4, null, null, array['기구 설계', 'CAD']::text[]),
                 (74, 1, '제어 · 자동화', 'Controls · Automation', 5, null, null, array['PLC', '공장 자동화']::text[]),
                 (75, 1, '통신 · RF', 'Telecommunications · RF', 6, null, null, array['무선', '안테나']::text[]),
                 (76, 1, '항공우주 · 드론', 'Aerospace · Drone', 7, null, null, array['비행 제어', '위성', 'UAM']::text[]),
                 (77, 1, '바이오 · 의료기기', 'Biomedical · Medical Device', 8, null, null, '{}'::text[])
                      ) as t(seq, level, ko, en, position, old_ko, old_en, aliases)
                 order by seq
            loop
                v_parent := case when r.level = 0 then null else stack[r.level] end;

                select id
                into v_found
                from job_categories c
                where c.parent_id is not distinct from v_parent
                  and lower(c.name ->> 'ko') = lower(r.ko);

                if v_found is null and r.old_ko is not null then
                    select id
                    into v_found
                    from job_categories c
                    where c.parent_id is not distinct from v_parent
                      and lower(c.name ->> 'ko') = lower(r.old_ko);
                    if v_found is not null then
                        update job_categories
                        set name = jsonb_build_object('ko', r.ko, 'en', r.en)
                        where id = v_found;
                    end if;
                end if;

                if v_found is null then
                    v_found := gen_random_uuid();
                    insert into job_categories (id, parent_id, name, position, created_at, aliases)
                    values (v_found, v_parent, jsonb_build_object('ko', r.ko, 'en', r.en), r.position, now(), r.aliases);
                else
                    update job_categories set aliases = r.aliases where id = v_found;
                end if;

                stack[r.level + 1] := v_found;
            end loop;
    end
$$;
