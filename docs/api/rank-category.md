# 직급 분류 API

2026-11-12 사용자 결정(fixabley/dearby-server#225): 정부기관 가져오기에 장관 · 차관 · 수석비서관 · 교육감 같은 직위 행이 조직으로 들어가 있었다. "직위는 조직이 아니다", "직무 말고 직급 탭을 추가해줘". 그래서 [직무 분류](job-category.md)와 나란한 별도 분류 "직급"을 둔다. 직위 행을 조직에서 빼는 일은 #216이 한다.

- 장관 · 교육감은 엄밀히는 직위(맡은 자리)지만 사용자가 "직급"이라 불렀으므로 이 분류의 이름은 직급이다. 직위와 직급을 다시 가르지 않는다. #216 쪽 후보 파일 이름(`positions.tsv`)의 position은 직위라는 뜻이고 이 분류의 칸 이름과는 상관없다.
- 다른 도메인을 참조하지 않는다(`domain/rank`, `application/rank`, adaptor의 저장소 `JooqRankCategoryRepository` · 컨트롤러 `adaptor/web/v1/rankcategories`). 직무 분류와도 서로 모른다. profile이 한 방향으로 부른다(현직업의 직급, #227).
- 공통 규칙(경로 `/v1`, JSON camelCase, 오류 본문 ProblemDetail과 `code`, 관리자 지정)은 [조직 API](organization.md) "공통"과 같다.
- 2026-11-12 사용자 결정(#227, "제안 좋아 그렇게 해줘. 영어도 있으면 넣어줘"): 프로필 현직업마다 직급 분류 하나(어느 깊이든, 비울 수 있음)를 고른다([프로필 API](profile.md) "직업"). 고른 사람이 있는 분류는 지울 수 없다(409 `RANK_CATEGORY_IN_USE`, 아래 "지우기"). 처음 값에 영어 이름과 회사 갈래를 더했다(아래 "저장").

## 이름

영어 이름은 rank category다(경로 `/v1/rank-categories`, 표 `rank_categories`, 패키지 `rank`, 클래스 `RankCategory`).

- rank: 직급은 조직 안의 계급 · 서열(사원 › 대리 › 과장, 차관 › 장관)이라 rank가 뜻에 가장 맞다.
- 피한 것: `position`(형제 순서 칸 이름과 겹치고 직위라는 뜻), `grade`(학년 · 성적과 헷갈림), `title`(프로그램 · 활동의 제목 칸과 겹침), `level`(경력 수준과 헷갈림).
- category: 직급만이 아니라 갈래 노드(정부기관)까지 담는 분류의 노드라서 직무 분류(job category)와 짝을 맞춘다.

## 구조

직무 분류와 같은 계층 나무 하나다. 깊이는 막지 않고 순환만 막는다.

- 맨 위 단계는 조직 종류 갈래(정부기관 · 회사 · 학교 · 동아리)로 두기를 권한다. 같은 직급 이름이 갈래마다 따로 있을 수 있고(같은 부모 아래만 이름이 하나, 예: 정부기관 › 차장과 회사 › 차장), 고르기 화면이 고른 조직의 종류로 갈래를 먼저 펼칠 수 있게 하려는 것이다.
- 서버는 갈래를 이름뿐인 노드로 다룬다. 조직의 `kind`와 잇는 칸은 없다(다른 도메인 참조 금지). 현직업은 조직 종류와 상관없이 어느 갈래의 어느 노드든 고를 수 있고(갈래 노드 자체도), 서버는 고른 조직과 갈래가 맞는지 보지 않는다. 맞춰 보이는 일은 고르기 화면이 한다.
- 지금 갈래는 정부기관과 회사 둘이다(V41 · V42). 학교 · 동아리 갈래는 아직 없다.
- 형제 순서 `position`은 운영자가 정한다. 처음 값은 자주 나오는 순이다(아래 "저장"). 정부기관 직급은 기관마다 체계가 달라(장관 · 시장 · 교육감) 서열 하나로 줄 세우기 어렵다. 같은 `position`끼리는 한국어 이름 순으로 떨어지니 형제마다 다른 값을 준다.

## 이름의 언어 · 별칭

직무 분류와 같다([직무 분류 API](job-category.md) "이름의 언어" · "별칭과 검색").

- 저장하는 이름은 `{"ko": "장관", "en": "Minister"}`이고 한국어는 필수, 영어는 선택이다. 응답의 `name`은 요청의 `Accept-Language`로 고른 글 하나다(지원하는 언어 `ko` · `en`을 q값 순으로 고르고 `ko-KR`은 `ko`로 맞춘다. 고른 언어의 글이 없거나 헤더가 없거나 지원하지 않는 언어 · 틀린 형식이면 영어, 영어도 없으면 한국어). 예: `ko-KR,ko;q=0.9,en;q=0.8` → 한국어, `ja,en;q=0.8` → 영어, 헤더 없음 → 영어(없으면 한국어). 헤더 때문에 오류가 나지는 않는다.
- 분류 자체(나무의 노드, 만들기 · 고치기 응답)에는 모든 언어의 글 `names: {ko, en}`(영어가 없으면 `en`은 null)과 별칭 `aliases`도 싣는다. 조상 사슬(`ancestors`)에는 싣지 않는다.
- 검색은 웹 · 어드민 · 앱이 받은 나무 안에서 이름과 별칭으로 거른다. 서버 검색 API는 없다.

## 항목

| 칸 | 뜻 | 규칙 |
| --- | --- | --- |
| `id` | 분류 id(UUID) | 서버가 정한다 |
| `parentId` | 부모 분류 | 선택. null이면 맨 위 단계. 없는 분류면 400, 자기 자신이나 그 아래 분류면 400(순환) |
| `name` | 이름 | 필수. 요청은 `{ko, en?}`이고 응답은 고른 글 하나다. `en`은 빼거나 null이나 빈 글(공백만 포함)이면 영어 없음. 언어마다 앞뒤 공백을 지우고 30자까지, 한 줄이고 한글은 조합형(NFC)으로 맞춘다. 모르는 언어 키는 버린다. 같은 부모 아래(맨 위 단계끼리 포함)에서는 한국어 이름이 하나만(대소문자 무시, 409 `RANK_CATEGORY_NAME_TAKEN`). 영어 이름은 겹쳐도 된다 |
| `position` | 형제 사이의 순서 | 필수. 0 이상. 작은 것이 앞이고 같으면 한국어 이름 순 |
| `aliases` | 검색용 별칭 | 선택. 글 목록, 하나는 이름과 같은 규칙에 20개까지(넘으면 400, 칸 이름 `aliases`). 빈 글은 버리고 대소문자 무시 중복은 앞의 것만 남긴다. 노드 사이에 겹쳐도 된다. 빼거나 null이면 만들기는 빈 목록, 고치기는 있던 별칭 그대로이고 `[]`이면 비운다 |

## 엔드포인트

| 메서드 · 경로 | 인가 | 요청 | 성공 응답 |
| --- | --- | --- | --- |
| GET /v1/rank-categories | 없음 | 없음 | 200 나무 `{items: [노드]}` |
| POST /v1/rank-categories | ADMIN | `{parentId?, name: {ko, en?}, position, aliases?}` | 201 분류 |
| PUT /v1/rank-categories/{id} | ADMIN | `{parentId?, name: {ko, en?}, position, aliases?}`(전체 바꾸기, 별칭은 빼면 유지) | 200 분류 |
| DELETE /v1/rank-categories/{id} | ADMIN | 없음 | 204 |

조회와 쓰기 모두 `Accept-Language`로 응답의 `name`을 고른다.

### 나무: GET /v1/rank-categories

```json
{"items": [{"id": "3a0e…", "name": "정부기관", "names": {"ko": "정부기관", "en": "Government"}, "position": 0, "aliases": [], "children": [{"id": "9b17…", "name": "장관", "names": {"ko": "장관", "en": "Minister"}, "position": 0, "aliases": [], "children": []}]}]}
```

- `Accept-Language: ko`일 때의 예다. 영어가 없는 노드는 `names.en`이 null이고 어느 언어로 물어도 `name`이 한국어다. 맨 위 단계부터 아래 분류를 `children`에 담아 한 번에 준다. 노드에는 `parentId`가 없고 부모는 중첩으로 안다. 형제는 `position` 순, 같으면 한국어 이름 순이다(응답 언어와 상관없다).
- 운영자가 관리하는 짧은 목록이라 쪽 나누기와 `totalCount`가 없다. 처음 값은 정부기관 갈래와 그 아래 35개, 회사 갈래와 그 아래 17개다(아래 "저장").

### 분류(만들기 · 고치기 응답)

```json
{"id": "9b17…", "parentId": "3a0e…", "name": "Minister", "names": {"ko": "장관", "en": "Minister"}, "position": 0, "aliases": [], "ancestors": [{"id": "3a0e…", "name": "Government"}]}
```

`Accept-Language: en`일 때의 예다. `ancestors`는 맨 위부터 바로 위 부모까지의 조상 사슬이고 맨 위 단계면 빈 목록이다.

### 고치기: PUT /v1/rank-categories/{id}

값을 모두 바꾼다(부모 포함). 부모를 바꾸면 계층 잠금을 잡고 순환을 본다. id는 그대로다.

- `name.en`을 빼거나 null로 보내면 영어 이름이 지워진다. 빼면 그대로 두는 것은 `aliases`뿐이다. 그래서 고칠 때는 `names`의 영어를 함께 보낸다.
- `parentId`를 빼면 맨 위 단계로 옮겨진다. 자리를 그대로 두려면 지금 부모를 다시 보낸다.

### 지우기: DELETE /v1/rank-categories/{id}

204. 아래 분류가 있으면 409 `HAS_CHILDREN`, 현직업으로 고른 사람이 있으면 409 `RANK_CATEGORY_IN_USE`, 없는 분류면 404다. 직무 분류의 `JOB_CATEGORY_IN_USE`와 같은 규칙이다: 탈퇴한 사람의 고른 기록은 탈퇴 30일 뒤 파기될 때까지 남아 지우기를 막는다. 아래 분류도 있고 고른 사람도 있으면 지금은 `HAS_CHILDREN`이 난다.

## 오류

| 상태 | code | 언제 |
| --- | --- | --- |
| 400 | | 형식이 틀린 값(`detail`에 칸 이름, 예: `name.ko`, `name.en`, `aliases`), 읽을 수 없는 본문(`name`이 객체가 아니거나 `ko`가 빠짐 포함), 없는 부모, 자기 자신이나 그 아래 분류를 부모로 고름, UUID가 아닌 `{id}` |
| 401 · 403 | | 쓰기에 토큰이 없거나 ADMIN이 아님. 형식이 틀린 본문은 인가보다 먼저 400이다 |
| 404 | | 없는 분류 |
| 409 | `RANK_CATEGORY_NAME_TAKEN` | 같은 부모 아래 같은 한국어 이름 |
| 409 | `HAS_CHILDREN` | 아래 분류가 있는 분류 지우기 |
| 409 | `RANK_CATEGORY_IN_USE` | 현직업으로 고른 사람이 있는 분류 지우기 |

## 저장

`rank_categories`(V41): `id`, `parent_id`(같은 표를 가리키는 외래 키, 기본 no action이라 아래 분류가 있으면 지울 수 없다), `name`(jsonb `{"ko", "en"}`, 영어가 없으면 키가 없다. check는 객체이고 `ko`가 글인지만 보고 길이 · 형식은 서버가 본다), `position`, `aliases`(`text[] not null default '{}'`), `created_at`. 유일 색인 `rank_categories_parent_name_key`는 `(parent_id, lower(name ->> 'ko'))`이고 `nulls not distinct`라 맨 위 단계끼리도 겹치지 않는다. 같은 순서끼리는 `name ->> 'ko'`를 ICU 한국어 정렬로 줄 세운다. 나무와 조상 사슬은 모든 행을 읽어 메모리에서 만든다. 현직업(`profile_current_jobs.rank_category_id`, V42, 기본 no action)이 이 표를 가리키고 저장소는 그 외래 키 이름 `profile_current_jobs_rank_category_id_fkey`로 409 `RANK_CATEGORY_IN_USE`를 가린다.

- 처음 값(V41): 맨 위 갈래 정부기관(`position` 0)과 그 아래 직급 35개. #216이 정부기관 가져오기에서 뺀 직위 행의 이름을 끝 번호 · 기관 이름 없이 일반 이름으로 묶은 후보 목록(37개)에서 가져왔다. 순서는 행 수가 많은 순이고 같으면 이름 순이다: 비서관, 차장, 정책보좌관, 차관, 부시장, 부교육감, 장관, 위원장, 청장, 상임위원, 교육감, 부지사, 보좌관, 특별보좌관(별칭 특보), 수석, 수석비서관, 시장, 도지사(별칭 지사), 부위원장, 처장, 실장, 차관보, 사무차장, 대사, 본부장, 단장, 비서실장, 사무처장, 감사위원, 감찰관보, 검찰총장, 관장, 사무총장, 원장, 차장검사. 특보는 특별보좌관의 줄임말이고 지사는 도지사와 같은 자리라 별칭으로 합쳤다. 수석(시도)과 수석비서관(대통령비서실)은 다른 자리라 따로 둔다. id는 환경마다 다르다(`gen_random_uuid()`).
- 영어 이름(V42, #227): 정부기관 갈래는 Government, 직급 35개 가운데 28개에 정부 부처 · 기관 영문 누리집의 표기를 넣었다(예: 장관 Minister, 차관 Vice Minister, 차관보 Deputy Minister, 청장 Commissioner, 차장 Vice Commissioner, 교육감 Superintendent, 위원장 Chairperson). 기관마다 다르면 가장 널리 쓰는 일반형을 이름으로 두고 다른 공식 표기는 별칭에 더했다(청장 Administrator, 차장 Vice Administrator · Vice Minister, 부교육감 Deputy Superintendent, 교육감 Superintendent of Education, 위원장 Chairman, 부위원장 Vice Chairman). 차장만은 처(Vice Minister)와 청(Vice Commissioner · Vice Administrator)이 갈리고 확인한 수가 비슷해, 차관 Vice Minister와 겹치지 않는 Vice Commissioner를 이름으로 뒀다. 기관마다 너무 다르거나 근거가 약한 7개(수석, 실장, 본부장, 단장, 감찰관보, 관장, 원장)는 영어가 없다. 이미 영어가 있는 노드(운영자가 먼저 넣음)는 건드리지 않는다. 표와 근거 주소는 PR #229 본문에 있다.
- 회사 갈래(V42, #227): 맨 위 갈래 회사(Company, `position` 1)와 그 아래 서열 순(낮은 것부터) 일반 직급 15개: 인턴 Intern(별칭 인턴사원), 사원 Staff(직원 · 신입사원 · 평사원), 주임 Senior Staff, 대리 Assistant Manager, 과장 Manager, 차장 Deputy General Manager, 부장 General Manager, 이사 Director, 상무 Vice President(상무이사), 전무 Senior Vice President(전무이사), 부사장 Executive Vice President, 사장 President, 대표이사 Chief Executive Officer(대표 · CEO), 부회장 Vice Chairman, 회장 Chairman. 그 뒤에 대리 · 과장, 차장 · 부장을 합친 수평 직급 선임(별칭 선임연구원) · 책임(책임연구원)을 둔다(통용 영어가 없어 영어 없음). 영어는 통용 표기다(공식 기준이 없다). 대표이사는 사장 · 회장이 함께 맡는 자리라 엄밀한 서열은 아니지만 흔히 사장 위에 둔다. 회사 갈래나 같은 이름의 직급이 이미 있으면 넣지 않는다.
- 처음 값을 나중에 더하는 마이그레이션은 V33처럼 부모 아래 한국어 이름으로 찾고 없을 때만 넣으며, 이름은 앞뒤 공백을 지우고 30자 이하 · NFC · 대소문자 무시 중복 없음으로 걸러 넣는다(조회가 행마다 칸 규칙을 다시 보므로 규칙을 어긴 행이 하나라도 있으면 나무 전체가 500이다).
