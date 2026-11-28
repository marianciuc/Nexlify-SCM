# Pre-built (optimized) Keycloak for the k3d stand: the build-time options below are baked in, so the pod runs
# `start --optimized` and skips the Quarkus re-augmentation that plain `start` repeats on every container start
# (minutes of CPU and ~0.5 GiB extra peak memory on a laptop). Keep the options in sync with
# base/infra/keycloak/deployment.yaml.
#   docker build -t localhost:5111/keycloak:26.0.0-nexlify k8s/images/keycloak && docker push localhost:5111/keycloak:26.0.0-nexlify
FROM quay.io/keycloak/keycloak:26.0.0 AS builder
ENV KC_DB=postgres KC_HEALTH_ENABLED=true KC_METRICS_ENABLED=true
RUN /opt/keycloak/bin/kc.sh build

FROM quay.io/keycloak/keycloak:26.0.0
COPY --from=builder /opt/keycloak/ /opt/keycloak/
# The base image already runs as uid 1000; stated explicitly for the Trivy fs gate (DS-0002).
USER 1000
