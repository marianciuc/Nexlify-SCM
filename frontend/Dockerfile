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

COPY nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=builder /app/dist /usr/share/nginx/html

EXPOSE 8080

HEALTHCHECK --interval=30s --timeout=3s --retries=3 \
  CMD wget --no-verbose --tries=1 --spider http://localhost:8080/healthz || exit 1

CMD ["nginx", "-g", "daemon off;"]
