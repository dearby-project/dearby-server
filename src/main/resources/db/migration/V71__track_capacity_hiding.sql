-- 트랙별 정원과 다른 트랙의 일정 가리기(dearby-contracts 02 "참가자의 트랙을 정하는 방식" · "일정과 시간표 항목의 대상",
-- docs/api/activity.md "트랙 설정"). 칸을 더하기만 하고 기존 행은 바꾸지 않는다(정원 없음, 가리지 않음).
-- 정원은 "지원할 때 고름"(APPLY) 구분의 항목에만 두는 것은 도메인이 본다(표가 다르다)
alter table activity_tracks
    add column capacity integer,
    add constraint activity_tracks_capacity_check check (capacity is null or capacity between 1 and 10000);

-- 가리기는 참가자가 트랙에 속하는 구분(APPLY · ASSIGN)에만 있다(골라 담기 PICK에는 없다)
alter table activity_track_groups
    add column hide_other_tracks boolean not null default false,
    add constraint activity_track_groups_hide_check check (not hide_other_tracks or mode <> 'PICK');
