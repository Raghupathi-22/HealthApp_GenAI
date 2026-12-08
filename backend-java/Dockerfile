# syntax=docker/dockerfile:1.6
# ---------------------------------------------------------------------------
# HealthAI Platform - Java API (Spring Boot 3.3 / Java 21)
# Stage 1: build with Maven, Stage 2: extract Spring Boot layers, Stage 3: slim JRE runtime
# ---------------------------------------------------------------------------

FROM maven:3.10.0-eclipse-temurin-27 AS build
WORKDIR /workspace
# Resolve dependencies first so they are cached independently of source changes
COPY pom.xml .
RUN --mount=type=cache,target=/root/.m2 mvn -B -q dependency:go-offline
COPY src ./src
RUN --mount=type=cache,target=/root/.m2 mvn -B -q package -DskipTests \
    && cp target/healthai-backend.jar /workspace/application.jar

FROM eclipse-temurin:21-jre-alpine AS layers
WORKDIR /layers
COPY --from=build /workspace/application.jar application.jar
RUN java -Djarmode=tools -jar application.jar extract --layers --launcher --destination extracted

FROM eclipse-temurin:21-jre-alpine
LABEL org.opencontainers.image.title="healthai-backend-java" \
      org.opencontainers.image.description="HealthAI Platform core REST API" \
      org.opencontainers.image.vendor="HealthAI"

RUN addgroup -S -g 10001 healthai \
    && adduser -S -u 10001 -G healthai -h /app healthai \
    && mkdir -p /data/uploads \
    && chown -R healthai:healthai /data

WORKDIR /app
COPY --from=layers --chown=healthai:healthai /layers/extracted/dependencies/ ./
COPY --from=layers --chown=healthai:healthai /layers/extracted/spring-boot-loader/ ./
COPY --from=layers --chown=healthai:healthai /layers/extracted/snapshot-dependencies/ ./
COPY --from=layers --chown=healthai:healthai /layers/extracted/application/ ./

ENV JAVA_OPTS="-XX:+UseContainerSupport -XX:MaxRAMPercentage=75.0 -XX:InitialRAMPercentage=50.0 -XX:+ExitOnOutOfMemoryError -XX:+UseG1GC -Djava.security.egd=file:/dev/./urandom -Dfile.encoding=UTF-8" \
    STORAGE_LOCAL_DIR=/data/uploads \
    SERVER_PORT=8080

USER 10001:10001
EXPOSE 8080
VOLUME ["/data/uploads"]

HEALTHCHECK --interval=30s --timeout=5s --start-period=60s --retries=3 \
  CMD wget -qO- http://localhost:8080/actuator/health/liveness | grep -q '"UP"' || exit 1

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS org.springframework.boot.loader.launch.JarLauncher"]
