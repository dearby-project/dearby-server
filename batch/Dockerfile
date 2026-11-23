# 수집 배치 실행 이미지(docs/api/collection.md "배치"). 빌드 맥락은 batch/이고 jar는 호스트에서 `./gradlew bootJar`로 먼저 만든다(루트 Dockerfile과 같은 방식)
FROM eclipse-temurin:25-jre-noble

# 수집 에이전트를 돌리는 Claude Code CLI. 판을 고정한다(올릴 때 --max-turns · --system-prompt-file · --mcp-config · --max-budget-usd ·
# --tools · --setting-sources를 다시 확인한다). Node.js는 공식 node 이미지에서 가져온다
ARG CLAUDE_CODE_VERSION=2.1.323
COPY --from=node:24-bookworm-slim /usr/local/bin/node /usr/local/bin/node
COPY --from=node:24-bookworm-slim /usr/local/lib/node_modules /usr/local/lib/node_modules
RUN ln -s ../lib/node_modules/npm/bin/npm-cli.js /usr/local/bin/npm \
    && npm install -g "@anthropic-ai/claude-code@${CLAUDE_CODE_VERSION}" \
    && npm cache clean --force \
    && useradd --system --uid 10001 --create-home --home-dir /home/collector collector

# 브라우저 렌더링(docs/api/collection.md "브라우저 렌더링")용 chrome-headless-shell. 기본(false)은 넣지 않는다(이미지가 수백 MB 늘고
# 실행 메모리도 늘어서). true면 Node.js에 딸린 npm exec로 Playwright CLI(고정 판)를 불러 이 플랫폼(amd64 · arm64)의 headless shell과 apt 의존 패키지를
# 설치하고 /usr/local/bin/chrome-headless-shell로 잇는다. 배치는 Playwright 라이브러리를 쓰지 않고 DevTools 프로토콜로 직접 부른다.
# 켜는 것은 실행 때의 COLLECTION_RENDER_ENABLED=true다(브라우저가 없으면 렌더링만 꺼진 채로 뜬다)
ARG INSTALL_BROWSER=false
ARG PLAYWRIGHT_VERSION=1.52.0
RUN if [ "$INSTALL_BROWSER" = "true" ]; then \
        PLAYWRIGHT_BROWSERS_PATH=/opt/browser npm exec --yes --package="playwright@${PLAYWRIGHT_VERSION}" -- playwright install --with-deps --only-shell chromium \
        && ln -s "$(find /opt/browser -type f -name headless_shell | head -n 1)" /usr/local/bin/chrome-headless-shell \
        && chmod -R a+rX /opt/browser \
        && /usr/local/bin/chrome-headless-shell --version \
        && rm -rf /var/lib/apt/lists/* /root/.npm /root/.cache; \
    fi

WORKDIR /app
COPY --chown=collector:collector build/libs/collector.jar collector.jar
USER collector
ENTRYPOINT ["java", "-jar", "/app/collector.jar"]
