# Build context: backend/  (the service build includes ../platform-commons as a composite build)
#   docker build -f backend/Gateway/Dockerfile -t nexlify/gateway backend
# ==============================================================================
# Build Stage
# ==============================================================================
FROM eclipse-temurin:25-jdk-noble AS builder

WORKDIR /workspace
COPY platform-commons platform-commons
COPY Gateway/gradlew Gateway/build.gradle Gateway/settings.gradle Gateway/
COPY Gateway/gradle Gateway/gradle
WORKDIR /workspace/Gateway
RUN chmod +x ./gradlew && ./gradlew dependencies --no-daemon -q > /dev/null || true

COPY Gateway/src src
RUN ./gradlew bootJar --no-daemon -x test

# ==============================================================================
# Runtime Stage
# ==============================================================================
FROM eclipse-temurin:25-jre-noble

WORKDIR /app
RUN groupadd -r spring --gid=10001 && \
    useradd -r -g spring --uid=10001 -d /app -s /sbin/nologin spring && \
    chown -R spring:spring /app
USER 10001:10001

COPY --from=builder --chown=spring:spring /workspace/Gateway/build/libs/*.jar app.jar

ENV JAVA_OPTS="-XX:+UseZGC -XX:MaxRAMPercentage=75.0 -XX:+ExitOnOutOfMemoryError"

EXPOSE 8090
# Liveness/readiness are probed by Kubernetes (/actuator/health/liveness|readiness); the JRE image has no curl/wget.
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar app.jar"]
