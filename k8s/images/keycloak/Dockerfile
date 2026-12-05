# Pre-built (optimized) Keycloak for the k3d stand: the build-time options below are baked in, so the pod runs
# `start --optimized` and skips the Quarkus re-augmentation that plain `start` repeats on every container start
# (minutes of CPU and ~0.5 GiB extra peak memory on a laptop). Keep the options in sync with
# base/infra/keycloak/deployment.yaml.
# The Nexlify login theme (Configuration/keycloak/themes, also mounted by the dev compose) comes in through the named
# build context `themes`; bump the image tag in k8s/overlays/*/kustomization.yaml when the theme changes.
#   docker build --build-context themes=Configuration/keycloak/themes -t localhost:5111/keycloak:<tag> k8s/images/keycloak
FROM quay.io/keycloak/keycloak:26.0.0 AS builder
ENV KC_DB=postgres KC_HEALTH_ENABLED=true KC_METRICS_ENABLED=true
RUN /opt/keycloak/bin/kc.sh build

FROM quay.io/keycloak/keycloak:26.0.0
COPY --from=builder /opt/keycloak/ /opt/keycloak/
COPY --from=themes --chown=1000:0 nexlify /opt/keycloak/themes/nexlify
# The base image already runs as uid 1000; stated explicitly for the Trivy fs gate (DS-0002).
USER 1000
