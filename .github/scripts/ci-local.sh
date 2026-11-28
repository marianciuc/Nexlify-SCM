#!/usr/bin/env bash
# Run the jobs of .github/workflows/ci.yml on a developer machine (no GitHub runner needed).
#
#   .github/scripts/ci-local.sh                 # all jobs
#   .github/scripts/ci-local.sh gitleaks k8s    # selected jobs: gitleaks actionlint frontend backend k8s images
#
# Requires: gitleaks, actionlint, kubeconform, kubectl, promtool, docker, corepack (Node), JDKs of the Gradle toolchains.
# Trivy runs from its official image (aquasec/trivy, same version as CI), so it needs no local install.
# Logs: .ci-local/<job>.log; exit code 1 if any job fails.
set -uo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
cd "$ROOT"
LOGS="$ROOT/.ci-local"
mkdir -p "$LOGS"
TRIVY_VERSION="$(sed -n 's/^  TRIVY_VERSION: //p' .github/workflows/ci.yml)"
SERVICES=(platform-commons Gateway users orders inventory billing logistic notification rfq analytics integration)
IMAGES=(Gateway users orders inventory logistic billing notification analytics rfq integration)

JOBS=("$@")
[[ ${#JOBS[@]} -eq 0 ]] && JOBS=(gitleaks actionlint frontend backend k8s images)
failed=()

run() { # run <job> <command...>
  local job="$1"; shift
  printf '%-11s ... ' "$job"
  if (cd "$ROOT" && "$@") >"$LOGS/$job.log" 2>&1; then echo ok; else echo "FAIL (see .ci-local/$job.log)"; failed+=("$job"); fi
}

job_gitleaks() { gitleaks git --config .gitleaks.toml --redact --exit-code 1 .; }

job_actionlint() { actionlint; }

job_frontend() {
  # package.json scripts call plain `pnpm`: expose corepack's shim without a global install
  mkdir -p "$LOGS/bin" && corepack enable --install-directory "$LOGS/bin" pnpm && export PATH="$LOGS/bin:$PATH"
  cd frontend && corepack pnpm install --frozen-lockfile && corepack pnpm typecheck && corepack pnpm lint \
    && corepack pnpm test && corepack pnpm build
}

job_backend() {
  local s
  for s in "${SERVICES[@]}"; do
    echo "== $s"
    (cd "backend/$s" && ./gradlew check jacocoTestReport jacocoTestCoverageVerification --no-daemon -q) || return 1
  done
}

job_k8s() {
  local o
  for o in local local-lite; do
    echo "== $o"
    bash k8s/scripts/prepare.sh "$o" || return 1
    kubectl kustomize "k8s/overlays/$o" > "$LOGS/rendered-$o.yaml" || return 1
    kubeconform -strict -summary -kubernetes-version 1.31.0 -schema-location default \
      -schema-location 'https://raw.githubusercontent.com/datreeio/CRDs-catalog/main/{{.Group}}/{{.ResourceKind}}_{{.ResourceAPIVersion}}.json' \
      "$LOGS/rendered-$o.yaml" || return 1
  done
  promtool check rules k8s/components/monitoring/files/alert-rules.yml || return 1
  promtool test rules k8s/components/monitoring/files/alert-rules.test.yml || return 1
}

job_images() {
  # like the CI matrix (fail-fast: false): build and scan every image, then report all failures
  local i name bad=()
  for i in "${IMAGES[@]}" frontend; do
    name="$(echo "$i" | tr '[:upper:]' '[:lower:]')"
    echo "== build $name"
    if [[ "$i" == frontend ]]; then
      docker build -q -t "nexlify/$name:ci-local" -f frontend/Dockerfile frontend || { bad+=("$name:build"); continue; }
    else
      docker build -q -t "nexlify/$name:ci-local" -f "backend/$i/Dockerfile" backend || { bad+=("$name:build"); continue; }
    fi
    echo "== trivy $name"
    docker run --rm -v /var/run/docker.sock:/var/run/docker.sock -v "$LOGS/trivy-cache:/root/.cache" \
      "aquasec/trivy:$TRIVY_VERSION" image --timeout 20m --no-progress --scanners vuln --severity CRITICAL \
      --ignore-unfixed --exit-code 1 "nexlify/$name:ci-local" || bad+=("$name:trivy")
  done
  [[ ${#bad[@]} -eq 0 ]] || { echo "image failures: ${bad[*]}"; return 1; }
}

for j in "${JOBS[@]}"; do run "$j" "job_$j"; done
if [[ ${#failed[@]} -gt 0 ]]; then echo "failed: ${failed[*]}"; exit 1; fi
echo "ci-local: all jobs passed"
