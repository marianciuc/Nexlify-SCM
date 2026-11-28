# CI/CD

GitHub Actions of Nexlify-SCM (vault note 50 §2–§7, testing strategy note 16). Third-party actions are pinned by commit
SHA (comment = release tag), CLI tools are downloaded by exact version and checked against their SHA-256, the default
token permission is `contents: read`.

## `ci.yml` (push / PR to `main` and `dev`, manual run)

| Job | What | Gate |
| :-- | :-- | :-- |
| `gitleaks` | secrets in the whole git history (`.gitleaks.toml`) | any finding |
| `dependency-review` | pull requests only: `actions/dependency-review-action` on the dependency diff | new/changed dependency with a vulnerability **high or critical** |
| `trivy-fs` | Trivy `fs`: lockfile dependencies (`frontend/pnpm-lock.yaml`) and IaC (Dockerfiles, Kubernetes manifests) | **HIGH/CRITICAL** (fixed ones; `--ignore-unfixed`), accepted findings in `.trivyignore.yaml` |
| `frontend` | i18n validation, typecheck, ESLint, Vitest, production build | every step |
| `backend` ×11 | per Gradle project: unit + ArchUnit + contracts, Testcontainers integration tests, JaCoCo ≥ 75 % (ADR-020), package | every step |
| `k8s-validate` ×2 | `kustomize build` of `local` / `local-lite` + kubeconform, promtool for the NFR-008 alerts | invalid manifests / rules |
| `images` ×11 | Docker build (GHA layer cache), **CycloneDX SBOM** → artifact `sbom-<image>` (`sbom-<image>.cdx.json`), Trivy image scan | **CRITICAL** CVE |
| `publish` ×11 | **only `main`** (push to `main` or "Run workflow" on `main`; never `dev` or PRs), after all gates: build from the same cache and push to `ghcr.io/<owner>/nexlify-<image>` with BuildKit SBOM + provenance attestations | — |

Notes:

- Java dependencies have no lockfile, so `trivy-fs` does not see them; they are scanned inside the images (`images`).
- `.trivyignore.yaml` holds only scoped (path / purl) and justified entries; remove an entry once its cause is gone.
- `frontend/package.json` lists `solid-js` `^1.9.20` as a devDependency only to pin the peer that
  `@tanstack/router-devtools-core` pulls in: without it pnpm resolves the open peer range to solid-js 2.x, or keeps
  1.9.7 with seroval 1.3.2 (CVE-2026-104846 and others, `trivy-fs`).
- `dependency-review` needs the dependency graph of the repository (Settings → Code security; on by default for
  public repositories).
- `publish` tags: `sha-<short sha>`, `main` and, when a tag `v<X.Y.Z>` points at the commit, `<X.Y.Z>` (release:
  tag the `main` commit, push the tag, then "Run workflow" on `main`). `packages: write` is granted only to this job.
  The images get the label `org.opencontainers.image.source`, which links the GHCR packages to the repository.

## `e2e-nightly.yml` (01:30 UTC on the default branch, manual run with an optional spec list)

The real-backend Playwright specs (`frontend/e2e/real-backend-*.spec.ts`) against the whole stack in one
`ubuntu-24.04` runner (4 vCPU / 16 GB). A report, not a PR gate. Steps are in `.github/scripts/e2e-real-backend.sh`:

1. `infra`: `docker compose -f Configuration/compose.yml up -d --wait postgres kafka redis keycloak mailpit`.
2. `build`: `bootJar` of the 10 services, then the Gradle daemon is stopped.
3. `services`: `backend/scripts/dev-up.sh --no-build` (profile `local`, demo seeds) with the k8s `local-lite` JVM
   settings (`-XX:+UseSerialGC -Xmx384m -XX:TieredStopAtLevel=1 …`) and the same integration env as
   `scripts/remote.sh up` (webhooks to `127.0.0.1`/`localhost`, plain HTTP allowed, for E2E-03).
4. `vite`: Vite on :3000 with `VITE_FIXTURES=false VITE_API_URL=http://localhost:8090`.
5. `test`: `E2E_REAL_BACKEND=1 corepack pnpm exec playwright test e2e/real-backend-*.spec.ts` (list + HTML reporter).

GraphHopper (compose profile `routing`: ~1.3 GB of OSM extracts plus the graph import) is not started:
`GRAPHHOPPER_ENABLED=false` makes logistic use its haversine fallback matrix (ADR-013), and the specs record the
missing GraphHopper matrix as an annotation. Cached: pnpm store, Playwright Chromium, Gradle (setup-gradle).
Artifacts: `playwright-report` (always), and on failure `e2e-failure-<run id>` with `frontend/test-results`
(screenshots, traces), `docs/superpowers/w2-screens` and `backend/.run/*.log` (services, Vite, Compose).

The specs need the default ports (UI :3000, gateway :8090, Keycloak :9090, Mailpit :8025), so there is one stack per
machine. On the build host, against the stack that `scripts/remote.sh up` already runs:

```bash
scripts/remote.sh run 'E2E_REUSE_STACK=1 .github/scripts/e2e-real-backend.sh'   # checks health, starts nothing
scripts/remote.sh run '.github/scripts/e2e-real-backend.sh'                      # full run on a machine without a stack
```

## Local mirror: `.github/scripts/ci-local.sh`

Runs the non-push jobs without a runner; logs in `.ci-local/<job>.log`. On the build host: `scripts/remote.sh ci [job...]`.

```bash
.github/scripts/ci-local.sh                     # gitleaks actionlint trivy-fs frontend backend k8s images sbom
.github/scripts/ci-local.sh actionlint trivy-fs # selected jobs
.github/scripts/ci-local.sh images sbom         # SBOMs of the built images → .ci-local/sbom/<image>.cdx.json
```

Not mirrored: `dependency-review` (GitHub API on a PR), `publish` (GHCR) and the nightly (its own script, above).
Trivy runs from the `aquasec/trivy` image with the version of `ci.yml`.
