# =============================================================================
# Multi-stage build for the Courier API.
# Build context is this directory (backend/).
# =============================================================================

# Which stage the jar comes from: build (default: built here) or prebuilt (see Stage 1b).
ARG JAR_SOURCE=build

# --- Stage 1: build ----------------------------------------------------------
FROM maven:3.9-eclipse-temurin-21 AS build

WORKDIR /build

# Dependencies are resolved in their own layer so that a source-only change does
# not re-download the whole repository on every build.
COPY pom.xml .
RUN mvn -B dependency:go-offline

COPY src ./src
RUN mvn -B clean package -DskipTests

# --- Stage 1b: a jar built before `docker build` (the release workflow) -------
# The release workflow builds the jar with its cached Maven repository, then passes JAR_SOURCE=prebuilt: the image then
# downloads nothing from Maven Central, which rate-limits (HTTP 429) shared CI runners. Stage 1 is then never run.
FROM scratch AS prebuilt
WORKDIR /build
COPY target/*.jar target/

FROM ${JAR_SOURCE} AS jar

# --- Stage 2: runtime --------------------------------------------------------
FROM eclipse-temurin:21-jre-alpine AS runtime

# Non-root. A container escape should not land on uid 0.
RUN addgroup -S courier && adduser -S courier -G courier

WORKDIR /app
COPY --from=jar --chown=courier:courier /build/target/*.jar app.jar

USER courier
EXPOSE 8080

ENV JAVA_OPTS="-XX:MaxRAMPercentage=75.0 -XX:InitialRAMPercentage=50.0 -XX:+UseG1GC -XX:+ExitOnOutOfMemoryError -Djava.security.egd=file:/dev/./urandom"
ENV SPRING_PROFILES_ACTIVE=dev

# MaxRAMPercentage rather than a fixed -Xmx: the JVM then respects whatever the
# orchestrator gives the container instead of guessing.
# ExitOnOutOfMemoryError: a heap-exhausted JVM should die and be restarted, not
# limp along failing every request.

HEALTHCHECK --interval=30s --timeout=3s --start-period=60s --retries=3 \
    CMD wget -qO- http://localhost:8080/actuator/health/liveness || exit 1

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar app.jar"]
