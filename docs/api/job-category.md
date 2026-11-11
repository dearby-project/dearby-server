# 직무 분류 API

2026-11-11 사용자 결정(fixabley/dearby-server#139): 프로필의 자유 글 직업을 정규화하며 직무 분류를 둔다. 분류는 계층 나무 하나다. 맨 위 단계가 직군(개발, 데이터 · AI …)이고 그 아래 단계가 직무(백엔드, iOS …)이며, 더 깊은 단계도 둘 수 있다(조직의 상위 · 하위 구조와 같은 모양). 프로필의 현직업과 희망 직무가 어느 깊이든 분류 하나를 고른다([프로필 API](profile.md) "직업").

- 다른 도메인을 참조하지 않는다(`domain/job`, `application/job`, adaptor의 저장소 · 컨트롤러). profile이 한 방향으로 부른다.
- 목록에 없는 직무는 자유 글로 받지 않는다. 빠진 직무는 운영자가 더한다.
- 공통 규칙(경로 `/v1`, JSON camelCase, 오류 본문 ProblemDetail과 `code`, 관리자 지정)은 [조직 API](organization.md) "공통"과 같다.

## 항목

| 칸 | 뜻 | 규칙 |
| --- | --- | --- |
| `id` | 분류 id(UUID) | 서버가 정한다 |
| `parentId` | 부모 분류 | 선택. null이면 맨 위 단계. 없는 분류면 400, 자기 자신이나 그 아래 분류면 400(순환). 깊이는 막지 않는다 |
| `name` | 이름 | 필수. 앞뒤 공백을 지우고 30자까지, 한 줄. 같은 부모 아래(맨 위 단계끼리 포함)에서는 하나만(대소문자 무시, 409 `JOB_CATEGORY_NAME_TAKEN`). 한글은 조합형(NFC)으로 맞춘다 |
| `position` | 형제 사이의 순서 | 필수. 0 이상. 작은 것이 앞이고 같으면 이름 순 |

## 엔드포인트

| 메서드 · 경로 | 인가 | 요청 | 성공 응답 |
| --- | --- | --- | --- |
| GET /v1/job-categories | 없음 | 없음 | 200 나무 `{items: [노드]}` |
| POST /v1/job-categories | ADMIN | `{parentId?, name, position}` | 201 분류 |
| PUT /v1/job-categories/{id} | ADMIN | `{parentId?, name, position}`(전체 바꾸기) | 200 분류 |
| DELETE /v1/job-categories/{id} | ADMIN | 없음 | 204 |

### 나무: GET /v1/job-categories

```json
{"items": [{"id": "115f…", "name": "개발", "position": 0, "children": [{"id": "c241…", "name": "백엔드", "position": 1, "children": []}]}]}
```

- 맨 위 단계부터 아래 분류를 `children`에 담아 한 번에 준다. 고르기 화면이 한 번에 그린다. 형제는 `position` 순, 같으면 이름 순이다.
- 운영자가 관리하는 짧은 목록이라(처음 32개) 쪽 나누기와 `totalCount`가 없다.

### 분류(만들기 · 고치기 응답)

```json
{"id": "678d…", "parentId": "c241…", "name": "서버", "position": 0, "ancestors": [{"id": "115f…", "name": "개발"}, {"id": "c241…", "name": "백엔드"}]}
```

`ancestors`는 맨 위부터 바로 위 부모까지의 조상 사슬이고(조직 응답의 `ancestors`와 같은 차례) 맨 위 단계면 빈 목록이다. 사슬의 항목은 `{id, name}`이다.

### 고치기: PUT /v1/job-categories/{id}

- 값을 모두 바꾼다(부모 포함). 부모를 바꾸면 계층 잠금을 잡고 순환을 본다(조직과 같다).
- id는 그대로라 고른 사람에게는 새 이름 · 자리로 보인다.
- 옮겨서 누군가의 희망 직무에 조상과 자손이 함께 남게 되어도 그대로 둔다. 그 사람이 다음에 희망 직무를 저장할 때 정리된다(프로필 API "희망 직무").

### 지우기: DELETE /v1/job-categories/{id}

204. 아래 분류가 있으면 409 `HAS_CHILDREN`, 현직업이나 희망 직무로 고른 사람이 있으면 409 `JOB_CATEGORY_IN_USE`, 없는 분류면 404다. 탈퇴한 사람의 고른 기록은 탈퇴 30일 뒤 파기될 때까지 남아 지우기를 막는다.

## 오류

| 상태 | code | 언제 |
| --- | --- | --- |
| 400 | | 형식이 틀린 값(`detail`에 칸 이름), 읽을 수 없는 본문, 없는 부모, 자기 자신이나 그 아래 분류를 부모로 고름, UUID가 아닌 `{id}` |
| 401 · 403 | | 쓰기에 토큰이 없거나 ADMIN이 아님 |
| 404 | | 없는 분류 |
| 409 | `JOB_CATEGORY_NAME_TAKEN` | 같은 부모 아래 같은 이름 |
| 409 | `HAS_CHILDREN` | 아래 분류가 있는 분류 지우기 |
| 409 | `JOB_CATEGORY_IN_USE` | 현직업이나 희망 직무로 고른 사람이 있는 분류 지우기 |

## 저장

`job_categories`(V28): `id`, `parent_id`(같은 표를 가리키는 외래 키, 기본 no action이라 아래 분류가 있으면 지울 수 없다), `name`(ICU 한국어 정렬), `position`, `created_at`. 유일 색인 `job_categories_parent_name_key`는 `(parent_id, lower(name))`이고 `nulls not distinct`라 맨 위 단계끼리도 겹치지 않는다.

- 초안(#139 본문)을 V28이 두 단계로 넣었다. 개발(프론트엔드, 백엔드, 풀스택, iOS, Android, 크로스플랫폼 앱, 게임, 임베디드 · 하드웨어, DevOps · 인프라, 보안, QA), 데이터 · AI(데이터 분석, 데이터 엔지니어, 데이터 사이언티스트, ML 엔지니어, AI 리서처), 기획 · PM(PM, PO, 서비스 기획, 사업 기획), 디자인(프로덕트 디자인, UX 리서치, 그래픽 · 브랜드, 모션), 마케팅 · 비즈니스(그로스 마케팅, 콘텐츠 마케팅, 영업 · 사업 개발). id는 환경마다 다르다(`gen_random_uuid()`).
- 나무와 조상 사슬은 모든 행을 읽어 메모리에서 만든다. 목록이 수백 개를 넘으면 조직처럼 재귀 CTE로 바꾼다.
- 현직업(`organization_jobs.job_category_id`, 고른 사람이 없는 짝은 cascade로 함께 지워진다)과 희망 직무(`profile_desired_jobs.job_category_id`)가 이 표를 가리킨다. 저장소는 그 외래 키 이름으로 409를 가린다.
