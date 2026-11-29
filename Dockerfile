# syntax=docker/dockerfile:1.7
#
# SlotWise production image (multi-stage).
#
#   stage "build"    JDK 25 + the Maven wrapper: compile, package, split the Spring Boot jar into layers.
#   stage "runtime"  minimal JRE 25 (Alpine), non-root user, no build tools, no sources, no secrets.
#
# Build:   docker build -t slotwise:local .
# Run:     see docker-compose.prod.yml (the app needs PostgreSQL and SLOTWISE_DB_* environment variables)
# Docs:    docs/deployment.md
#
# Nothing secret is built into the image: the database URL, user and password are read from the environment at start-up.
# The image does not contain .tools/, the portable PostgreSQL, demo data, tests, docs or .env files (see .dockerignore).

ARG JDK_IMAGE=eclipse-temurin:25-jdk
ARG JRE_IMAGE=eclipse-temurin:25-jre-alpine

# ---------------------------------------------------------------------------------------------- build
FROM ${JDK_IMAGE} AS build
WORKDIR /workspace

# 1) Maven wrapper + pom: this layer, and the dependency download below, are reused until pom.xml changes.
#    "sh ./mvnw" and the CR strip make the build independent of file modes and line endings of the checkout.
COPY mvnw ./
COPY .mvn .mvn
COPY pom.xml ./
RUN sed -i 's/\r$//' mvnw
RUN --mount=type=cache,target=/root/.m2 sh ./mvnw -B -ntp dependency:go-offline

# 2) Sources (tests are built and run in CI, not in the image build: -Dmaven.test.skip skips test compilation too).
COPY src/main src/main
RUN --mount=type=cache,target=/root/.m2 sh ./mvnw -B -ntp -Dmaven.test.skip=true package \
 && java -Djarmode=tools -jar target/slotwise-*.jar extract --layers --launcher --destination /extracted

# --------------------------------------------------------------------------------------------- runtime
FROM ${JRE_IMAGE} AS runtime

ARG VERSION=0.1.0-SNAPSHOT
ARG REVISION=unknown
LABEL org.opencontainers.image.title="SlotWise" \
      org.opencontainers.image.description="Multi-tenant resource reservation and queue management platform" \
      org.opencontainers.image.version="${VERSION}" \
      org.opencontainers.image.revision="${REVISION}" \
      org.opencontainers.image.licenses="UNLICENSED"

# A fixed, unprivileged user: no shell login, no home directory contents, no write access to the application files.
RUN addgroup -g 10001 -S slotwise \
 && adduser -u 10001 -S -G slotwise -h /app -s /sbin/nologin slotwise
WORKDIR /app

# Layers ordered from least to most frequently changing, so a code-only change re-uploads only the last layer.
COPY --from=build /extracted/dependencies/ ./
COPY --from=build /extracted/spring-boot-loader/ ./
COPY --from=build /extracted/snapshot-dependencies/ ./
COPY --from=build /extracted/application/ ./

# Sensible container defaults. Every value can be overridden at "docker run" / in Compose.
#  - the "prod" profile: Secure session cookies, Swagger/OpenAPI off, refuses a weak or placeholder DB password
#  - Flyway still migrates the database at start-up (spring.flyway.enabled=true in application.yml)
#  - SLOTWISE_DB_URL / SLOTWISE_DB_USER / SLOTWISE_DB_PASSWORD are deliberately NOT set here
ENV SPRING_PROFILES_ACTIVE=prod \
    SLOTWISE_PORT=8080

EXPOSE 8080
USER 10001:10001

# Ready = application state AND a working database connection (management.endpoint.health.group.readiness).
# busybox wget exits non-zero on any non-2xx answer, so a database outage makes the container "unhealthy".
HEALTHCHECK --interval=15s --timeout=5s --start-period=60s --retries=5 \
  CMD wget -q -O /dev/null "http://127.0.0.1:${SLOTWISE_PORT}/actuator/health/readiness" || exit 1

# Exec form: the JVM is PID 1 and receives SIGTERM directly, which triggers Spring Boot's graceful shutdown
# (server.shutdown=graceful, spring.lifecycle.timeout-per-shutdown-phase=30s). Extra JVM options: JAVA_TOOL_OPTIONS.
STOPSIGNAL SIGTERM
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75.0", "-XX:+ExitOnOutOfMemoryError", "-Dfile.encoding=UTF-8", \
            "org.springframework.boot.loader.launch.JarLauncher"]
