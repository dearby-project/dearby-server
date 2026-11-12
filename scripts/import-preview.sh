#!/bin/bash
# 조직 가져오기 미리 보기(#176, README "조직 가져오기 미리 보기"). 사용자가 이 Mac에서 직접 돌린다: scripts/import-preview.sh [파일 폴더] [--reset] [--no-download]
# 키로 받을 수 있는 것(OpenDART · NEIS · 공정위 · 행정표준코드 · 대교협 학과정보)을 받고, 로그인해야 받는 파일은 폴더에 있는 것만 쓴다.
# 운영과 떨어진 로컬 DB(docker compose -p dearby-import-preview)에 main 코드로 가져온 뒤 결과를 보인다. 운영 DB는 건드리지 않는다.
# 키 값은 출력하지 않는다(set -x 금지). 키는 환경 변수로만 넘기고, 로그는 주소의 키를 가려서 보인다.
set -euo pipefail

FOLDER="$HOME/dearby-import"
RESET=0
DOWNLOAD=1
for arg in "$@"; do
  case "$arg" in
    --reset) RESET=1 ;;
    --no-download) DOWNLOAD=0 ;;
    -*) echo "알 수 없는 옵션: $arg" >&2; exit 2 ;;
    *) FOLDER="$arg" ;;
  esac
done
FOLDER="${FOLDER/#\~/$HOME}"

SERVER_DIR="${SERVER_DIR:-$HOME/Documents/dearby-server}" # main 코드를 가져올 저장소. 작업 폴더는 건드리지 않고 origin/main을 따로 풀어 빌드한다
SOURCE_REF="${SOURCE_REF:-origin/main}"
ENV_FILE="${ENV_FILE:-$HOME/.dearby-server-deploy/.env.production}" # 키 세 개만 읽는다(값은 출력하지 않는다)
PREVIEW_DB_PORT="${PREVIEW_DB_PORT:-5701}" # 미리 보기 DB. 쓰지 않는 57xx 포트
BUILD_DB_PORT="${BUILD_DB_PORT:-5702}"     # jOOQ 코드 생성 DB(빌드마다 비워진다)
PROJECT=dearby-import-preview
# 이 DB 전용 로컬 계정이라 비밀이 아니다
DB_NAME=dearby_import_preview
DB_USER=dearby_import_preview
DB_PASSWORD=dearby_import_preview
HERE="$(cd "$(dirname "$0")" && pwd)"
KEY_NAMES=(OPENDART_API_KEY NEIS_API_KEY DATA_GO_KR_SERVICE_KEY)

# 1. 키 확인: 값은 읽어 두기만 하고 있음 · 없음만 출력한다. 이미 환경 변수로 있으면 그 값을 쓴다
read_key() { # 이름 → 파일의 값(따옴표 제거). 줄이 없으면 빈 값
  [ -f "$ENV_FILE" ] || return 0
  grep -E "^(export )?$1=" "$ENV_FILE" | tail -1 | sed -E "s/^(export )?$1=//; s/^[\"']//; s/[\"']\$//" || true
}
missing=()
for name in "${KEY_NAMES[@]}"; do
  if [ -z "${!name:-}" ]; then
    value="$(read_key "$name")"
    [ -n "$value" ] && export "$name=$value"
  fi
  if [ -n "${!name:-}" ]; then echo "$name: 있음"; else echo "$name: 없음"; missing+=("$name"); fi
done
if [ "${#missing[@]}" -gt 0 ]; then
  echo "없는 키: ${missing[*]} · $ENV_FILE 에 이름을 확인하거나 환경 변수로 주세요." >&2
  exit 1
fi

# 2. 받을 파일 폴더
mkdir -p "$FOLDER/logs" "$FOLDER/preview-db"
echo "파일 폴더: $FOLDER"

# 3. 손으로 받을 파일(data.go.kr 로그인 필요). 이름은 아래 그대로 폴더에 둔다
UNIVERSITIES="$FOLDER/universities.xlsx"
DEPARTMENTS="$FOLDER/departments.xlsx"
LOCATIONS="$FOLDER/school-locations.csv"
manual_files() {
  cat <<EOF
손으로 받을 파일 셋(data.go.kr 로그인 후 "파일 내려받기"). 받은 파일 이름을 아래로 바꿔 $FOLDER 에 넣으세요.
  universities.xlsx      교육부_대학교 주소기반 좌표정보   https://www.data.go.kr/data/15138981/fileData.do
  departments.xlsx       교육부_대학알리미_표준분류체계별 학과 정보(대교협 학과정보를 받으면 쓰지 않음)   https://www.data.go.kr/data/15119005/fileData.do
  school-locations.csv   전국초중등학교위치표준데이터(CSV)   https://www.data.go.kr/data/15021148/standard.do
EOF
}
echo
for f in "$UNIVERSITIES" "$DEPARTMENTS" "$LOCATIONS"; do
  if [ -f "$f" ]; then echo "있음: $(basename "$f")"; else echo "없음: $(basename "$f") (그 출처만 건너뜁니다)"; fi
done
[ -f "$UNIVERSITIES" ] && [ -f "$DEPARTMENTS" ] && [ -f "$LOCATIONS" ] || { echo; manual_files; }

declare -a SUMMARY=()
note() { SUMMARY+=("$1"); }

# 4. 키로 받는 것. 한 곳이 실패해도 나머지는 계속한다. 도우미가 키를 가려서 출력한다
fetch() { # 이름 → 성공 여부
  echo; echo "== 내려받기: $1 =="
  python3 -I "$HERE/import_preview_fetch.py" "$1" "$FOLDER" "$(date +%Y)" && return 0 || return 1
}
DART_OK=0 GROUPS_OK=0 AGENCIES_OK=0 NEIS_OK=0 KCUE_OK=0
if [ "$DOWNLOAD" = 1 ]; then
  fetch dart && DART_OK=1 || note "내려받기 실패: OpenDART (위 오류 확인)"
  fetch neis && NEIS_OK=1 || note "내려받기 실패: NEIS 학교기본정보 (위 오류 확인)"
  fetch groups && GROUPS_OK=1 || note "내려받기 실패: 공정위 기업집단 (위 오류 확인)"
  fetch agencies && AGENCIES_OK=1 || note "내려받기 실패: 행정표준코드 (위 오류 확인)"
  if [ -f "$UNIVERSITIES" ]; then # 부를 학교 이름을 대학 파일에서 읽는다
    fetch kcue && KCUE_OK=1 || note "내려받기 실패: 대교협 학과정보 (위 오류 확인)"
  fi
else
  echo; echo "== 내려받기 건너뜀(--no-download): 폴더에 있는 것을 씁니다 =="
fi
[ -f "$FOLDER/corpCode-ready.xml" ] && DART_OK=1
[ -f "$FOLDER/neis/files.list" ] && NEIS_OK=1
[ -f "$FOLDER/ftc/groups.list" ] && [ -f "$FOLDER/ftc/affiliates.list" ] && GROUPS_OK=1
[ -f "$FOLDER/stanorg/files.list" ] && AGENCIES_OK=1
[ -f "$FOLDER/kcue/departments-merged.xml" ] && KCUE_OK=1

# 5. 미리 보기 DB와 jar
command -v docker >/dev/null || { echo "docker가 필요합니다." >&2; exit 1; }
COMPOSE_FILE="$FOLDER/preview-db/compose.yaml"
cat >"$COMPOSE_FILE" <<EOF
# import-preview.sh가 만든다. 운영과 떨어진 로컬 DB(127.0.0.1에만 열림)
name: $PROJECT
services:
  preview:
    image: pgvector/pgvector:pg17
    environment:
      POSTGRES_DB: $DB_NAME
      POSTGRES_USER: $DB_USER
      POSTGRES_PASSWORD: $DB_PASSWORD
    ports:
      - "127.0.0.1:$PREVIEW_DB_PORT:5432"
    volumes:
      - preview-data:/var/lib/postgresql/data
    healthcheck:
      test: ["CMD-SHELL", "pg_isready -U $DB_USER -d $DB_NAME"]
      interval: 2s
      timeout: 5s
      retries: 30
  build:
    image: pgvector/pgvector:pg17
    environment:
      POSTGRES_DB: dearby_server_test
      POSTGRES_USER: dearby_server_test
      POSTGRES_PASSWORD: dearby_server_test
    ports:
      - "127.0.0.1:$BUILD_DB_PORT:5432"
    tmpfs:
      - /var/lib/postgresql/data
    healthcheck:
      test: ["CMD-SHELL", "pg_isready -U dearby_server_test -d dearby_server_test"]
      interval: 2s
      timeout: 5s
      retries: 30
volumes:
  preview-data:
EOF
compose() { docker compose -p "$PROJECT" -f "$COMPOSE_FILE" "$@"; }

port_busy() { lsof -nP -iTCP:"$1" -sTCP:LISTEN >/dev/null 2>&1; }
if [ -z "$(compose ps -q 2>/dev/null)" ]; then
  for p in "$PREVIEW_DB_PORT" "$BUILD_DB_PORT"; do
    if port_busy "$p"; then echo "포트 $p 가 이미 쓰이고 있습니다. PREVIEW_DB_PORT · BUILD_DB_PORT 로 다른 57xx 포트를 주세요." >&2; exit 1; fi
  done
fi
[ "$RESET" = 1 ] && { echo; echo "미리 보기 DB를 비웁니다(--reset)"; compose down -v >/dev/null 2>&1 || true; }
echo; echo "== 미리 보기 DB 띄우기 (127.0.0.1:$PREVIEW_DB_PORT) =="
compose up -d --wait preview build

SRC="$FOLDER/build-src"
echo; echo "== main 코드 빌드 =="
if [ "${SKIP_FETCH:-0}" != 1 ]; then git -C "$SERVER_DIR" fetch -q origin; fi
COMMIT="$(git -C "$SERVER_DIR" rev-parse --verify "$SOURCE_REF^{commit}")"
rm -rf "$SRC" && mkdir -p "$SRC"
git -C "$SERVER_DIR" archive "$COMMIT" | tar -x -C "$SRC"
echo "빌드한 커밋: ${COMMIT:0:9} ($SOURCE_REF)"
(cd "$SRC" && TEST_DB_PORT="$BUILD_DB_PORT" ./gradlew --console=plain -q bootJar) >"$FOLDER/logs/build.log" 2>&1 || {
  echo "빌드 실패. 로그: $FOLDER/logs/build.log" >&2; tail -20 "$FOLDER/logs/build.log" >&2; exit 1; }
JAR="$SRC/build/libs/app.jar"

# 6. 가져오기. 순서가 중요하다(PR #186): universities → departments-api(또는 departments), companies → business-groups
mask() { sed -E 's/((key|KEY|serviceKey|ServiceKey|crtfc_key)=)[^&[:space:]"]+/\1***/g'; }
run() { # 출처 이름, 인자… (키는 jar에 넘기지 않는다: 바깥 호출은 도우미가 한다)
  local source="$1"; shift
  local log="$FOLDER/logs/$source.log" code=0
  echo "-- $source"
  (
    cd "$FOLDER" # 이 폴더에 .env.local이 없어 로컬 설정 파일을 읽지 않는다
    unset OPENDART_API_KEY NEIS_API_KEY DATA_GO_KR_SERVICE_KEY
    DB_HOST=127.0.0.1 DB_PORT="$PREVIEW_DB_PORT" DB_NAME="$DB_NAME" DB_USERNAME="$DB_USER" DB_PASSWORD="$DB_PASSWORD" \
      JWT_KEY_PATH="$FOLDER/preview-db/jwt.pem" JWT_ISSUER=http://localhost \
      java -jar "$JAR" --server.port=0 --dearby.import.source="$source" "$@"
  ) 2>&1 | mask >"$log" || code=${PIPESTATUS[0]}
  local done_line
  done_line="$(grep -E "Import $source (done|failed)" "$log" | tail -1 | sed -E 's/^.*(Import )/\1/' || true)"
  if [ "$code" = 0 ] && [ -n "$done_line" ]; then
    note "$source: ${done_line#Import "$source" done: }"
  else
    note "$source: 실패(종료 코드 $code) ${done_line:-로그 $log}"
  fi
}
skip() { echo "-- $1 건너뜀: $2"; note "$1: 건너뜀($2)"; }

echo; echo "== 가져오기 =="
if [ -f "$UNIVERSITIES" ]; then
  if [ -f "$DEPARTMENTS" ]; then
    run universities --dearby.import.file="$UNIVERSITIES" --dearby.import.departments-file="$DEPARTMENTS"
  else
    run universities --dearby.import.file="$UNIVERSITIES"
  fi
else
  skip universities "universities.xlsx 없음"
fi
# 학과는 대교협 학과정보를 먼저 쓴다. 대학알리미 XLSX와 함께 돌리면 같은 학과가 둘 생긴다(학과 식별 번호를 만드는 이름이 다르다)
if [ -f "$UNIVERSITIES" ] && [ "$KCUE_OK" = 1 ]; then
  run departments-api --dearby.import.file="$FOLDER/kcue/departments-merged.xml" --dearby.import.universities-file="$UNIVERSITIES"
elif [ -f "$UNIVERSITIES" ] && [ -f "$DEPARTMENTS" ]; then
  run departments --dearby.import.file="$DEPARTMENTS"
else
  skip departments "universities.xlsx와 대교협 학과정보(kcue) 또는 departments.xlsx가 필요"
fi
run seed
if [ "$NEIS_OK" = 1 ]; then
  if [ -f "$LOCATIONS" ]; then
    run schools --dearby.import.file="$(cat "$FOLDER/neis/files.list")" --dearby.import.locations-file="$LOCATIONS"
  else
    run schools --dearby.import.file="$(cat "$FOLDER/neis/files.list")" # 좌표 파일 없이 NEIS만
    note "schools: school-locations.csv가 없어 좌표 없이 넣음"
  fi
else
  skip schools "NEIS 내려받기 없음"
fi
if [ "$DART_OK" = 1 ]; then
  run companies --dearby.import.file="$FOLDER/corpCode-ready.xml" --dearby.import.companies-dir="$FOLDER/dart-companies"
else
  skip companies "OpenDART 내려받기 없음"
fi
if [ "$GROUPS_OK" = 1 ]; then
  run business-groups --dearby.import.file="$(cat "$FOLDER/ftc/groups.list")" \
    --dearby.import.affiliates-file="$(cat "$FOLDER/ftc/affiliates.list")"
else
  skip business-groups "공정위 내려받기 없음"
fi
if [ "$AGENCIES_OK" = 1 ]; then
  run agencies --dearby.import.file="$(cat "$FOLDER/stanorg/files.list")"
else
  skip agencies "행정표준코드 내려받기 없음"
fi

# 7. 결과
FAILED=0
for line in "${SUMMARY[@]}"; do case "$line" in *실패*) FAILED=1 ;; esac; done
psql_q() { compose exec -T preview psql -U "$DB_USER" -d "$DB_NAME" -X -A -t -F ' | ' -c "$1"; }
echo; echo "== 출처별 결과(넣은 · 고친 · 그대로 · 건너뜀 · 오류) =="
printf '%s\n' "${SUMMARY[@]}"
echo; echo "== 종류별 조직 수 =="
psql_q "select coalesce(kind, '(미정)') || coalesce(' · ' || school_unit, ''), count(*) from organizations group by kind, school_unit order by 1"
echo; echo "== 예시: 학교 › 단과대학 › 학과 사슬 3개 =="
psql_q "select s.name || ' › ' || c.name || ' › ' || d.name from organizations d join organizations c on c.id = d.parent_id join organizations s on s.id = c.parent_id where d.school_unit = 'DEPARTMENT' and c.school_unit = 'COLLEGE' order by s.name, c.name, d.name limit 3"
echo; echo "== 예시: 대학원 › 학과 3개 =="
psql_q "select coalesce(s.name || ' › ', '') || g.name || ' › ' || d.name from organizations d join organizations g on g.id = d.parent_id left join organizations s on s.id = g.parent_id where d.school_unit = 'DEPARTMENT' and g.name like '%대학원' order by g.name, d.name limit 3"
echo; echo "== 예시: 회사 5개와 그룹 연결 2개 =="
psql_q "select name || coalesce(' (' || homepage_domain || ')', '') from organizations where kind = 'COMPANY' and not exists (select 1 from organizations x where x.parent_id = organizations.id) order by name limit 5"
psql_q "select c.name || ' › 그룹 ' || g.name from organizations c join organizations g on g.id = c.parent_id where c.kind = 'COMPANY' order by g.name, c.name limit 2"
echo; echo "== 예시: 기관 사슬 2개 =="
psql_q "select coalesce(g.name || ' › ', '') || o.name from organizations o left join organizations g on g.id = o.parent_id where o.kind = 'GOVERNMENT' and o.parent_id is not null order by o.name limit 2"

echo
cat <<EOF
== IntelliJ에서 미리 보기 DB 보기(PostgreSQL) ==
  호스트: 127.0.0.1   포트: $PREVIEW_DB_PORT   DB: $DB_NAME   사용자: $DB_USER   비밀번호: $DB_PASSWORD(로컬 미리 보기용 고정값)
  로그: $FOLDER/logs/   다시 돌리면 같은 결과입니다(--reset은 DB를 비우고 처음부터)
  끄기: docker compose -p $PROJECT -f $COMPOSE_FILE down   (데이터까지 지우려면 -v)

== 운영에 넣기(실행하지 않습니다. 결과를 확인하고 승인한 뒤 README "조직 가져오기"의 운영 명령으로) ==
  cd ~/.dearby-server-deploy && docker compose -f compose.prod.yaml --env-file .env.production run --rm -v $FOLDER:/import app --server.port=0 --dearby.import.source=<출처> …
  (출처마다 위 순서로, 파일 경로는 /import/… 이고 companies-dir 는 /import/dart-companies 처럼 쓰기가 되는 폴더여야 하므로 :ro 없이 마운트합니다)
EOF
[ "$FAILED" = 0 ] || { echo; echo "실패한 출처가 있습니다. 위 결과와 로그를 확인하세요." >&2; exit 1; }
