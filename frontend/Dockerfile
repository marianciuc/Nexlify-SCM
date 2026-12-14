# ==============================================================================
# Build Stage
#   docker build --build-arg VITE_API_URL=https://api.example.test -t nexlify/frontend frontend
# ==============================================================================
FROM node:22-alpine AS builder

WORKDIR /app
RUN corepack enable && corepack prepare pnpm@12.3.4 --activate

COPY package.json pnpm-lock.yaml pnpm-workspace.yaml .npmrc ./
RUN pnpm install --frozen-lockfile

COPY . .

# Vite inlines VITE_* at build time, so the API base URL is a build argument.
ARG VITE_API_URL=http://localhost:8090
ARG VITE_FIXTURES=false
# SSO entry point (Keycloak public URL, ADR-005): k3d stand = http://auth.nexlify.localhost
ARG VITE_KEYCLOAK_URL=http://localhost:9090
ENV VITE_API_URL=${VITE_API_URL} VITE_FIXTURES=${VITE_FIXTURES} VITE_KEYCLOAK_URL=${VITE_KEYCLOAK_URL}
# `build` already runs validate:locale and generate:locale-types.
RUN pnpm build

# ==============================================================================
# Production Stage: unprivileged nginx (uid 101) on :8080 (note 19)
# ==============================================================================
FROM nginxinc/nginx-unprivileged:1.27-alpine

# Base image lags Alpine security fixes (Trivy CRITICAL: brotli-libs, libcrypto3); patch at build, then drop root.
USER root
RUN apk upgrade --no-cache
USER 101

# CSP origins are rendered at container start (nginx.conf is an envsubst template, docker/10-nexlify-csp.envsh):
# defaults = the URLs the bundle was built with; override with -e NEXLIFY_API_URL / NEXLIFY_KEYCLOAK_URL.
ARG VITE_API_URL=http://localhost:8090
ARG VITE_KEYCLOAK_URL=http://localhost:9090
ENV NEXLIFY_API_URL=${VITE_API_URL} NEXLIFY_KEYCLOAK_URL=${VITE_KEYCLOAK_URL} NGINX_ENVSUBST_FILTER=^NEXLIFY_CSP_

# The stock default.conf is removed so a failed template render cannot fall back to a server without our headers.
RUN rm -f /etc/nginx/conf.d/default.conf
COPY nginx.conf /etc/nginx/templates/default.conf.template
COPY --chmod=0755 docker/10-nexlify-csp.envsh /docker-entrypoint.d/10-nexlify-csp.envsh
COPY --from=builder /app/dist /usr/share/nginx/html

EXPOSE 8080

HEALTHCHECK --interval=30s --timeout=3s --retries=3 \
  CMD wget --no-verbose --tries=1 --spider http://localhost:8080/healthz || exit 1

CMD ["nginx", "-g", "daemon off;"]
