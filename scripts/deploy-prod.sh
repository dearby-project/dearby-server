#!/bin/bash
# 운영 배포(README "운영 배포", #85): 운영 DB를 백업하고, 배포 폴더를 넘겨받은 커밋으로 옮겨 jar를 만들고 다시 띄운 뒤 바깥 주소로 확인한다.
# GitHub Actions(deploy.yml)의 self-hosted 러너가 부르고, 이 Mac에서 손으로 불러도 된다: scripts/deploy-prod.sh [커밋]
# 비밀 값은 배포 폴더의 .env.production에만 있다. 이 스크립트는 그 가운데 DB 이름과 사용자 이름만 읽고 아무것도 출력하지 않는다.
# 어느 단계든 실패하면 멈춘다. 백업은 Git 작업 폴더 밖 ~/.dearby-server-backups에 두고 만든 지 30일 지난 것은 지운다(#167)
set -euo pipefail

DEPLOY="${DEARBY_DEPLOY_DIR:-$HOME/.dearby-server-deploy}"
BACKUPS="${DEARBY_BACKUP_DIR:-$HOME/.dearby-server-backups}"
ENV_FILE="$DEPLOY/.env.production"
API=https://api.dearby.wid.io.kr
BUILD_DB_PORT=15585 # 배포 빌드 전용. 담당들의 확인용 DB(55xx · 56xx)와 CI(55435)를 피한다

cd "$DEPLOY"
# 러너(launchd)에는 이 Mac 사용자의 Git 자격(키체인)이 없다. 워크플로가 넘긴 토큰(GH_TOKEN, 읽기 전용 · 그 실행 동안만 유효)이 있으면
# 이번 fetch에만 쓴다(설정에 남기지 않는다). 손으로 부를 때는 토큰 없이 평소 자격으로 받는다
if [ -n "${GH_TOKEN:-}" ]; then
  auth="AUTHORIZATION: basic $(printf 'x-access-token:%s' "$GH_TOKEN" | base64)"
  git -c "http.https://github.com/.extraheader=$auth" fetch -q origin
else
  git fetch -q origin
fi
commit="$(git rev-parse --verify "${1:-origin/main}^{commit}")"
# main에 들어간 커밋만 배포한다
git merge-base --is-ancestor "$commit" origin/main || {
  echo "main에 없는 커밋은 배포하지 않습니다: $commit" >&2
  exit 1
}

# 마이그레이션이 함께 적용될 수 있으므로 늘 먼저 백업한다
env_value() { grep -E "^$1=" "$ENV_FILE" | tail -1 | cut -d= -f2-; }
mkdir -p "$BACKUPS"
chmod 700 "$BACKUPS"
backup="$BACKUPS/prod-$(date +%Y%m%d-%H%M%S).sql.gz"
docker exec dearby-server-prod-postgres-1 \
  pg_dump -U "$(env_value DB_USERNAME)" -d "$(env_value DB_NAME)" --no-owner | gzip >"$backup"
chmod 600 "$backup"
echo "백업: $backup ($(du -h "$backup" | cut -f1))"
# 이번 백업을 만든 뒤 수정 시각이 30일 지난 백업을 지운다. 방금 만든 백업이 늘 가장 최근이라 하나는 남는다
find "$BACKUPS" -maxdepth 1 -name 'prod-*.sql.gz' -mtime +30 -print -delete

git checkout -q --detach "$commit"
echo "배포할 커밋: $(git log --oneline -1)"

# jOOQ 코드 생성용 임시 DB(빌드에만 쓰고 지운다). 지난번 실패로 남은 것이 있으면 먼저 지운다
build_db() { TEST_DB_PORT=$BUILD_DB_PORT docker compose -p dearby-server-deploy-build "$@"; }
build_db down
trap 'build_db down' EXIT
build_db up -d --wait postgres-test
TEST_DB_PORT=$BUILD_DB_PORT ./gradlew bootJar --no-daemon -q
build_db down
trap - EXIT

echo "배포 시작 $(date '+%H:%M:%S')"
docker compose -f compose.prod.yaml --env-file "$ENV_FILE" up -d --build --wait
echo "배포 끝 $(date '+%H:%M:%S')"

# 바깥 주소로 확인한다. 기대한 상태 코드가 아니면 실패로 끝낸다(앱이 막 뜬 직후라 몇 번 다시 본다)
check() {
  local path=$1 want=$2 got=
  for _ in 1 2 3 4 5 6; do
    got="$(curl -s -o /dev/null -w '%{http_code}' --max-time 10 "$API$path" || true)"
    [ "$got" = "$want" ] && break
    sleep 5
  done
  echo "$path → $got (기대 $want)"
  [ "$got" = "$want" ]
}
docker logs dearby-server-prod-app-1 2>&1 |
  grep -E "Successfully applied|Schema .* is up to date|Started" | tail -3 || true
# 로그인 redirect URI 허용 목록과, 모양이 틀려 뺀 WEB_ORIGIN · ADMIN_ORIGIN의 WARN(#217). 배포는 실패시키지 않으니 여기서 본다
docker logs dearby-server-prod-app-1 2>&1 | grep -E "redirect URIs|origin 모양이 아니라" || true
check /v1/organizations 200
check /v1/users/me 401
check /v1/profiles/no-such-handle 404
