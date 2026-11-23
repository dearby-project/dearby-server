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

WORKDIR /app
COPY --chown=collector:collector build/libs/collector.jar collector.jar
USER collector
ENTRYPOINT ["java", "-jar", "/app/collector.jar"]
