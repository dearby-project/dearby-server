# 직무 분류 API

2026-11-11 사용자 결정(fixabley/dearby-server#139): 프로필의 자유 글 직업을 정규화하며 직무 분류를 둔다. 분류는 계층 나무 하나다. 맨 위 단계가 직군(개발, 데이터 · AI …)이고 그 아래 단계가 직무(백엔드, iOS …)이며, 더 깊은 단계도 둘 수 있다(조직의 상위 · 하위 구조와 같은 모양). 프로필의 현직업과 희망 직무가 어느 깊이든 분류 하나를 고른다([프로필 API](profile.md) "직업").

- 다른 도메인을 참조하지 않는다(`domain/job`, `application/job`, adaptor의 저장소 · 컨트롤러). profile이 한 방향으로 부른다.
- 목록에 없는 직무는 자유 글로 받지 않는다. 빠진 직무는 운영자가 더한다.
- 공통 규칙(경로 `/v1`, JSON camelCase, 오류 본문 ProblemDetail과 `code`, 관리자 지정)은 [조직 API](organization.md) "공통"과 같다.
- 이름은 언어마다 둔다(2026-11-11 사용자 결정, 아래 "이름의 언어"). 운영자는 언어마다의 글을 넣고, 응답의 `name`은 요청의 `Accept-Language`로 고른 글 하나다.

## 이름의 언어

- 저장하는 이름은 `{"ko": "개발", "en": "Development"}`다. 한국어(`ko`)는 필수, 영어(`en`)는 선택이다.
- 응답의 `name`은 글 하나다. 요청의 `Accept-Language`에서 지원하는 언어(`ko`, `en`)를 q값 순으로 고르고(`ko-KR`은 `ko`로 맞춘다) 그 글을 준다. 고른 언어의 글이 없거나, 헤더가 없거나, 지원하는 언어가 없거나(`ja`, `*`), 헤더 형식이 틀리면 영어를 주고, 영어도 없으면 한국어를 준다. 헤더 때문에 오류가 나지는 않는다.
  - 예: `ko-KR,ko;q=0.9,en;q=0.8` → 한국어, `ja,en;q=0.8` → 영어, `fr,ko;q=0.5` → 한국어, 헤더 없음 → 영어(없으면 한국어).
  - 서버의 기본 로캘은 쓰지 않는다. 같은 규칙을 프로필 응답의 분류 이름에도 쓰고([프로필 API](profile.md) "직업"), 나중에 자격 키에도 쓴다(서버의 `LocalizedText.pick`과 `preferredLanguage`).
- 운영자가 고칠 때 모든 언어의 글이 필요하므로 분류 자체(나무의 노드, 만들기 · 고치기 응답)에는 `names: {ko, en}`도 싣는다. 영어가 없으면 `en`은 null이다. 공개 정보라 인가로 가르지 않고 나무에도 늘 싣는다. 조상 사슬(`ancestors`)과 프로필 응답에는 싣지 않는다.

## 항목

| 칸 | 뜻 | 규칙 |
| --- | --- | --- |
| `id` | 분류 id(UUID) | 서버가 정한다 |
| `parentId` | 부모 분류 | 선택. null이면 맨 위 단계. 없는 분류면 400, 자기 자신이나 그 아래 분류면 400(순환). 깊이는 막지 않는다 |
| `name` | 이름 | 필수. 요청은 언어마다의 글 `{ko, en?}`이고 응답은 고른 글 하나다(위 "이름의 언어"). `ko`는 필수, `en`은 빼거나 null이나 빈 글(공백만 포함)이면 영어 없음이다. 언어마다 앞뒤 공백을 지우고 30자까지, 한 줄이고 한글은 조합형(NFC)으로 맞춘다. 모르는 언어 키(`ja` 등)는 읽지 않고 버린다. 같은 부모 아래(맨 위 단계끼리 포함)에서는 한국어 이름이 하나만(대소문자 무시, 409 `JOB_CATEGORY_NAME_TAKEN`). 영어 이름은 겹쳐도 된다 |
| `position` | 형제 사이의 순서 | 필수. 0 이상. 작은 것이 앞이고 같으면 한국어 이름 순 |

## 엔드포인트

| 메서드 · 경로 | 인가 | 요청 | 성공 응답 |
| --- | --- | --- | --- |
| GET /v1/job-categories | 없음 | 없음 | 200 나무 `{items: [노드]}` |
| POST /v1/job-categories | ADMIN | `{parentId?, name: {ko, en?}, position}` | 201 분류 |
| PUT /v1/job-categories/{id} | ADMIN | `{parentId?, name: {ko, en?}, position}`(전체 바꾸기) | 200 분류 |

조회와 쓰기 모두 `Accept-Language`로 응답의 `name`을 고른다(위 "이름의 언어").
| DELETE /v1/job-categories/{id} | ADMIN | 없음 | 204 |

### 나무: GET /v1/job-categories

```json
{"items": [{"id": "115f…", "name": "개발", "names": {"ko": "개발", "en": "Development"}, "position": 0, "children": [{"id": "c241…", "name": "백엔드", "names": {"ko": "백엔드", "en": "Backend"}, "position": 1, "children": []}]}]}
```

- 맨 위 단계부터 아래 분류를 `children`에 담아 한 번에 준다. 고르기 화면이 한 번에 그린다. 형제는 `position` 순, 같으면 한국어 이름 순이다(응답 언어와 상관없다).
- 위 예는 `Accept-Language: ko`일 때다. 고르기 화면은 `name`만 쓴다. `names`는 운영 화면이 고칠 때 쓴다.
- 운영자가 관리하는 짧은 목록이라(처음 32개) 쪽 나누기와 `totalCount`가 없다.

### 분류(만들기 · 고치기 응답)

```json
{"id": "678d…", "parentId": "c241…", "name": "Server", "names": {"ko": "서버", "en": "Server"}, "position": 0, "ancestors": [{"id": "115f…", "name": "Development"}, {"id": "c241…", "name": "Backend"}]}
```

`Accept-Language: en`일 때의 예다. `ancestors`는 맨 위부터 바로 위 부모까지의 조상 사슬이고(조직 응답의 `ancestors`와 같은 차례) 맨 위 단계면 빈 목록이다. 사슬의 항목은 `{id, name}`이고 `name`은 고른 언어의 글이다.

### 고치기: PUT /v1/job-categories/{id}

- 값을 모두 바꾼다(부모 포함). 부모를 바꾸면 계층 잠금을 잡고 순환을 본다(조직과 같다).
- id는 그대로라 고른 사람에게는 새 이름 · 자리로 보인다.
- 옮겨서 누군가의 희망 직무에 조상과 자손이 함께 남게 되어도 그대로 둔다. 그 사람이 다음에 희망 직무를 저장할 때 정리된다(프로필 API "희망 직무").

### 지우기: DELETE /v1/job-categories/{id}

204. 아래 분류가 있으면 409 `HAS_CHILDREN`, 현직업이나 희망 직무로 고른 사람이 있으면 409 `JOB_CATEGORY_IN_USE`, 없는 분류면 404다. 탈퇴한 사람의 고른 기록은 탈퇴 30일 뒤 파기될 때까지 남아 지우기를 막는다.

## 오류

| 상태 | code | 언제 |
| --- | --- | --- |
| 400 | | 형식이 틀린 값(`detail`에 칸 이름, 예: `name.ko`, `name.en`), 읽을 수 없는 본문(`name`이 객체가 아니거나 `ko`가 빠짐 포함), 없는 부모, 자기 자신이나 그 아래 분류를 부모로 고름, UUID가 아닌 `{id}` |
| 401 · 403 | | 쓰기에 토큰이 없거나 ADMIN이 아님 |
| 404 | | 없는 분류 |
| 409 | `JOB_CATEGORY_NAME_TAKEN` | 같은 부모 아래 같은 한국어 이름 |
| 409 | `HAS_CHILDREN` | 아래 분류가 있는 분류 지우기 |
| 409 | `JOB_CATEGORY_IN_USE` | 현직업이나 희망 직무로 고른 사람이 있는 분류 지우기 |

## 저장

`job_categories`(V28): `id`, `parent_id`(같은 표를 가리키는 외래 키, 기본 no action이라 아래 분류가 있으면 지울 수 없다), `name`(jsonb `{"ko", "en"}`, 영어가 없으면 키가 없다. check는 객체이고 `ko`가 글인지만 보고 길이 · 형식은 서버가 본다), `position`, `created_at`. 유일 색인 `job_categories_parent_name_key`는 `(parent_id, lower(name ->> 'ko'))`이고 `nulls not distinct`라 맨 위 단계끼리도 겹치지 않는다. 같은 순서끼리는 `name ->> 'ko'`를 ICU 한국어 정렬로 줄 세운다.

- 초안(#139 본문)을 V28이 두 단계로 영어 이름과 함께 넣었다(아래 목록은 한국어, 영어는 V28 파일에 있다. 예: 개발 Development, 백엔드 Backend, 영업 · 사업 개발 Sales · BizDev). 개발(프론트엔드, 백엔드, 풀스택, iOS, Android, 크로스플랫폼 앱, 게임, 임베디드 · 하드웨어, DevOps · 인프라, 보안, QA), 데이터 · AI(데이터 분석, 데이터 엔지니어, 데이터 사이언티스트, ML 엔지니어, AI 리서처), 기획 · PM(PM, PO, 서비스 기획, 사업 기획), 디자인(프로덕트 디자인, UX 리서치, 그래픽 · 브랜드, 모션), 마케팅 · 비즈니스(그로스 마케팅, 콘텐츠 마케팅, 영업 · 사업 개발). id는 환경마다 다르다(`gen_random_uuid()`).
- 나무와 조상 사슬은 모든 행을 읽어 메모리에서 만든다. 목록이 수백 개를 넘으면 조직처럼 재귀 CTE로 바꾼다.
- 현직업(`organization_jobs.job_category_id`, 고른 사람이 없는 짝은 cascade로 함께 지워진다)과 희망 직무(`profile_desired_jobs.job_category_id`)가 이 표를 가리킨다. 저장소는 그 외래 키 이름으로 409를 가린다.
