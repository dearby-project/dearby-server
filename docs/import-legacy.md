# 옛 Dearby 가져오기(legacy)

옛 Dearby 운영 DB(`apps/dearby-api`, 2026-11-09 멈춤)에 모아 둔 조직 · 프로그램 · 활동을 이 서버로 옮기는 가져오기 출처다(fixabley/dearby-server#238). 한 번 쓰고 끝나는 작업이라 API가 아니고, [조직 가져오기](../README.md)와 같은 틀(`--dearby.import.source=legacy`)로 돈다.

가져오는 것: 조직, 프로그램(종류 · 태그 · 로고 · 커버 · 공식 사이트), 게시된 활동(모집 기간 · 활동 기간 · 일정 · 장소 · 자격 글 · 참여비 · 링크). 가져오지 않는 것: 사용자 · 프로필 · 명함 · 토큰 · 추천 신호 · 수집 기록 · 임베딩.

## 순서

```sh
# 1. 옛 DB(컨테이너)에서 입력을 뽑는다. 읽기만 한다. ~/dearby-import/legacy/legacy.json과 images/가 생긴다
python3 -I scripts/legacy_export.py <컨테이너> <DB 사용자> <DB 이름> [받을 폴더]

# 2. 미리 보기: 아무것도 쓰지 않고 결과 파일과 개수 한 줄을 남긴다
java -jar build/libs/app.jar --server.port=0 --dearby.import.source=legacy \
  --dearby.import.file=<폴더>/legacy.json --dearby.import.decisions-file=<폴더>/decisions.json \
  --dearby.import.report-file=<폴더>/report-preview.json

# 3. 적용: 같은 명령에 apply를 더한다. 결과 파일이 옛 id → 새 id 대응표다
…  --dearby.import.report-file=<폴더>/report-apply.json --dearby.import.apply=true
```

* 미리 보기와 적용은 같은 코드다. 트랜잭션 하나에서 모두 만들어 보고 미리 보기는 되돌린다. 적용은 미리 보기로 올릴 이미지를 알아내 저장소에 먼저 올리고(트랜잭션 밖) 같은 일을 다시 해 커밋한다. 중간에 실패하면 DB에는 아무것도 남지 않는다(올린 이미지는 같은 키라 다음 적용이 덮어쓴다).
* 다시 돌려도 겹치지 않는다. 조직은 이름으로 다시 맞고, 프로그램은 (조직, 이름), 활동은 (프로그램, 이름)이 이미 있으면 그대로 둔다. 만들기만 하므로 가져온 뒤 사람이 고친 값을 덮지 않는다. 바꿔 말해 입력이 바뀌어도 이미 만든 항목은 고쳐지지 않는다.
* 올릴 로고 · 커버가 있는 적용에는 파일 저장소 설정이 있어야 한다. 없으면 DB에 쓰기 전에 멈춘다.
* 로그는 개수 한 줄과 사람 확인(`REVIEW`) · 기준에 걸려 뺀 것(`EXCLUDED`)만 적는다. 전체는 결과 파일에 있다.

결과 파일의 줄마다 `outcome`은 `CREATED`(만듦, 미리 보기는 만들 것) · `EXISTING`(이미 있음, 조직은 기존 조직에 맞춤) · `EXCLUDED`(수집 기준에 걸려 뺌) · `REVIEW`(사람 확인) · `SKIPPED`(초안, 묶음 조직, 프로그램이 없는 조직, 위쪽이 빠진 항목)이고 `detail`이 까닭, `notes`가 옮기지 못한 칸이다.

## 결정 파일

규칙으로 정할 수 없는 판단은 코드가 아니라 `decisions.json`에 둔다. 모든 칸은 선택이다. 모르는 칸(오타)이 있으면 멈추고, `_`로 시작하는 칸(`_comment` · `_note`)은 메모로 보고 읽지 않는다.

```json
{
  "organizations": [
    {"legacyId": 11, "group": "CLUB"},
    {"legacyId": 70, "organizationId": "f727…"}
  ],
  "programs": [{"legacyId": 77, "review": "교내 활동인지 확인"}, {"legacyId": 9, "exclude": "국비지원 과정"}],
  "activities": [{"legacyId": 131, "include": true}],
  "noImages": {"organizations": [19], "programs": [10]},
  "publishEmptyPrograms": false
}
```

| 칸 | 뜻 |
| --- | --- |
| `organizations[].group` | 묶음일 뿐인 옛 조직("연합동아리" · "대한민국")이다. 만들지 않고, 그 아래에서 새로 만드는 조직의 종류(`CLUB` · `GOVERNMENT`)로만 쓴다 |
| `organizations[].organizationId` | 이 조직으로 맞춘다(사람 확인을 푼 결과). 새로 만들어야 하면 어드민에서 만든 뒤 그 id를 적는다 |
| `organizations[].kind` | 새로 만들 때의 종류. 옛 DB에는 종류가 없어 회사처럼 분명한 것만 적는다 |
| `organizations[].parentId` | 새로 만들 때 붙일 기존 상위 조직(옛 상위 대신). 센터를 대학 아래에, 산하기관을 부처 아래에 둘 때 쓴다 |
| `programs[]` · `activities[]`의 `exclude` | 수집 기준에 어긋나 빼는 까닭 |
| `programs[]` · `activities[]`의 `review` | 사람이 확인할 까닭(가져오지 않는다) |
| `activities[].include` | 게시하지 않은 초안이지만 가져온다 |
| `noImages` | 로고 · 커버를 가져오지 않는 옛 조직 · 프로그램 id(상표 지침상 쓰지 않는 마크) |
| `publishEmptyPrograms` | `false`(기본)면 가져올 활동이 없는 프로그램을 숨김으로 만든다 |

## 조직 맞추기

이 서버에는 공개 데이터로 넣은 조직이 이미 수만 개 있다. 옛 조직은 가져올 프로그램이 딸린 것만 다루고, 먼저 기존 조직에 맞춘다.

1. 결정 파일에 `organizationId`가 있으면 그 조직이다.
2. 이름을 NFC · 소문자 · 공백 없이 견준다. 후보는 확인된 조직(학교 안 단위인 단과대학 · 학과는 뺀다) 가운데
    * 같은 이름,
    * 두 쪽 모두 영문자와 `&`를 한글 낱자 이름으로 읽으면 같은 이름(공시 자료의 이름이 "케이티" · "LG씨엔에스" · "신세계I&C"다),
    * 끝의 "그룹"을 떼면 같은 이름(공정위 기업집단은 "현대자동차" · "포스코"다).
3. 묶음 아래의 옛 조직은 그 묶음의 종류와 같은 후보만 본다(동아리 "DF"를 회사 "디에프"에 붙이지 않는다). 이름은 같은데 종류가 다른 조직만 있으면 사람 확인이다.
4. 후보가 하나면 그 조직이다. 여럿이면 모두 한 상위 사슬 위에 있을 때만 맨 위 조직으로 맞춘다(기업집단 "카카오"와 그 아래 회사 "카카오": 옛 최상위 조직은 그룹을 뜻했다). 그 밖에는 사람 확인이다.
5. 후보가 없으면 만든다. 상위 조직은 결정 파일의 `parentId`, 없으면 옛 상위 조직을 같은 방법으로 찾거나 만든 것이다. 종류는 결정 파일의 `kind`, 없으면 묶음의 종류, 그것도 없으면 비운다(null). 조직 만들기 API와 같은 도메인 규칙(`Organization.create` · `moveUnder`)을 지난다.

* 지역(`region`)은 주소에서 읽는 칸인데 옛 조직에는 주소가 없어 새로 만든 조직은 지역이 없다.
* 맞춘 기존 조직은 이름 · 상위 조직 · 종류를 바꾸지 않는다. 로고가 비어 있을 때만 옛 로고를 넣고, 그때 색도 비어 있으면 옛 색을 넣는다.
* 맞춘 조직의 옛 상위 조직도 맞춰 본다(그룹 로고를 채워 하위 조직이 이어 쓰게). 못 맞추면 만들지 않는다.
* 사람 확인으로 간 조직의 하위 조직(새로 만들어야 하는 것) · 프로그램 · 활동은 함께 보류된다.
* 한계: 후보는 실행을 시작할 때 있던 조직이다. 입력 안에 맞추기 규칙으로 같은 이름이 되는 옛 조직이 둘이고 둘 다 새로 만들어지면 다음 실행에서 사람 확인이 된다(지금 입력에는 없다).
* 한계: "포스코홀딩스"와 "POSCO홀딩스", "우리금융그룹"과 "우리금융지주"처럼 규칙으로 못 잇는 이름은 새로 만들어진다. 미리 보기에서 `CREATED` 조직 줄을 보고 결정 파일에 `organizationId`를 적는다.
* 옛 id를 남길 자리는 만들지 않았다(조직 식별 번호에 출처를 더하면 공개 응답에 실린다). 대응은 적용 결과 파일에 남는다.
* 시드(`--dearby.import.source=seed`)의 연합동아리와 이름이 겹친다. 시드는 식별 번호로만 찾으므로 legacy 뒤에 시드를 돌리면 같은 동아리가 둘 생긴다. 시드를 돌릴 일이 있으면 legacy보다 먼저 돌린다(legacy가 이름으로 맞춘다).

## 프로그램

| 옛 칸 | 새 칸 | 규칙 |
| --- | --- | --- |
| `programs.organization_id` | `organizationId` | 위 "조직 맞추기" |
| `name` | `name` | 그대로. 그 조직에 같은 이름이 있으면 그대로 둔다 |
| `category` | `kind` | 이름이 같은 열 가지. 비었으면 `OTHER` |
| `program_tags` → `tags.name` | `tagIds` | 이름으로 태그 사전에서 찾고 없으면 만든다. 붙인 순서 그대로, 10개까지. 가져오려는 프로그램이 쓰는 태그만 만든다(프로그램이 규칙에 걸려 사람 확인으로 가도 그 태그는 남는다) |
| `program_collection_settings.official_url` | `websiteUrl` | https이고 500자 안일 때. `http://`와 `{yy}` 같은 수집용 틀이 든 값은 옮기지 않는다 |
| `program_logos.data` | `logo` | 파일을 저장소에 올리고 그 공개 주소와 파일에서 읽은 크기를 넣는다 |
| `program_logos.brand_color` | `brandColor` | 그대로 |
| `program_covers.data` | `cover` | `enabled`가 참일 때만. 로고와 같은 방식 |
| 없음 | `description` | 옛 프로그램에는 설명이 없다(null) |
| 없음 | `visibility` · `hiddenAt` | `PUBLIC`. 가져올 활동이 없으면 숨김으로 만든다(`publishEmptyPrograms`가 참이면 숨기지 않는다) |

* 옛 태그는 분야(FIELD)와 성격(TRAIT: 창업 · 프로젝트 · 멘토링 · 네트워킹 · 장학·지원금) 두 종류였다. 새 태그 사전에는 범주가 없어 모두 같은 태그가 되고 지금은 모두 분야 목록에 나온다([지역 · 분야 API](api/region-field.md)).
* 숨김으로 만든 프로그램은 나중에 초안을 `include`로 올려 다시 돌려도 숨김 그대로다(만들기만 한다). 어드민에서 숨김을 푼다.
* 이미지 키는 `public/{program-logos · program-covers · organization-logos}/{옛 id로 만든 UUID}.{확장자}`라 올린 파일과 같은 자리이고 다시 올려도 같은 키다.

## 활동

게시된(`publication_status = PUBLISHED`) 활동만 가져온다. 초안(`DRAFT`)은 수집기가 넣고 운영자가 보지 않은 것이라(같은 회차가 여러 번 들어 있다) 결정 파일의 `include`로 올린 것만 가져온다. 새 모델에는 활동 초안이 없어 가져오면 바로 공개된다.

| 옛 칸 | 새 칸 | 규칙 |
| --- | --- | --- |
| `name` | `name` | 그대로. 그 프로그램에 같은 이름이 있으면 그대로 둔다 |
| 일정 `slot = APPLICATION` | `recruitment` | 아래 "날짜" |
| 일정 `slot = ACTIVITY` | `period` | 아래 "날짜". 이 일정의 반복 규칙과 글자 날짜는 둘 자리가 없다 |
| ACTIVITY 일정의 `address_line1` · `address_line2` · `lat` · `lng` | `place.name` · `place.address` · 좌표 | 구조화한 주소가 있으면 이것을 쓴다. `place.short`는 주소의 앞 두 낱말("서울 강남구") |
| `location` | `place.name` | 구조화한 주소가 없을 때만. "온라인"이면 `place.short`도 "온라인" |
| `cost` | `fee` | 50자 안일 때 |
| `official_url` | `officialUrl` | https이고 500자 안일 때 |
| `application_url` | `applyUrl` | 위와 같다 |
| `audience` | `eligibility` · `preferredEligibility` | 아래 "자격 글" |
| 일정 `slot` 없음 | `schedules` | 아래 "일정" |
| 없음 | `joinMode` | `EXTERNAL` |
| 없음 | `benefits` · `trackGroups` · `statusOptions` | 비운다 |

`place.regionCode`는 도메인이 주소 → 짧은 꼴 → 이름의 첫 낱말에서 읽는다(지오코딩은 부르지 않는다).

### 날짜

* 하루 종일(`ALL_DAY`): `start_date`부터 `end_date_exclusive` 전날까지, 시각 없음.
* 시각 있음(`TIMED`): 한국 시각의 날짜와 분 단위 시각.
* 옛 DB는 날짜만 아는 시작을 00:00으로, 끝을 23:59로 넣었다. 그래서 00:00은 시각을 모르는 것으로 옮긴다. 모집 기간 · 활동 기간의 끝 23:59는 그대로 둔다(새 모델도 마감 시각으로 쓴다). 일정은 00:00부터 23:59(또는 00:00)까지면 시각 없는 날짜 범위로 옮기고, 같은 날이면 하루짜리로 둔다.
* 끝이 시작보다 앞서면 끝을 뺀다.

### 일정

| 옛 칸 | 새 칸 | 규칙 |
| --- | --- | --- |
| `phase` | `phase` | 비었으면 `kind`가 `EVENT`일 때 `ACTIVITY`, 그 밖(`DEADLINE` · `ANNOUNCEMENT` · `INTERVIEW`)은 `SELECTION` |
| `title` | `title` | 탭 · 줄바꿈은 빈칸으로 |
| 날짜 칸 | `from` · `to` | 위 "날짜". 끝만 아는 마감은 그때를 `from`으로 둔다 |
| `date_label` | `dateLabel` | 날짜가 없을 때만(30자 안) |
| 없음 | `place` · `onlineUrl` | 비운다(옛 세부 일정에는 주소와 온라인 링크가 0건이었다) |
| `recurrence` | `repeat` | `FREQ=WEEKLY;BYDAY=…;UNTIL=…` 꼴이고 활동 일정이며 시작 날짜가 규칙에 맞을 때. 그 밖은 옮기지 않는다 |
| `sequence` | 순서 | 그 순서대로 |

* 운영자가 지운 일정(`curated_deleted`)은 가져오지 않는다.
* 규칙에 맞지 않는 일정(제목 100자 넘음 등)은 그 일정만 빼고 `notes`에 적는다. 50개를 넘으면 앞의 50개만 옮긴다.
* 상태 선택지는 달지 않는다(옛 DB에 0건이다). 선발 결과 묻기를 쓰려면 운영자가 발표 일정에 단다.
* 옛 일정의 `status`는 모두 `CONFIRMED`였다(뽑지 않는다).

### 자격 글

`audience`는 자유 글이다. 문장으로 나누고("2027. 2월"의 점은 문장 끝으로 보지 않는다) "우대:"로 시작하는 문장과 그 뒤 문장은 우대 조건으로, 문장 안에서는 괄호 밖 쉼표로 나눈다. "…하며, …" · "…하고, …"처럼 이어지는 말은 나누지 않는다. 한 줄이 100자를 넘거나 20줄을 넘으면 억지로 자르지 않고 옮기지 않는다(`notes`). 쉼표로 늘어놓은 낱말("개발자, 엔지니어 및 학생")도 줄로 나뉜다.

## 옮기지 않는 칸

새 모델에 자리가 없어 옮기지 않는다. 입력 파일(`legacy.json`)에는 대부분 그대로 남아 있다.

| 옛 칸 | 까닭 |
| --- | --- |
| 활동 `description` · `hook` · `highlights` | 활동에 설명 칸이 없다. 훅은 회차마다 자동으로 만든 문구라 프로그램 설명으로 옮기지 않았다 |
| 활동 `participation_type`(참가등록 · 선발) | `joinMode`는 신청하는 곳(바깥 · 앱)이라 뜻이 다르다 |
| 활동 `category` | 종류는 프로그램에만 있다 |
| 활동 `eligibility` · `qualification`(jsonb), `activity_eligibility_terms` | 구조화한 자격 조건을 둘 자리가 아직 없다 |
| `activity_tags`(연관도) | 태그는 프로그램에만 붙는다 |
| 일정 `kind`, 시간표(`schedule_sessions` · `schedule_tracks`) | 일정 종류와 시간표가 없다 |
| 조직 · 프로그램 · 활동의 영어 이름과 설명 | 영어 칸이 없다 |
| 조직 주소 · 좌표 | 옛 조직에 값이 없었다 |
| `programs.period_from` · `period_to` | 값이 없었다 |
| 수집 설정 · 신선도 · 출처 메모(`freshness` · `valid_until` · `source_note` · `official_source`) | 수집기가 없다 |
| 게시하지 않은 초안 | 위 "활동" |

## 확인

2026-11-13 운영 백업을 복원한 로컬 DB에서 미리 보기 → 적용 → 다시 적용을 돌리고, 서버를 띄워 프로그램 목록 · 프로그램 화면 · 모집 상태별 활동 목록 · 활동 상세 · 조직의 프로그램 · `/v1/regions` · `/v1/fields`를 HTTP로 보았다. 결과와 숫자는 PR 본문에 있다. 자동 테스트는 두지 않았다.
