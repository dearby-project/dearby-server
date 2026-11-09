# 운영 실행 이미지(README "운영 배포"). jOOQ 코드 생성에 DB가 필요해서 jar는 호스트에서 `./gradlew bootJar`로 먼저 만들고 여기서는 담기만 한다
FROM eclipse-temurin:25-jre

RUN useradd --system --uid 10001 --home-dir /app dearby
WORKDIR /app
COPY --chown=dearby:dearby build/libs/app.jar app.jar
USER dearby

EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
