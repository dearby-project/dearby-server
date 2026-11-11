-- 활동의 참여 방식 · 정원 · 최소 인원 · 닫기(fixabley/dearby-server#117 1단계, docs/api/activity.md "참여 방식", "닫기").
-- activities에 칸만 더하고 기존 행의 값은 바꾸지 않는다(join_mode의 기본값 EXTERNAL이 지금까지의 뜻: 바깥 신청 링크로 지원).
-- 제약 이름은 직접 적는다
alter table activities
    -- EXTERNAL: 바깥 신청 링크(apply_url), INSTANT: 앱에서 바로 참여, APPROVAL: 앱에서 신청하고 개설자가 승인
    add column join_mode        varchar(20) not null default 'EXTERNAL',
    -- 정원과 최소 인원은 앱 참여(INSTANT · APPROVAL)에만. 없으면 제한 없음
    add column capacity         integer,
    add column min_participants integer,
    -- 개설자가 모집을 닫은 시각. 닫으면 모집 기간과 관계없이 모집 상태가 CLOSED다(다시 열면 null)
    add column closed_at        timestamp with time zone,
    add constraint activities_join_mode_check check (join_mode in ('EXTERNAL', 'INSTANT', 'APPROVAL')),
    add constraint activities_capacity_check check (
        (join_mode <> 'EXTERNAL' or (capacity is null and min_participants is null))
            and (capacity is null or capacity between 1 and 10000)
            and (min_participants is null or (min_participants >= 1 and (capacity is null or min_participants <= capacity)))
        );
