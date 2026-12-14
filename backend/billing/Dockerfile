# Build context: backend/  (the service build includes ../platform-commons as a composite build)
#   docker build -f backend/billing/Dockerfile -t nexlify/billing backend
# ==============================================================================
# Build Stage
# ==============================================================================
FROM eclipse-temurin:25-jdk-noble AS builder

WORKDIR /workspace
COPY platform-commons platform-commons
COPY billing/gradlew billing/build.gradle billing/settings.gradle billing/
COPY billing/gradle billing/gradle
WORKDIR /workspace/billing
RUN --mount=type=cache,id=nexlify-gradle,target=/root/.gradle chmod +x ./gradlew && ./gradlew dependencies --no-daemon -q > /dev/null || true

COPY billing/src src
RUN --mount=type=cache,id=nexlify-gradle,target=/root/.gradle ./gradlew bootJar --no-daemon -x test

# ==============================================================================
# Runtime Stage
# ==============================================================================
FROM eclipse-temurin:25-jre-noble

WORKDIR /app
RUN groupadd -r spring --gid=10001 && \
    useradd -r -g spring --uid=10001 -d /app -s /sbin/nologin spring && \
    chown -R spring:spring /app
USER 10001:10001

COPY --from=builder --chown=spring:spring /workspace/billing/build/libs/*.jar app.jar

ENV JAVA_OPTS="-XX:+UseZGC -XX:MaxRAMPercentage=75.0 -XX:+ExitOnOutOfMemoryError"

EXPOSE 8085
# Liveness/readiness are probed by Kubernetes (/actuator/health/liveness|readiness); the JRE image has no curl/wget.
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar app.jar"]
