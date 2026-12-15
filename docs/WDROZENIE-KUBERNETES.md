# Nexlify SCM — budowanie, konfiguracja i wdrożenie w chmurze

Dokument techniczny: jak zbudować system ze źródeł, uruchomić go lokalnie, skonfigurować, skąd wziąć potrzebne klucze
i jak wdrożyć go w zarządzanym klastrze Kubernetes w chmurze. Wszystkie kroki to pojedyncze polecenia narzędzi
standardowych (Gradle, pnpm, Docker, kubectl, Helm, openssl, jq).

## 1. Składniki systemu

| Składnik | Technologia | Katalog | Port |
| :-- | :-- | :-- | :-- |
| Portal WWW (SPA) | React 19, Vite, TanStack | `frontend/` | 3000 (dev), 8080 w kontenerze |
| Bramka API | Spring Cloud Gateway, Java 26 | `backend/Gateway` | 8090 (+ 8091 actuator w klastrze) |
| `users` | Spring Boot 4, Java 25 | `backend/users` | 8081 |
| `orders` | 〃 | `backend/orders` | 8082 |
| `inventory` | 〃 | `backend/inventory` | 8083 |
| `logistic` | 〃 (+ jsprit, opcjonalnie GraphHopper) | `backend/logistic` | 8084 |
| `billing` | 〃 | `backend/billing` | 8085 |
| `notification` | 〃 (+ WebSocket/STOMP) | `backend/notification` | 8086 |
| `analytics` | 〃 | `backend/analytics` | 8087 |
| `rfq` | 〃 | `backend/rfq` | 8088 |
| `integration` | 〃 | `backend/integration` | 8089 |
| Biblioteka wspólna | Spring Boot auto-configuration | `backend/platform-commons` | — |
| Infrastruktura | PostgreSQL 16, Kafka 3.7, Redis 7.2, Keycloak 26, Mailpit, opcjonalnie GraphHopper | `Configuration/compose.yml`, `k8s/` | — |

Przeglądarka rozmawia tylko z bramką (API i WebSocket `/ws`) oraz z Keycloakiem (logowanie). Usługi komunikują się
przez HTTP (adresy z konfiguracji) i Kafkę. Każda usługa weryfikuje JWT Keycloaka. W jednej instancji PostgreSQL
każda usługa ma własną bazę `nexlify_<usługa>` i rolę `svc_<usługa>`, a Keycloak ma bazę `keycloak`. Rola usługi nie może
połączyć się z bazą innej usługi.

## 2. Narzędzia

| Narzędzie | Wersja | Do czego |
| :-- | :-- | :-- |
| JDK | 26 (np. Eclipse Temurin) | budowanie i uruchamianie backendu; Gradle sam pobiera JDK 25 do kompilacji usług |
| Node.js + corepack | 22+ (przy Node 22: `npm install -g corepack@latest`) | frontend (pnpm) |
| Docker z Compose v2 i BuildKit | 24+ | infrastruktura lokalna, obrazy, testy integracyjne (Testcontainers) |
| kubectl | 1.29+ | wdrożenie |
| Helm | 3.x | kontroler Ingress i cert-manager w klastrze |
| openssl, jq | dowolne | generowanie sekretów, przygotowanie realmu Keycloak |
| CLI dostawcy chmury | `az` / `gcloud` / `aws` + `eksctl` | utworzenie klastra i rejestru |

## 3. Budowanie lokalne

Każdy katalog w `backend/` to osobny projekt Gradle z własnym wrapperem (bez wspólnego builda). `platform-commons`
dołącza się automatycznie jako composite build.

```bash
git clone https://github.com/marianciuc/Nexlify-SCM.git && cd Nexlify-SCM

# backend: wykonywalne JAR-y (build/libs/<usługa>-0.0.1-SNAPSHOT.jar)
for s in users orders inventory logistic billing notification analytics rfq integration Gateway; do
  (cd backend/$s && ./gradlew bootJar -x test)
done

# backend: testy jednostkowe i integracyjne jednej usługi (wymaga Dockera), pokrycie JaCoCo, ArchUnit
(cd backend/orders && ./gradlew check)        # raport: backend/orders/build/reports/tests/test/index.html

# frontend
cd frontend
corepack pnpm install --frozen-lockfile
corepack pnpm typecheck && corepack pnpm lint && corepack pnpm test
VITE_API_URL=https://api.nexlify.example.com VITE_KEYCLOAK_URL=https://auth.nexlify.example.com corepack pnpm build   # → frontend/dist
cd ..
```

Pierwsze budowanie pobiera zależności Gradle i npm (kilkanaście minut). Kolejne korzystają z cache.

## 4. Uruchomienie lokalne (bez Kubernetesa)

```bash
# 1. infrastruktura: PostgreSQL (z bazą, schematami i rolami usług), Kafka, Redis, Keycloak (realm nexlify), Mailpit
docker compose -f Configuration/compose.yml up -d postgres kafka redis mailpit keycloak
docker compose -f Configuration/compose.yml ps            # wszystkie "healthy"

# 2. usługi backendu z profilem local (dane demo, logowanie hasłem, wartości deweloperskie realmu)
export SPRING_PROFILES_ACTIVE=local
export NEXLIFY_INTERNAL_CLIENT_SECRET=nexlify-internal-dev-secret
mkdir -p logs
for s in users orders inventory logistic billing notification analytics rfq integration Gateway; do
  (cd backend/$s && nohup java -Xmx512m -jar build/libs/*-SNAPSHOT.jar > ../../logs/$s.log 2>&1 &)
done

# 3. stan (każda usługa: {"status":"UP"}, start trwa 1–3 min)
for p in 8081 8082 8083 8084 8085 8086 8087 8088 8089 8090; do echo "$p $(curl -s localhost:$p/actuator/health)"; done

# 4. portal
cd frontend && VITE_FIXTURES=false VITE_API_URL=http://localhost:8090 corepack pnpm dev     # http://localhost:3000
```

Adresy: portal http://localhost:3000, Mailpit http://localhost:8025, Keycloak http://localhost:9090
(`admin`/`admin`). Konta demonstracyjne mają hasło `Demo1234!`, np. `purchaser@baltyk.pl`, `sales@agropol.pl`,
`planner@nexlify.pl`, `driver@nexlify.pl`, `admin@nexlify.pl` (pełna lista: `backend/README.md`, „Demo logins”).
Zatrzymanie: `pkill -f 'SNAPSHOT.jar'`, `docker compose -f Configuration/compose.yml down`. Opcja `-v` usuwa też
dane.

Wartości domyślne w `application.yaml` każdej usługi wskazują na tę lokalną infrastrukturę (`localhost:5432`,
`localhost:9092`, `localhost:9090`), więc lokalnie wystarczają dwie powyższe zmienne.

## 5. Klucze i sekrety

### 5.1. Generowane samodzielnie

Wszystkie wewnętrzne hasła i klucze to losowe wartości. W klastrze trafiają do Secretu `nexlify-secrets` (sekcja 7.5).

| Klucz | Kto używa | Jak wygenerować |
| :-- | :-- | :-- |
| `POSTGRES_PASSWORD` | superużytkownik PostgreSQL | `openssl rand -base64 24` |
| `SVC_USERS_PASSWORD` … `SVC_INTEGRATION_PASSWORD` (9 kluczy) | rola bazy każdej usługi (`svc_<usługa>`) | `openssl rand -base64 24` |
| `KEYCLOAK_DB_PASSWORD` | Keycloak → baza `keycloak` | `openssl rand -base64 24` |
| `KEYCLOAK_ADMIN_PASSWORD` | konto `admin` konsoli Keycloak | `openssl rand -base64 24` |
| `KEYCLOAK_CLIENT_SECRET` | klient `application-client` (users: wymiana kodu SSO, admin API) | `openssl rand -hex 24` |
| `NEXLIFY_INTERNAL_CLIENT_SECRET` | klient `nexlify-internal` (wywołania systemowe między usługami) | `openssl rand -hex 24` |
| `REDIS_PASSWORD` | Redis, bramka, users | `openssl rand -hex 24` |
| `NEXLIFY_SECRET_KEK` | integration: szyfrowanie sekretów połączeń ERP i webhooków | `openssl rand -base64 32` (dokładnie 32 bajty) |
| `BILLING_KSEF_MASTER_KEY` | billing: szyfrowanie certyfikatów KSeF firm | `openssl rand -base64 32` (dokładnie 32 bajty) |
| `GRAFANA_ADMIN_PASSWORD` | Grafana (tylko z monitoringiem) | `openssl rand -base64 24` |

Hasła baz danych i Keycloaka są zapisywane przy pierwszym starcie (puste wolumeny). Późniejsza zmiana wymaga zmiany
także w bazie (`ALTER ROLE … PASSWORD …`) lub w konsoli Keycloak. Wartości warto przechować w menedżerze haseł albo
w sejfie dostawcy chmury (Azure Key Vault, Google Secret Manager, AWS Secrets Manager).

### 5.2. Pobierane z usług zewnętrznych (opcjonalne)

Bez tych kluczy system działa w pełni na zaślepkach: bramka płatności FAKE, rejestry firm MOCK, KSeF wyłączony.

| Klucz / dane | Skąd | Zmienne |
| :-- | :-- | :-- |
| Klucze Stripe (tylko tryb testowy) | konto na https://dashboard.stripe.com → przełącznik „Test mode” → Developers → API keys: „Secret key” `sk_test_…`. Sekret webhooka: Developers → Webhooks → Add endpoint `https://api.<domena>/api/v1/billing/webhooks/stripe` → „Signing secret” `whsec_…` | `STRIPE_SECRET_KEY`, `STRIPE_WEBHOOK_SECRET` (billing); klucze inne niż testowe są odrzucane |
| Klucz GUS BIR1 (REGON) | wniosek o klucz użytkownika do usługi BIR1 w GUS (https://api.stat.gov.pl, sekcja „REGON”). Środowisko testowe GUS ma publiczny klucz `abcde12345abcde12345` | `NEXLIFY_REGISTRIES_REGON_KEY`, `NEXLIFY_REGISTRIES_REGON_URL`, `NEXLIFY_REGISTRIES_MODE=LIVE` (integration) |
| Biała lista VAT, KRS, VIES | publiczne API, bez klucza | `NEXLIFY_REGISTRIES_MODE=LIVE` |
| Certyfikat KSeF (środowisko testowe MF) | generuje go podatnik w testowym środowisku KSeF Ministerstwa Finansów; w portalu administrator firmy wgrywa certyfikat i klucz prywatny w ustawieniach fakturowania (szyfrowane `BILLING_KSEF_MASTER_KEY`) | `BILLING_KSEF_MODE=test` (billing) |
| Serwer SMTP | dostawca poczty (np. SendGrid, Amazon SES, Azure Communication Services, Mailgun): host, port, login, hasło | sekcja 8.4 |
| Certyfikat TLS | automatycznie z Let's Encrypt przez cert-manager (sekcja 7.2) albo od dostawcy domeny | Secret `nexlify-tls` |

## 6. Konfiguracja

Każda wartość konfiguracyjna to zmienna środowiskowa. W Kubernetesie:

- **ConfigMap `nexlify-common`** (`k8s/base/config/common.env`) — wspólne ustawienia wszystkich usług backendu;
- **ConfigMap `<usługa>-config`** (`k8s/base/apps/<usługa>/config.env`) — ustawienia jednej usługi;
- **Secret `nexlify-secrets`** — klucze z sekcji 5, wstrzykiwane przez `secretKeyRef`.

ConfigMapy są generowane przez Kustomize z sufiksem hash, więc zmiana wartości restartuje pody przy następnym
`kubectl apply -k`. Własne wartości ustawia się w nakładce (`k8s/overlays/<nazwa>/kustomization.yaml`) blokiem
`configMapGenerator` z `behavior: merge`. Plików bazowych się nie edytuje. Pełny wykaz zmiennych jest w sekcji 8.

Adres publiczny systemu występuje w kilku miejscach i wszystkie muszą być ze sobą zgodne:

| Gdzie | Klucz | Wartość (domena `nexlify.example.com`) |
| :-- | :-- | :-- |
| `nexlify-common` | `NEXLIFY_SECURITY_JWT_ISSUER` | `https://auth.nexlify.example.com/realms/nexlify` |
| Deployment `keycloak` | `KC_HOSTNAME` | `https://auth.nexlify.example.com` (ustala `iss` w tokenach) |
| `gateway-config` | `SPRING_APPLICATION_JSON` (CORS) | `https://app.nexlify.example.com` |
| `users-config` | `FRONTEND_BASE_URL` | `https://app.nexlify.example.com` |
| `notification-config` | `PORTAL_URL`, `WS_ALLOWED_ORIGINS` | `https://app.nexlify.example.com` |
| `billing-config` | `BILLING_PAYMENT_SUCCESS_URL`, `BILLING_PAYMENT_CANCEL_URL`, `BILLING_PAYMENTS_FAKECHECKOUTURL` | `https://app.nexlify.example.com/buyer/payments/…` |
| Deployment `frontend` | `NEXLIFY_API_URL`, `NEXLIFY_KEYCLOAK_URL` | adresy API i Keycloaka (nagłówek CSP, `wss://` wyliczany automatycznie) |
| obraz `frontend` (budowanie) | `VITE_API_URL`, `VITE_KEYCLOAK_URL` | te same adresy |
| realm Keycloak, klient `application-client` | redirect URI, web origins, post-logout URI | `https://app.nexlify.example.com` |
| Ingress | hosty i TLS | `app.`, `api.`, `auth.nexlify.example.com` |

## 7. Wdrożenie w chmurze (zarządzany Kubernetes)

Przykład używa domeny `nexlify.example.com`, rejestru `REGISTRY` i przestrzeni nazw `nexlify`. Kroki są takie same u
każdego dostawcy; różni się tylko utworzenie klastra i rejestru (7.1).

### 7.1. Klaster i rejestr obrazów

Minimalny klaster: 2 węzły po 4 vCPU / 16 GB (np. Azure `Standard_D4s_v5`, GCP `e2-standard-4`, AWS `m6i.xlarge`).
Bez GraphHoppera i monitoringu wystarczą 2 węzły po 2 vCPU / 8 GB.

**Azure (AKS + ACR)**

```bash
az group create -n nexlify -l westeurope
az acr create -g nexlify -n nexlifyacr --sku Basic
az aks create -g nexlify -n nexlify-aks --node-count 2 --node-vm-size Standard_D4s_v5 --attach-acr nexlifyacr --generate-ssh-keys
az aks get-credentials -g nexlify -n nexlify-aks
az acr login -n nexlifyacr
REGISTRY=nexlifyacr.azurecr.io/nexlify
```

**Google Cloud (GKE + Artifact Registry)**

```bash
gcloud artifacts repositories create nexlify --repository-format=docker --location=europe-central2
gcloud container clusters create nexlify-gke --region europe-central2 --num-nodes 1 --machine-type e2-standard-4
gcloud container clusters get-credentials nexlify-gke --region europe-central2
gcloud auth configure-docker europe-central2-docker.pkg.dev
REGISTRY=europe-central2-docker.pkg.dev/<projekt>/nexlify
```

**AWS (EKS + ECR)**

```bash
eksctl create cluster --name nexlify-eks --region eu-central-1 --nodes 2 --node-type m6i.xlarge
for r in users orders inventory logistic billing notification analytics rfq integration gateway frontend keycloak; do
  aws ecr create-repository --repository-name nexlify/$r --region eu-central-1
done
aws ecr get-login-password --region eu-central-1 | docker login --username AWS --password-stdin <konto>.dkr.ecr.eu-central-1.amazonaws.com
REGISTRY=<konto>.dkr.ecr.eu-central-1.amazonaws.com/nexlify
```

Domyślna StorageClass (Azure Disk, GCE PD, EBS gp2/gp3) wystarcza dla wolumenów PostgreSQL (5 Gi), Kafki (5 Gi)
i GraphHoppera (8 Gi). Na EKS potrzebny jest dodatek EBS CSI driver (`eksctl create addon --name aws-ebs-csi-driver …`).

### 7.2. Kontroler Ingress, certyfikaty, DNS

```bash
helm repo add ingress-nginx https://kubernetes.github.io/ingress-nginx
helm repo add jetstack https://charts.jetstack.io
helm repo update
helm install ingress-nginx ingress-nginx/ingress-nginx -n ingress-nginx --create-namespace
helm install cert-manager jetstack/cert-manager -n cert-manager --create-namespace --set crds.enabled=true
# z komponentem ha-demo (HPA) potrzebny metrics-server; AKS i GKE mają go domyślnie, na EKS:
# kubectl apply -f https://github.com/kubernetes-sigs/metrics-server/releases/latest/download/components.yaml

kubectl -n ingress-nginx get svc ingress-nginx-controller     # EXTERNAL-IP (na AWS: nazwa hosta)
```

W strefie DNS domeny utworzyć rekordy `app`, `api` i `auth` (A na EXTERNAL-IP lub CNAME na nazwę hosta load
balancera). Następnie utworzyć wystawcę certyfikatów Let's Encrypt:

```bash
kubectl apply -f - <<'EOF'
apiVersion: cert-manager.io/v1
kind: ClusterIssuer
metadata:
  name: letsencrypt
spec:
  acme:
    server: https://acme-v02.api.letsencrypt.org/directory
    email: admin@nexlify.example.com
    privateKeySecretRef: { name: letsencrypt-account }
    solvers:
      - http01: { ingress: { ingressClassName: nginx } }
EOF
```

### 7.3. Obrazy

Obrazy usług budują się w kontenerze (Gradle w Dockerfile), więc lokalny JDK nie jest potrzebny. Kontekstem jest
`backend/`, bo usługi dołączają `platform-commons`. Adresy frontendu są wkompilowywane przy budowaniu.

```bash
TAG=$(git describe --tags --always)
for s in users orders inventory logistic billing notification analytics rfq integration; do
  docker build -f backend/$s/Dockerfile -t $REGISTRY/$s:$TAG backend
done
docker build -f backend/Gateway/Dockerfile -t $REGISTRY/gateway:$TAG backend
docker build --build-arg VITE_API_URL=https://api.nexlify.example.com \
             --build-arg VITE_KEYCLOAK_URL=https://auth.nexlify.example.com \
             -t $REGISTRY/frontend:$TAG frontend
docker build --build-context themes=Configuration/keycloak/themes -t $REGISTRY/keycloak:$TAG k8s/images/keycloak

for i in users orders inventory logistic billing notification analytics rfq integration gateway frontend keycloak; do
  docker push $REGISTRY/$i:$TAG
done
```

Węzły muszą mieć tę samą architekturę procesora co maszyna budująca. Budując na Apple Silicon dla węzłów amd64,
dodać `--platform linux/amd64` do każdego `docker build`.

### 7.4. Realm Keycloak

Keycloak importuje realm `nexlify` (role, klienci, mapowanie atrybutów, konta demonstracyjne) z pliku
`k8s/base/infra/keycloak/realm-export.json`. Plik nie jest w repozytorium; tworzy się go z
`Configuration/keycloak/realm-export.json`. Sekrety klientów zastępuje się znacznikami (przy starcie podstawia je
init container z Secretu `nexlify-secrets`), a adres portalu dopisuje się do klienta `application-client`:

```bash
jq --arg app https://app.nexlify.example.com '
  (.clients[] | select(.clientId == "application-client")) |= (
      .secret = "__KEYCLOAK_CLIENT_SECRET__"
    | .redirectUris += [$app + "/*"]
    | .webOrigins += [$app]
    | .attributes["post.logout.redirect.uris"] += "##" + $app + "/*")
  | (.clients[] | select(.clientId == "nexlify-internal")).secret = "__NEXLIFY_INTERNAL_CLIENT_SECRET__"
' Configuration/keycloak/realm-export.json > k8s/base/infra/keycloak/realm-export.json
```

Realm jest importowany tylko do pustej bazy Keycloak. Na działającym wdrożeniu adresy zmienia się w konsoli
`https://auth.nexlify.example.com/admin` (realm `nexlify` → Clients → `application-client`). Konta demonstracyjne
(hasło `Demo1234!`) są częścią realmu. We wdrożeniu bez danych demo należy je wyłączyć w konsoli (Users).

### 7.5. Secret `nexlify-secrets`

```bash
kubectl create namespace nexlify
r() { openssl rand -base64 24 | tr -d '/+='; }
kubectl -n nexlify create secret generic nexlify-secrets \
  --from-literal=POSTGRES_PASSWORD=$(r) \
  --from-literal=KEYCLOAK_DB_PASSWORD=$(r) \
  --from-literal=KEYCLOAK_ADMIN_PASSWORD=$(r) \
  --from-literal=KEYCLOAK_CLIENT_SECRET=$(r) \
  --from-literal=NEXLIFY_INTERNAL_CLIENT_SECRET=$(r) \
  --from-literal=REDIS_PASSWORD=$(r) \
  --from-literal=SVC_USERS_PASSWORD=$(r) \
  --from-literal=SVC_ORDERS_PASSWORD=$(r) \
  --from-literal=SVC_INVENTORY_PASSWORD=$(r) \
  --from-literal=SVC_LOGISTIC_PASSWORD=$(r) \
  --from-literal=SVC_BILLING_PASSWORD=$(r) \
  --from-literal=SVC_NOTIFICATION_PASSWORD=$(r) \
  --from-literal=SVC_ANALYTICS_PASSWORD=$(r) \
  --from-literal=SVC_RFQ_PASSWORD=$(r) \
  --from-literal=SVC_INTEGRATION_PASSWORD=$(r) \
  --from-literal=NEXLIFY_SECRET_KEK=$(openssl rand -base64 32) \
  --from-literal=BILLING_KSEF_MASTER_KEY=$(openssl rand -base64 32) \
  --from-literal=STRIPE_SECRET_KEY= \
  --from-literal=STRIPE_WEBHOOK_SECRET=

# odczyt hasła administratora Keycloak
kubectl -n nexlify get secret nexlify-secrets -o jsonpath='{.data.KEYCLOAK_ADMIN_PASSWORD}' | base64 -d; echo
```

Klucze Stripe (sekcja 5.2) wpisać zamiast pustych wartości albo dodać później
(`kubectl -n nexlify edit secret nexlify-secrets`, potem `kubectl -n nexlify rollout restart deployment/billing`).
Przy synchronizacji z sejfem chmury (External Secrets Operator, Azure Key Vault CSI, Secrets Store CSI) wystarczy,
żeby powstał Secret o tej nazwie z tymi kluczami.

### 7.6. Nakładka produkcyjna

Utworzyć katalog `k8s/overlays/production` z dwoma plikami.

**`k8s/overlays/production/kustomization.yaml`**

```yaml
apiVersion: kustomize.config.k8s.io/v1beta1
kind: Kustomization
namespace: nexlify
resources:
  - ../../base
  - ingress.yaml
components:
  - ../../components/demo-seed        # opcjonalnie: dane demonstracyjne (firmy, katalog, zamówienia), bramka płatności FAKE
  - ../../components/ha-demo          # opcjonalnie: gateway i orders ×2, HPA inventory 2–4, PodDisruptionBudget

configMapGenerator:
  - name: nexlify-common
    behavior: merge
    literals:
      - NEXLIFY_SECURITY_JWT_ISSUER=https://auth.nexlify.example.com/realms/nexlify
  - name: gateway-config
    behavior: merge
    literals:
      - 'SPRING_APPLICATION_JSON={"spring":{"cloud":{"gateway":{"server":{"webflux":{"globalcors":{"cors-configurations":{"[/**]":{"allowedOrigins":["https://app.nexlify.example.com"]}}}}}}}}}'
  - name: users-config
    behavior: merge
    literals:
      - FRONTEND_BASE_URL=https://app.nexlify.example.com
  - name: notification-config
    behavior: merge
    literals:
      - PORTAL_URL=https://app.nexlify.example.com
      - WS_ALLOWED_ORIGINS=https://app.nexlify.example.com
  - name: billing-config
    behavior: merge
    literals:
      - BILLING_PAYMENT_SUCCESS_URL=https://app.nexlify.example.com/buyer/payments/return
      - BILLING_PAYMENT_CANCEL_URL=https://app.nexlify.example.com/buyer/payments/return
      - BILLING_PAYMENTS_FAKECHECKOUTURL=https://app.nexlify.example.com/buyer/payments/stripe

patches:
  # Ingress i Middleware w bazie są przeznaczone dla Traefika: usunąć je, własny Ingress jest w ingress.yaml
  - target: { kind: Ingress, name: nexlify }
    patch: |-
      $patch: delete
      apiVersion: networking.k8s.io/v1
      kind: Ingress
      metadata: { name: nexlify }
  - target: { kind: Middleware, name: limit-body }
    patch: |-
      $patch: delete
      apiVersion: traefik.io/v1alpha1
      kind: Middleware
      metadata: { name: limit-body }
  - target: { kind: Deployment, name: keycloak }
    patch: |-
      apiVersion: apps/v1
      kind: Deployment
      metadata: { name: keycloak }
      spec:
        template:
          spec:
            containers:
              - name: keycloak
                env:
                  - { name: KC_HOSTNAME, value: "https://auth.nexlify.example.com" }
  - target: { kind: Deployment, name: frontend }
    patch: |-
      apiVersion: apps/v1
      kind: Deployment
      metadata: { name: frontend }
      spec:
        template:
          spec:
            containers:
              - name: frontend
                env:
                  - { name: NEXLIFY_API_URL, value: "https://api.nexlify.example.com" }
                  - { name: NEXLIFY_KEYCLOAK_URL, value: "https://auth.nexlify.example.com" }

# newName = REGISTRY z sekcji 7.1, newTag = TAG z sekcji 7.3
images:
  - { name: nexlify/gateway,      newName: <REGISTRY>/gateway,      newTag: "<TAG>" }
  - { name: nexlify/users,        newName: <REGISTRY>/users,        newTag: "<TAG>" }
  - { name: nexlify/orders,       newName: <REGISTRY>/orders,       newTag: "<TAG>" }
  - { name: nexlify/inventory,    newName: <REGISTRY>/inventory,    newTag: "<TAG>" }
  - { name: nexlify/logistic,     newName: <REGISTRY>/logistic,     newTag: "<TAG>" }
  - { name: nexlify/billing,      newName: <REGISTRY>/billing,      newTag: "<TAG>" }
  - { name: nexlify/notification, newName: <REGISTRY>/notification, newTag: "<TAG>" }
  - { name: nexlify/analytics,    newName: <REGISTRY>/analytics,    newTag: "<TAG>" }
  - { name: nexlify/rfq,          newName: <REGISTRY>/rfq,          newTag: "<TAG>" }
  - { name: nexlify/integration,  newName: <REGISTRY>/integration,  newTag: "<TAG>" }
  - { name: nexlify/frontend,     newName: <REGISTRY>/frontend,     newTag: "<TAG>" }
  - { name: nexlify/keycloak,     newName: <REGISTRY>/keycloak,     newTag: "<TAG>" }
```

**`k8s/overlays/production/ingress.yaml`** (nazwa `nexlify-public`, bo bazowy Ingress `nexlify` jest usuwany łatką):

```yaml
apiVersion: networking.k8s.io/v1
kind: Ingress
metadata:
  name: nexlify-public
  annotations:
    cert-manager.io/cluster-issuer: letsencrypt
    nginx.ingress.kubernetes.io/proxy-body-size: "25m"       # import CSV, zdjęcia potwierdzeń dostawy
    nginx.ingress.kubernetes.io/proxy-read-timeout: "3600"   # WebSocket /ws przez bramkę
    nginx.ingress.kubernetes.io/proxy-send-timeout: "3600"
spec:
  ingressClassName: nginx
  tls:
    - hosts: [app.nexlify.example.com, api.nexlify.example.com, auth.nexlify.example.com]
      secretName: nexlify-tls
  rules:
    - host: app.nexlify.example.com
      http:
        paths:
          - { path: /, pathType: Prefix, backend: { service: { name: frontend, port: { number: 80 } } } }
    - host: api.nexlify.example.com
      http:
        paths:
          - { path: /, pathType: Prefix, backend: { service: { name: gateway, port: { number: 8090 } } } }
    - host: auth.nexlify.example.com
      http:
        paths:
          - { path: /, pathType: Prefix, backend: { service: { name: keycloak, port: { number: 8080 } } } }
```

Przy prywatnym rejestrze bez integracji z klastrem (inaczej niż ACR `--attach-acr`, Artifact Registry w tym samym
projekcie czy ECR z rolą węzłów) dodać `imagePullSecrets` łatką na Deploymenty. Interfejsu Mailpit nie wystawia się
publicznie.

### 7.7. Wdrożenie i kontrola

```bash
kubectl kustomize k8s/overlays/production > nexlify-rendered.yaml       # podgląd
kubectl apply -k k8s/overlays/production

kubectl -n nexlify rollout status statefulset/postgres --timeout=10m
kubectl -n nexlify rollout status statefulset/kafka --timeout=10m
kubectl -n nexlify wait --for=condition=complete job/kafka-topics --timeout=10m
kubectl -n nexlify wait --for=condition=available deployment --all --timeout=20m
kubectl -n nexlify get pods,ingress,certificate
```

Kolejności startu nie trzeba koordynować. Keycloak czeka na PostgreSQL, usługi ponawiają połączenie z bazą, migracje
Flyway (z danymi demo przy `demo-seed`) wykonują się przy starcie każdej usługi, a tematy Kafki tworzy Job
`kafka-topics`. Pierwszy start trwa 5–10 minut. Import grafu GraphHoppera (Job `graphhopper-import`) pobiera mapy
8 województw (ok. 1,3 GB) i trwa dodatkowo 25–60 minut. Do tego czasu `logistic` liczy odległości przybliżone.

```bash
curl -s https://api.nexlify.example.com/actuator/health                                    # {"status":"UP"}
curl -s https://auth.nexlify.example.com/realms/nexlify/.well-known/openid-configuration | jq -r .issuer
#   musi być równe NEXLIFY_SECURITY_JWT_ISSUER: https://auth.nexlify.example.com/realms/nexlify
curl -s -o /dev/null -w '%{http_code}\n' https://api.nexlify.example.com/actuator/env        # 401 lub 404
```

Następnie otworzyć https://app.nexlify.example.com i zalogować się przez SSO (z danymi demo np.
`purchaser@baltyk.pl` / `Demo1234!`). W klastrze działa profil `k8s`: logowanie hasłem przez API jest wyłączone,
działa tylko SSO (Authorization Code + PKCE).

## 8. Wykaz zmiennych środowiskowych

### 8.1. Wspólne (`nexlify-common`)

| Zmienna | Wartość bazowa | Znaczenie |
| :-- | :-- | :-- |
| `SPRING_PROFILES_ACTIVE` | `k8s` | profil klastra |
| `KAFKA_BOOTSTRAP_SERVERS` | `kafka:9092` | broker Kafki |
| `NEXLIFY_SECURITY_JWT_JWK_SET_URI` | `http://keycloak:8080/realms/nexlify/protocol/openid-connect/certs` | klucze JWT (adres wewnętrzny) |
| `NEXLIFY_SECURITY_JWT_ISSUER` | do nadpisania | wymagany `iss` = publiczny adres realmu |
| `NEXLIFY_INTERNAL_CLIENT_ID`, `NEXLIFY_INTERNAL_TOKEN_URI` | `nexlify-internal`, endpoint tokenu Keycloaka | tokeny systemowe |
| `JAVA_OPTS` | `-XX:+UseSerialGC -XX:MaxRAMPercentage=50 …` | heap = 50 % limitu pamięci kontenera |
| `SERVER_SHUTDOWN`, `SPRING_LIFECYCLE_TIMEOUT_PER_SHUTDOWN_PHASE` | `graceful`, `25s` | łagodne zamykanie |
| `SPRING_FLYWAY_CONNECT_RETRIES` | `20` | oczekiwanie na bazę |
| `TZ` | `Europe/Warsaw` | strefa czasowa |

### 8.2. Na usługę (`<usługa>-config`)

Każda usługa ma `SERVER_PORT`, `SPRING_DATASOURCE_URL`
(`jdbc:postgresql://postgres:5432/nexlify_<usługa>?currentSchema=<usługa>`), `SPRING_DATASOURCE_USERNAME` (`svc_<usługa>`;
hasło z `SVC_<USŁUGA>_PASSWORD`) i adresy usług, których używa (`<NAZWA>_SERVICE_URL=http://<usługa>:<port>`).
Dodatkowo:

| Usługa | Zmienne | Znaczenie |
| :-- | :-- | :-- |
| gateway | `<NAZWA>_SERVICE_URL` dla 9 usług, `NOTIFICATION_SERVICE_WS_URL`, `REDIS_HOST`, `REDIS_PORT`, `MANAGEMENT_SERVER_PORT=8091`, `SPRING_APPLICATION_JSON` (CORS) | trasy, sesje, actuator na osobnym porcie |
| users | `KEYCLOAK_URL=http://keycloak:8080`, `KEYCLOAK_REALM=nexlify`, `KEYCLOAK_CLIENT_ID=application-client`, `FRONTEND_BASE_URL`, `REDIS_HOST`, `NEXLIFY_AUTH_PASSWORDLOGIN_ENABLED=false` | synchronizacja tożsamości z Keycloakiem, linki w e-mailach |
| logistic | `GRAPHHOPPER_ENABLED`, `GRAPHHOPPER_BASE_URL=http://graphhopper:8989` | `false` = odległości haversine |
| notification | `MAIL_HOST=mailpit`, `MAIL_PORT=1025`, `PORTAL_URL`, `WS_ALLOWED_ORIGINS` | poczta i WebSocket |
| billing | `BILLING_PAYMENT_SUCCESS_URL`, `BILLING_PAYMENT_CANCEL_URL` | powrót z płatności |
| analytics | `PLATFORM_COMPANY_ID` | firma operatora platformy |

### 8.3. Opcjonalne (dopisać w nakładce)

| Usługa | Zmienna | Domyślnie | Znaczenie |
| :-- | :-- | :-- | :-- |
| billing | `BILLING_PAYMENT_GATEWAY` | `auto` | `auto` = Stripe, gdy jest `STRIPE_SECRET_KEY`, inaczej FAKE |
| billing | `BILLING_KSEF_MODE`, `BILLING_KSEF_BASE_URL`, `BILLING_KSEF_QR_BASE_URL` | `off`, środowisko testowe MF | wysyłka faktur do KSeF (`test`) |
| billing | `BILLING_SETTLEMENT_CASH_LIMIT` | `15000.00` | limit płatności gotówkowej |
| integration | `NEXLIFY_REGISTRIES_MODE` | `MOCK` | `LIVE` = biała lista VAT, KRS, VIES, GUS |
| integration | `NEXLIFY_REGISTRIES_REGON_KEY`, `NEXLIFY_REGISTRIES_REGON_URL` | puste, produkcyjny BIR1 | klucz GUS; bez klucza REGON pozostaje MOCK |
| logistic | `LOGISTICS_PLANNING_SCHEDULER` | `false` | automatyczne planowanie tras według harmonogramu |
| logistic | `LOGISTICS_POD_MAX_PHOTOS`, `LOGISTICS_POD_MAX_FILE_BYTES` | `6`, `2097152` | limity zdjęć potwierdzenia dostawy |
| notification | `MAIL_FROM`, `NOTIFICATION_EMAIL_ENABLED` | `powiadomienia@nexlify.pl`, `true` | nadawca, włącznik e-maili |
| users, logistic | `TRANSPORT_PRICE_PLN_PER_VEHICLE` | `39` | cena modułu Transport za pojazd |

Klucze (`NEXLIFY_REGISTRIES_REGON_KEY`, hasło SMTP) lepiej trzymać w Secrecie i podłączać łatką `env` z
`secretKeyRef` niż wpisywać do ConfigMapy.

### 8.4. Rzeczywisty serwer SMTP

Mailpit tylko przechwytuje pocztę. Dla prawdziwej wysyłki w `notification-config` ustawić `MAIL_HOST`, `MAIL_PORT`,
`MAIL_FROM`, a uwierzytelnianie i STARTTLS (domyślnie wyłączone) włączyć przez
`SPRING_APPLICATION_JSON={"spring":{"mail":{"username":"…","properties":{"mail.smtp.auth":true,"mail.smtp.starttls.enable":true}}}}`
z hasłem jako `SPRING_MAIL_PASSWORD` z Secretu. Tego wariantu nie testowano na stanowisku.

## 9. Komponenty opcjonalne

| Komponent | Dodaje | Uwagi |
| :-- | :-- | :-- |
| `components/demo-seed` | dane demonstracyjne, bramka płatności FAKE | spójne z kontami realmu |
| `components/ha-demo` | repliki gateway i orders ×2, HPA inventory 2–4, PodDisruptionBudget | wymaga metrics-server i ≥ 2 węzłów |
| `components/monitoring` | Prometheus (6 reguł alertów), Alertmanager (e-mail), kafka-exporter, Grafana z dashboardami | host `grafana.nexlify.localhost` (Ingress komponentu) i `GF_SERVER_ROOT_URL` do zmiany łatką; hasło z `GRAFANA_ADMIN_PASSWORD`, domyślnie `admin` |
| `components/monitoring-lite` | sam Prometheus | — |
| `components/network-policies` | default-deny i jawne zezwolenia | reguły wejścia wskazują pody Traefika w `kube-system`; z ingress-nginx zmienić selektory na `kubernetes.io/metadata.name: ingress-nginx` / `app.kubernetes.io/name: ingress-nginx`, inaczej Ingress dostanie odmowę połączenia |
| GraphHopper (w bazie) | macierz odległości drogowych | żeby go pominąć, usunąć łatkami `Job/graphhopper-import`, `Deployment/graphhopper`, `Service/graphhopper`, `PVC/graphhopper-data`, `ConfigMap/graphhopper-config` (wzór: `k8s/overlays/local-lite/kustomization.yaml`) i ustawić `GRAPHHOPPER_ENABLED=false` w `logistic-config` |

## 10. Eksploatacja

| Czynność | Polecenia |
| :-- | :-- |
| Nowa wersja | zbudować i wypchnąć obrazy z nowym `TAG` (7.3), zmienić `newTag` w nakładce, `kubectl apply -k k8s/overlays/production`. RollingUpdate bez przerwy (`maxUnavailable: 0`, sondy readiness, `preStop` 10 s), migracje Flyway przy starcie nowego poda |
| Zmiana konfiguracji | edycja nakładki i `kubectl apply -k …` (ConfigMapy z hashem restartują pody same) |
| Zmiana sekretu | `kubectl -n nexlify edit secret nexlify-secrets`, potem `kubectl -n nexlify rollout restart deployment` |
| Logi | `kubectl -n nexlify logs deploy/<usługa> -f`; każda linia ma `correlationId` (nagłówek `X-Correlation-Id` odpowiedzi) |
| Kopia baz (najpierw zatrzymać usługi, patrz niżej) | `kubectl -n nexlify exec statefulset/postgres -- pg_dumpall -U postgres \| gzip > nexlify-$(date +%F).sql.gz` |
| Usunięcie | `kubectl delete -k k8s/overlays/production`, `kubectl -n nexlify delete pvc --all`, `kubectl delete namespace nexlify` |

`pg_dumpall` zrzuca bazy kolejno, a nie w jednej migawce. Przy działających usługach zamówienie w kopii bazy
`nexlify_orders` może więc nie zgadzać się z rezerwacją w `nexlify_inventory`. Spójną kopię daje zrzut przy usługach
zatrzymanych (`kubectl -n nexlify scale deployment --replicas=0` dla dziewięciu usług) albo kopia fizyczna całej instancji
(`pg_basebackup`).

**Klaster ze wspólną bazą `nexlify`** (wdrożony przed podziałem na bazy) wymaga przeniesienia danych przed wdrożeniem nowej
konfiguracji. Zwykły RollingUpdate jest tu niedozwolony: stary i nowy pod pracowałyby na różnych bazach w tej samej grupie
konsumentów Kafki. Kolejność: zatrzymać dziewięć usług (`scale … --replicas=0`), poczekać na usunięcie podów, wykonać
`backend/scripts/db-split.sh copy --k8s`, a potem `kubectl apply -k …`. Skrypt robi kopię zapasową, porównuje zawartość
wszystkich tabel i pozostawia starą bazę zamkniętą. Powrót: `db-split.sh back --k8s`, także przy zatrzymanych usługach.

Stan trwały to PostgreSQL (bazy usług i baza `keycloak`) oraz Kafka. Redis przechowuje tylko sesje; po jego
restarcie użytkownicy logują się ponownie.

## 11. Ograniczenia

Usługi aplikacyjne są bezstanowe i skalują się poziomo. Infrastruktura danych z manifestów działa jednak w jednej
instancji: PostgreSQL bez replikacji, Kafka z jednym brokerem, Redis bez trwałości, Keycloak w jednej replice.
W środowisku produkcyjnym należy ją zastąpić usługami zarządzanymi (Azure Database for PostgreSQL / Cloud SQL /
RDS, Event Hubs for Kafka / Confluent Cloud / MSK, Azure Cache for Redis / Memorystore / ElastiCache) albo
operatorami (CloudNativePG, Strimzi). Wskazuje się je zmiennymi `SPRING_DATASOURCE_URL`,
`KAFKA_BOOTSTRAP_SERVERS`, `REDIS_HOST`, `KC_DB_URL`, a odpowiednie zasoby bazowe usuwa się łatkami w nakładce.
Zewnętrzna instancja musi mieć bazy `nexlify_<usługa>` ze schematami i rolami `svc_<usługa>` oraz bazę `keycloak`, które w klastrze tworzy skrypt
inicjalizacyjny PostgreSQL z `k8s/base/infra/postgres`.

## 12. Diagnostyka

| Objaw | Przyczyna |
| :-- | :-- |
| 401 na każde żądanie po zalogowaniu | `NEXLIFY_SECURITY_JWT_ISSUER` ≠ `issuer` z `/.well-known/openid-configuration` (`KC_HOSTNAME`, http/https) |
| Keycloak: „Invalid parameter: redirect_uri” | adres portalu nie dopisany do `application-client` (7.4) |
| błąd CORS w konsoli przeglądarki | `allowedOrigins` bramki nie zawiera adresu portalu |
| brak powiadomień na żywo | `WS_ALLOWED_ORIGINS`, timeout Ingressa, `NEXLIFY_API_URL` frontendu (CSP) |
| portal wywołuje `localhost:8090` | obraz frontendu zbudowany bez `VITE_API_URL` / `VITE_KEYCLOAK_URL` |
| 413 przy imporcie CSV lub zdjęciach | `proxy-body-size` Ingressa |
| `ImagePullBackOff` | brak dostępu klastra do rejestru, zła nazwa lub tag w `images:`, inna architektura obrazu |
| pod `OOMKilled` | za mały limit pamięci; heap JVM = 50 % limitu |
| Keycloak init container: „client secrets missing” | brak `KEYCLOAK_CLIENT_SECRET` / `NEXLIFY_INTERNAL_CLIENT_SECRET` w `nexlify-secrets` |
| `password authentication failed` w usłudze | hasło w Secrecie zmienione po pierwszym starcie PostgreSQL |
| `users`: 503 `IDENTITY_PROVIDER_UNAVAILABLE` | sekret `application-client` w realmie różny od `KEYCLOAK_CLIENT_SECRET` |
| `kubectl kustomize`: brak `realm-export.json` | pominięty krok 7.4 |
| certyfikat nie wystawiony (`kubectl get certificate` → `False`) | rekordy DNS nie wskazują jeszcze na load balancer |
