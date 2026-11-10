-- 파일 업로드 2단계(fixabley/dearby-server#130, docs/api/uploads.md "붙이기"): 붙인 업로드 기록과 프로필 사진 칸.
-- 새 표 하나와 profiles의 칸 하나만 더한다. 기존 행은 바꾸지 않는다(기존 프로필은 사진이 없다)

-- 붙인 업로드 id. 한 업로드 id는 한 번만 붙는다: 임시 파일이 다시 생기는 경우(올릴 주소가 살아 있는 동안 같은 사용자가 다시 올림,
-- 임시 파일 지우기 실패)와 같은 id를 두 요청이 동시에 붙이는 경우를 기본 키가 막는다. 주인·용도는 저장소의 임시 키로 가리므로
-- 사용자 id는 두지 않는다(개인정보가 아니다). 행은 지우지 않는다
create table attached_uploads
(
    upload_id   uuid                     not null,
    attached_at timestamp with time zone not null,
    constraint attached_uploads_pkey primary key (upload_id)
);

-- 프로필 사진: 공개 키(public/profile-images/{업로드 id}.{확장자}). 주소가 아니라 키를 두고 응답에서 공개 주소(STORAGE_PUBLIC_BASE_URL)와
-- 합친다. 공개 주소를 CDN으로 바꿔도 기존 행이 따라간다. 사진이 없으면 null
alter table profiles
    add column image_key varchar(200);
