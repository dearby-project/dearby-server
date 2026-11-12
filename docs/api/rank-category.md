# 직급 분류 API

2026-11-12 사용자 결정(fixabley/dearby-server#225): 정부기관 가져오기에 장관 · 차관 · 수석비서관 · 교육감 같은 직위 행이 조직으로 들어가 있었다. "직위는 조직이 아니다", "직무 말고 직급 탭을 추가해줘". 그래서 [직무 분류](job-category.md)와 나란한 별도 분류 "직급"을 둔다. 직위 행을 조직에서 빼는 일은 #216이 한다.

- 장관 · 교육감은 엄밀히는 직위(맡은 자리)지만 사용자가 "직급"이라 불렀으므로 이 분류의 이름은 직급이다. 직위와 직급을 다시 가르지 않는다. #216 쪽 후보 파일 이름(`positions.tsv`)의 position은 직위라는 뜻이고 이 분류의 칸 이름과는 상관없다.
- 다른 도메인을 참조하지 않는다(`domain/rank`, `application/rank`, adaptor의 저장소 `JooqRankCategoryRepository` · 컨트롤러 `adaptor/web/v1/rankcategories`). 직무 분류와도 서로 모른다. profile(현직업의 직급, #227)과 organizationrank(조직에서 쓸 직급, #231)가 한 방향으로 부른다.
- 공통 규칙(경로 `/v1`, JSON camelCase, 오류 본문 ProblemDetail과 `code`, 관리자 지정)은 [조직 API](organization.md) "공통"과 같다.
- 2026-11-12 사용자 결정(#227, "제안 좋아 그렇게 해줘. 영어도 있으면 넣어줘"): 프로필 현직업마다 직급 분류 하나(어느 깊이든, 비울 수 있음)를 고른다([프로필 API](profile.md) "직업"). 고른 사람이 있는 분류는 지울 수 없다(409 `RANK_CATEGORY_IN_USE`, 아래 "지우기"). 처음 값에 영어 이름과 회사 갈래를 더했다(아래 "저장").
- 2026-11-12 사용자 결정(#231, "기업 · 학교 · 대학교에 직위를 할당해서 하위 조직들은 모두 참조 가능하게", 방식은 "종류에 붙이기"): 맨 위 갈래를 조직 종류의 기본값으로 잇고 특정 조직에 직급을 붙이면 그 아래 조직이 물려받는다(아래 "조직에서 쓸 직급"). 대학교 · 학교 · 동아리 갈래를 더했다.

## 이름

영어 이름은 rank category다(경로 `/v1/rank-categories`, 표 `rank_categories`, 패키지 `rank`, 클래스 `RankCategory`).

- rank: 직급은 조직 안의 계급 · 서열(사원 › 대리 › 과장, 차관 › 장관)이라 rank가 뜻에 가장 맞다.
- 피한 것: `position`(형제 순서 칸 이름과 겹치고 직위라는 뜻), `grade`(학년 · 성적과 헷갈림), `title`(프로그램 · 활동의 제목 칸과 겹침), `level`(경력 수준과 헷갈림).
- category: 직급만이 아니라 갈래 노드(정부기관)까지 담는 분류의 노드라서 직무 분류(job category)와 짝을 맞춘다.

## 구조

직무 분류와 같은 계층 나무 하나다. 깊이는 막지 않고 순환만 막는다.

- 맨 위 단계는 조직 종류 갈래(정부기관 · 회사 · 대학교 · 학교 · 동아리)로 둔다. 같은 직급 이름이 갈래마다 따로 있을 수 있고(같은 부모 아래만 이름이 하나, 예: 정부기관 › 차장과 회사 › 차장), 고르기 화면이 고른 조직의 종류로 갈래를 먼저 펼칠 수 있게 하려는 것이다.
- 직급 표에는 조직의 `kind`와 잇는 칸이 없다(다른 도메인 참조 금지). 갈래와 조직 종류는 둘을 잇는 모듈이 따로 잇는다(아래 "조직에서 쓸 직급"). 현직업은 조직 종류와 상관없이 어느 갈래의 어느 노드든 고를 수 있고(갈래 노드 자체도), 서버는 고른 조직과 갈래가 맞는지 보지 않는다. 맞춰 보이는 일은 고르기 화면이 `GET /v1/organizations/{id}/rank-categories`로 한다.
- 지금 갈래는 정부기관 · 회사(V41 · V42)와 대학교 · 학교 · 동아리(V45) 다섯이다.
- 형제 순서 `position`은 운영자가 정한다. 처음 값은 정부기관 직급만 자주 나오는 순이고 회사 · 대학교 · 학교 · 동아리 직급은 서열 순(낮은 것부터)이다(아래 "저장"). 정부기관 직급은 기관마다 체계가 달라(장관 · 시장 · 교육감) 서열 하나로 줄 세우기 어렵다. 같은 `position`끼리는 한국어 이름 순으로 떨어지니 형제마다 다른 값을 준다.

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
- 운영자가 관리하는 짧은 목록이라 쪽 나누기와 `totalCount`가 없다. 처음 값은 갈래 다섯과 그 아래 정부기관 35개, 회사 17개, 대학교 21개, 학교 12개, 동아리 6개다(아래 "저장").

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

204. 아래 분류가 있으면 409 `HAS_CHILDREN`, 현직업으로 고른 사람이 있으면 409 `RANK_CATEGORY_IN_USE`, 조직에 붙었거나 종류 기본값이면 409 `RANK_CATEGORY_ATTACHED`(#231, 아래 "조직에서 쓸 직급"), 없는 분류면 404다. `RANK_CATEGORY_IN_USE`는 직무 분류의 `JOB_CATEGORY_IN_USE`와 같은 규칙이다: 탈퇴한 사람의 고른 기록은 탈퇴 30일 뒤 파기될 때까지 남아 지우기를 막는다. 여럿이면 그 가운데 하나가 나온다(어느 것인지는 DB가 먼저 본 외래 키다).

## 조직에서 쓸 직급

2026-11-12 사용자 결정(fixabley/dearby-server#231): "기업 · 학교 · 대학교에 직위를 할당해서 하위 조직들은 모두 참조 가능하게". 고른 방식은 "종류에 붙이기"다. 기업 · 학교 · 대학교 · 정부기관 · 동아리를 조직으로 만들지 않고(화면의 마디로 둔다) 맨 위 갈래를 조직 종류의 기본값으로 잇는다. 특정 조직(삼성, 서울대학교)에 직급 노드를 붙이면 그 아래 조직 모두가 쓴다. 현직업 고르기 화면이 고른 조직으로 이것을 불러 맞는 직급을 먼저 보인다. 프로필 저장은 지금처럼 고른 조직과 직급 갈래가 맞는지 보지 않는다(제안일 뿐이다).

### 정하는 차례

조직 X에서 쓸 직급은 아래에서 처음 맞는 것 하나다. 그 노드를 뿌리로 아래 분류를 모두 쓴다.

1. X에 붙인 직급(`source` `SELF`)
2. X의 상위 조직에 붙인 직급, 가장 가까운 것부터(`ANCESTOR`). 삼성에 붙이면 삼성전자와 그 아래가 쓰고, 삼성전자에 따로 붙이면 삼성전자와 그 아래는 그것을 쓴다.
3. X 자신의 종류의 기본값(`DEFAULT`, 아래 표). 상위 조직의 종류는 보지 않는다.
4. 없음: 종류를 모르는 조직(`kind` null, 기존 조직이나 사용자가 더한 미확인 조직)이거나 그 종류의 기본값을 비웠으면 빈 결과다.

| 기본값 종류 `{kind}` | 조직 | 처음 값 |
| --- | --- | --- |
| `GOVERNMENT` | `kind` `GOVERNMENT` | 정부기관 |
| `COMPANY` | `kind` `COMPANY` | 회사 |
| `HIGHER_EDUCATION` | `kind` `SCHOOL`이고 학교 갈래가 대학교(조직 API "GET /v1/organizations"의 `schoolCategory` 표 `HIGHER_EDUCATION`: 대학교 · 전문대학 · 사이버대학 · 대학원대학 · 과학기술원 · 군경찰 대학과 학교 안의 단과대학 · 대학원 · 학과) | 대학교 |
| `SCHOOL` | `kind` `SCHOOL`이고 그 밖(초 · 중 · 고 · 특수 · 기타, 세부 종류를 모르는 학교) | 학교 |
| `CLUB` | `kind` `CLUB` | 동아리 |

- 학교 갈래 판정은 목록 조건 `schoolCategory`와 같은 규칙이다(서버 안에서 `SchoolCategory.of`와 저장소의 목록 조건이 같은 규칙이라 함께 고친다).
- 기본값과 붙이기는 노드 하나씩이다. 한 조직이 여러 갈래를 함께 쓰게 하려면 운영자가 그 갈래들을 묶는 노드를 만들어 붙인다.

### 구조와 까닭

- 직급(rank)은 조직을 모르고 조직(organization)도 직급을 모른다. 둘을 잇는 작은 모듈 `organizationrank`(`domain/organizationrank`, `application/organizationrank`, 저장소 `JooqOrganizationRankRepository`, 컨트롤러 `adaptor/web/v1/organizationranks`)가 조직 · 직급 서비스를 한 방향으로 부르고 둘은 이 모듈을 모른다. 프로필이 조직과 직급을 부르는 것과 같은 방향이다.
- 조직 표나 직급 표에 칸을 더하지 않고 표 둘을 따로 둔 까닭: 조직 표에 직급 칸을 두면 조직이 직급을 알게 되고, 직급 표에 조직 종류 칸을 두면 직급이 조직을 알게 된다. 기본값은 조직 행이 아니라 종류에 붙으므로 조직 표에 둘 자리도 없다.
- 조직을 지우거나 합치면 그 조직의 붙이기는 함께 지워진다(외래 키 cascade, 조직 쪽은 모른다). 붙었거나 기본값인 직급은 지울 수 없다(409 `RANK_CATEGORY_ATTACHED`, 직급 저장소가 외래 키 이름만 알아 가린다. 현직업의 `RANK_CATEGORY_IN_USE`와 같은 방식).

### 엔드포인트

| 메서드 · 경로 | 인가 | 요청 | 성공 응답 |
| --- | --- | --- | --- |
| GET /v1/organizations/{id}/rank-categories | 없음 | 없음 | 200 쓸 직급 |
| PUT /v1/organizations/{id}/rank-categories | ADMIN | `{rankCategoryId}` | 200 쓸 직급(`source` `SELF`) |
| DELETE /v1/organizations/{id}/rank-categories | ADMIN | 없음 | 204 |
| GET /v1/organization-rank-categories | ADMIN | 없음 | 200 개요 |
| PUT /v1/organization-rank-categories/defaults/{kind} | ADMIN | `{rankCategoryId}` | 200 `{kind, rankCategory: {id, name}}` |
| DELETE /v1/organization-rank-categories/defaults/{kind} | ADMIN | 없음 | 204 |

모두 `Accept-Language`로 직급의 `name`을 고른다(위 "이름의 언어"). 쓰기와 개요는 토큰이 없으면 401, ADMIN이 없으면 403이다. 본문이 없거나 `rankCategoryId`가 빠졌거나 UUID가 아니면 400, 없는 직급 분류도 400이다.

#### 쓸 직급: GET /v1/organizations/{id}/rank-categories

```json
{"source": "ANCESTOR", "sourceOrganization": {"id": "0b7e…", "name": "삼성"}, "rankCategory": {"id": "5c21…", "name": "회사", "names": {"ko": "회사", "en": "Company"}, "position": 1, "aliases": [], "children": [{"id": "8d40…", "name": "인턴", "names": {"ko": "인턴", "en": "Intern"}, "position": 0, "aliases": ["인턴사원"], "children": []}]}}
```

- `rankCategory`는 쓸 직급의 뿌리 노드(붙인 노드나 기본값 노드)와 그 아래 분류 모두이고, 쓸 것이 없으면 null이다. 노드는 나무(`GET /v1/rank-categories`)의 노드와 같은 모양이라 같은 그리기 코드로 그린다.
- `source`: `SELF`(이 조직에 붙임) · `ANCESTOR`(상위 조직에 붙임) · `DEFAULT`(종류 기본값) · null(쓸 것 없음). `sourceOrganization`은 `SELF` · `ANCESTOR`일 때 붙인 조직의 `{id, name}`이고 그 밖에는 null이다. 기본값이 어느 종류의 것인지는 따로 싣지 않는다(뿌리 노드가 그 갈래다).
- 미확인 조직도 같은 차례로 정한다(대개 종류를 몰라 빈 결과다). 조직의 상세 · 하위 조직 · 프로그램 목록은 미확인 조직이면 404지만(조직 API "미확인 조직") 이 경로는 예외다: 현직업은 미확인 조직을 가리킬 수 있고 그 id는 공개 프로필에 이미 보이며. 고르기 화면이 404를 따로 다루지 않게 종류를 모르는 다른 조직처럼 빈 결과로 둔다. 없는 조직은 404, UUID가 아닌 `{id}`는 400이다.

#### 붙이기 · 떼기: PUT · DELETE /v1/organizations/{id}/rank-categories

- 붙이기는 이 조직에 직급 노드 하나를 붙인다(있으면 바꾼다). 어느 깊이의 노드든 된다. 응답은 붙인 뒤의 쓸 직급이다. 없는 조직은 404다.
- 떼기는 붙인 것을 지운다(붙인 것이 없어도 204). 그 뒤로는 상위 조직의 것이나 종류 기본값을 쓴다. 없는 조직은 404다.
- 운영자만 한다. 그 조직의 `organization.edit`을 받은 사람에게는 열지 않았다: 고를 직급 노드는 운영자만 만들고(POST /v1/rank-categories), 조직 관리자가 쓸 화면이 아직 없으며, 나중에 여는 것은 기존 클라이언트를 깨지 않지만 연 뒤에 닫는 것은 깬다. 열 때는 조직 고치기와 같은 판정(`AuthorityService.require`, `organization.edit`)을 그대로 써 새 판정 규칙 없이 연다.

#### 개요 · 종류 기본값: /v1/organization-rank-categories

```json
{"defaults": [{"kind": "GOVERNMENT", "rankCategory": {"id": "3a0e…", "name": "정부기관"}}, {"kind": "COMPANY", "rankCategory": {"id": "5c21…", "name": "회사"}}, {"kind": "HIGHER_EDUCATION", "rankCategory": null}], "attachments": [{"organization": {"id": "0b7e…", "name": "삼성"}, "rankCategory": {"id": "5c21…", "name": "회사"}}]}
```

- 개요의 `defaults`는 다섯 종류 모두이고 위 표의 순서다. 비운 종류는 `rankCategory`가 null이다. `attachments`는 직급을 붙인 조직 모두이고 순서는 정하지 않았다(운영자가 붙이는 짧은 목록이라 쪽 나누기도 없다).
- 개요는 운영자가 409 `RANK_CATEGORY_ATTACHED`를 풀 때 그 직급이 어디 붙었는지 찾는 용도다(조직마다의 GET으로는 거꾸로 찾을 수 없다).
- 기본값 정하기는 그 종류의 노드를 바꾸고(어느 깊이든), 비우기는 그 종류를 비운다(비어 있어도 204). 모르는 `{kind}`(소문자 포함)는 400이다.

#### 클라이언트가 할 일

- 현직업 직급 고르기(웹 · iOS · Android): 조직을 고른 뒤 `GET /v1/organizations/{id}/rank-categories`의 `rankCategory`를 먼저 펼쳐 보이고, null이거나 사용자가 다른 직급을 찾으면 전체 나무(`GET /v1/rank-categories`)로 넘어간다. 검색은 지금처럼 받은 나무 안에서 이름과 별칭으로 거른다. 출처 문구가 필요하면 `source`로 고른다(예: `ANCESTOR`면 "삼성의 직급"). 목록에 없는 조직을 이름으로 더하는 중이면 아직 id가 없으므로 전체 나무를 보인다.
- Android: 지금 `Accept-Language`를 보내지 않아 영어 이름이 있는 분류가 영어로 보인다(헤더가 없으면 영어, 위 "이름의 언어"). 이 경로와 직급 나무를 부를 때 기기 언어로 `Accept-Language`를 보낸다.
- 어드민: 개요로 다섯 종류의 기본값과 붙이기를 보이고, 기본값 정하기 · 비우기와 조직 화면의 직급 붙이기 · 떼기를 둔다. 직급 지우기가 409 `RANK_CATEGORY_ATTACHED`면 개요에서 그 직급이 붙은 곳을 보여 준다.

## 오류

| 상태 | code | 언제 |
| --- | --- | --- |
| 400 | | 형식이 틀린 값(`detail`에 칸 이름, 예: `name.ko`, `name.en`, `aliases`), 읽을 수 없는 본문(`name`이 객체가 아니거나 `ko`가 빠짐 포함), 없는 부모, 자기 자신이나 그 아래 분류를 부모로 고름, UUID가 아닌 `{id}` |
| 401 · 403 | | 쓰기에 토큰이 없거나 ADMIN이 아님. 형식이 틀린 본문은 인가보다 먼저 400이다 |
| 404 | | 없는 분류 |
| 409 | `RANK_CATEGORY_NAME_TAKEN` | 같은 부모 아래 같은 한국어 이름 |
| 409 | `HAS_CHILDREN` | 아래 분류가 있는 분류 지우기 |
| 409 | `RANK_CATEGORY_IN_USE` | 현직업으로 고른 사람이 있는 분류 지우기 |
| 409 | `RANK_CATEGORY_ATTACHED` | 조직에 붙었거나 종류 기본값인 분류 지우기(#231) |

## 저장

`rank_categories`(V41): `id`, `parent_id`(같은 표를 가리키는 외래 키, 기본 no action이라 아래 분류가 있으면 지울 수 없다), `name`(jsonb `{"ko", "en"}`, 영어가 없으면 키가 없다. check는 객체이고 `ko`가 글인지만 보고 길이 · 형식은 서버가 본다), `position`, `aliases`(`text[] not null default '{}'`), `created_at`. 유일 색인 `rank_categories_parent_name_key`는 `(parent_id, lower(name ->> 'ko'))`이고 `nulls not distinct`라 맨 위 단계끼리도 겹치지 않는다. 같은 순서끼리는 `name ->> 'ko'`를 ICU 한국어 정렬로 줄 세운다. 나무와 조상 사슬은 모든 행을 읽어 메모리에서 만든다. 현직업(`profile_current_jobs.rank_category_id`, V42, 기본 no action)이 이 표를 가리키고 저장소는 그 외래 키 이름 `profile_current_jobs_rank_category_id_fkey`로 409 `RANK_CATEGORY_IN_USE`를 가린다.

- 처음 값(V41): 맨 위 갈래 정부기관(`position` 0)과 그 아래 직급 35개. #216이 정부기관 가져오기에서 뺀 직위 행의 이름을 끝 번호 · 기관 이름 없이 일반 이름으로 묶은 후보 목록(37개)에서 가져왔다. 순서는 행 수가 많은 순이고 같으면 이름 순이다: 비서관, 차장, 정책보좌관, 차관, 부시장, 부교육감, 장관, 위원장, 청장, 상임위원, 교육감, 부지사, 보좌관, 특별보좌관(별칭 특보), 수석, 수석비서관, 시장, 도지사(별칭 지사), 부위원장, 처장, 실장, 차관보, 사무차장, 대사, 본부장, 단장, 비서실장, 사무처장, 감사위원, 감찰관보, 검찰총장, 관장, 사무총장, 원장, 차장검사. 특보는 특별보좌관의 줄임말이고 지사는 도지사와 같은 자리라 별칭으로 합쳤다. 수석(시도)과 수석비서관(대통령비서실)은 다른 자리라 따로 둔다. id는 환경마다 다르다(`gen_random_uuid()`).
- 영어 이름(V42, #227): 정부기관 갈래는 Government, 직급 35개 가운데 28개에 정부 부처 · 기관 영문 누리집의 표기를 넣었다(예: 장관 Minister, 차관 Vice Minister, 차관보 Deputy Minister, 청장 Commissioner, 차장 Vice Commissioner, 교육감 Superintendent, 위원장 Chairperson). 기관마다 다르면 가장 널리 쓰는 일반형을 이름으로 두고 다른 공식 표기는 별칭에 더했다(청장 Administrator, 차장 Vice Administrator · Vice Minister, 부교육감 Deputy Superintendent, 교육감 Superintendent of Education, 위원장 Chairman, 부위원장 Vice Chairman). 차장만은 처(Vice Minister)와 청(Vice Commissioner · Vice Administrator)이 갈리고 확인한 수가 비슷해, 차관 Vice Minister와 겹치지 않는 Vice Commissioner를 이름으로 뒀다. 기관마다 너무 다르거나 근거가 약한 7개(수석, 실장, 본부장, 단장, 감찰관보, 관장, 원장)는 영어가 없다. 이미 영어가 있는 노드(운영자가 먼저 넣음)는 건드리지 않는다. 표와 근거 주소는 PR #229 본문에 있다.
- 회사 갈래(V42, #227): 맨 위 갈래 회사(Company, `position` 1)와 그 아래 서열 순(낮은 것부터) 일반 직급 15개: 인턴 Intern(별칭 인턴사원), 사원 Staff(직원 · 신입사원 · 평사원), 주임 Senior Staff, 대리 Assistant Manager, 과장 Manager, 차장 Deputy General Manager, 부장 General Manager, 이사 Director, 상무 Vice President(상무이사), 전무 Senior Vice President(전무이사), 부사장 Executive Vice President, 사장 President, 대표이사 Chief Executive Officer(대표 · CEO), 부회장 Vice Chairman, 회장 Chairman. 그 뒤에 대리 · 과장, 차장 · 부장을 합친 수평 직급 선임(별칭 선임연구원) · 책임(책임연구원)을 둔다(통용 영어가 없어 영어 없음). 영어는 통용 표기다(공식 기준이 없다). 대표이사는 사장 · 회장이 함께 맡는 자리라 엄밀한 서열은 아니지만 흔히 사장 위에 둔다. 회사 갈래나 같은 이름의 직급이 이미 있으면 넣지 않는다.
- 조직에서 쓸 직급(V45, #231): `rank_category_defaults`(`kind` 기본 키, check로 다섯 종류만, `rank_category_id` 외래 키 `rank_category_defaults_rank_category_id_fkey` 기본 no action. 다섯 행뿐이라 색인을 두지 않는다)와 `organization_rank_categories`(`organization_id` 기본 키 · 외래 키 on delete cascade, `rank_category_id` 외래 키 `organization_rank_categories_rank_category_id_fkey` 기본 no action과 그 색인). 붙이기와 기본값 정하기는 기본 키로 `on conflict do update`한다. 직급 저장소는 두 외래 키 이름으로 409 `RANK_CATEGORY_ATTACHED`를 가린다.
- 대학교 · 학교 · 동아리 갈래(V45, #231): 맨 위 갈래 대학교(University, `position` 2) · 학교(School, 3) · 동아리(Club, 4)와 그 아래 서열 순(낮은 것부터) 일반 직급. 이용자 대부분이 학생 · 사회 초년생이라 학교 · 대학교 갈래에 학생 신분을 맨 앞에 둔다. 영어 표와 근거 주소는 PR 본문에 있다.
  - 대학교 21개: 학부생(별칭 대학생), 석사과정(석사과정생 · 대학원생), 박사과정(박사과정생), 석박사통합과정(통합과정), 학부연구생, 박사후연구원(포닥 · 포스닥), 연구원, 조교, 강사(시간강사), 연구교수, 겸임교수, 초빙교수, 조교수, 부교수, 교수(정교수), 학과장(학부장), 학장, 대학원장, 부총장, 총장, 직원(교직원).
  - 학교 12개: 학생(초등학생 · 중학생 · 고등학생), 교사(교원), 기간제교사, 보건교사, 사서교사, 영양교사, 전문상담교사(상담교사), 수석교사, 교감, 교장, 행정실장, 직원(교직원). 학교 갈래는 초 · 중 · 고 · 특수 · 기타를 함께 담고 조직 이름이 이미 학교급을 말하므로 학생은 "고등학생"으로 나누지 않고 "학생" 하나에 학교급을 별칭으로 둔다.
  - 동아리 6개: 회원(부원 · 동아리원 · 멤버), 운영진(임원 · 집행부), 팀장(파트장), 총무, 부회장, 회장(대표).
  - 다섯 갈래를 종류 기본값으로 잇는다(정부기관 `GOVERNMENT`, 회사 `COMPANY`, 대학교 `HIGHER_EDUCATION`, 학교 `SCHOOL`, 동아리 `CLUB`). 갈래 · 직급은 같은 자리에 같은 한국어 이름이 있으면 넣지 않고, 기본값은 이미 정한 종류면 건너뛴다. 운영자가 갈래 이름을 바꿨으면 그 종류의 기본값은 비어 있다.
- 처음 값을 나중에 더하는 마이그레이션은 V33처럼 부모 아래 한국어 이름으로 찾고 없을 때만 넣으며, 이름은 앞뒤 공백을 지우고 30자 이하 · NFC · 대소문자 무시 중복 없음으로 걸러 넣는다(조회가 행마다 칸 규칙을 다시 보므로 규칙을 어긴 행이 하나라도 있으면 나무 전체가 500이다).
