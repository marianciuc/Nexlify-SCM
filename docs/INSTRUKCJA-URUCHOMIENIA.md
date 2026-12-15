# Nexlify SCM — instrukcja uruchomienia dla oceniających

Dokument opisuje, jak uruchomić platformę Nexlify SCM (część implementacyjna pracy dyplomowej) na własnym komputerze,
zalogować się kontami demonstracyjnymi i sprawdzić główne scenariusze. Odpowiada Załącznikowi A pracy.

Repozytorium: https://github.com/marianciuc/Nexlify-SCM.

## 1. Który wariant wybrać

| Wariant | Do czego | Czas pierwszego uruchomienia | Wymaga |
| :-- | :-- | :-- | :-- |
| **A. Stanowisko deweloperskie** (zalecane) | pełna funkcjonalność: 10 usług + Keycloak + Kafka + PostgreSQL, logowanie hasłem, panel szybkiej zmiany ról | 15–30 min (głównie pobieranie zależności Gradle i obrazów Docker) | Docker, JDK, Node.js |
| **B. Klaster Kubernetes w chmurze** | wdrożenie opisane w rozdziale 4: Ingress, TLS, logowanie wyłącznie przez SSO | 1–2 h z przygotowaniem klastra | klaster, Docker, kubectl, Helm |
| **C. Sam interfejs na danych testowych** | szybki przegląd ekranów bez backendu | 2–3 min | Node.js |

Wariant A jest najprostszy do samodzielnej oceny. Wariant B pokazuje docelowe wdrożenie i jest opisany w osobnym
dokumencie: [`docs/WDROZENIE-KUBERNETES.md`](WDROZENIE-KUBERNETES.md).

## 2. Wymagania

**System operacyjny.** macOS lub Linux. Na Windows: WSL2 (Ubuntu) z Docker Desktop zintegrowanym z WSL; wszystkie
polecenia uruchamiać w terminalu WSL, a repozytorium sklonować do systemu plików WSL (np. `~/Nexlify-SCM`), nie na `C:`.

**Sprzęt.** Minimum 16 GB RAM, 4 rdzenie, ok. 15 GB wolnego miejsca na dysku. Dockerowi (Docker Desktop → Settings →
Resources) przydzielić co najmniej 6 GB pamięci (wariant A).

**Oprogramowanie.**

| Narzędzie | Wersja | Uwagi |
| :-- | :-- | :-- |
| Docker z Docker Compose v2 | 24+ | `docker compose version` |
| JDK | **26** (np. Eclipse Temurin 26) | wariant A. Bramka (Gateway) jest kompilowana pod Javę 26, pozostałe usługi pod Javę 25; Gradle sam pobiera brakujące JDK do kompilacji, a JDK 26 uruchamia wszystkie usługi |
| Node.js | 22 lub nowszy, z corepack | warianty A i C. Przy Node 22 zaktualizować corepack: `npm install -g corepack@latest` |
| git, curl, lsof, python3 | dowolne aktualne | zwykle już zainstalowane |
| Przeglądarka | Chrome, Firefox lub Edge (aktualne) | — |

Wolne porty na komputerze: 3000, 5432, 6379, 8025, 8081–8090, 9090, 9092.

```bash
git clone https://github.com/marianciuc/Nexlify-SCM.git
cd Nexlify-SCM
```

## 3. Wariant A — stanowisko deweloperskie

### 3.1. Infrastruktura (PostgreSQL, Kafka, Redis, Keycloak, Mailpit)

```bash
docker compose -f Configuration/compose.yml up -d postgres kafka redis mailpit keycloak
docker compose -f Configuration/compose.yml ps        # poczekać, aż wszystkie mają status "healthy" (1–3 min)
```

Przy pierwszym starcie kontener PostgreSQL sam zakłada osobną bazę i rolę dla każdej usługi,
a Keycloak importuje realm `nexlify` z kontami demonstracyjnymi.

### 3.2. Usługi backendu (10 aplikacji Spring Boot)

```bash
# JDK 26 w PATH (java -version → 26); na Linux / WSL np.:
export JAVA_HOME=/ścieżka/do/jdk-26 && export PATH="$JAVA_HOME/bin:$PATH"

# budowanie: 10 wykonywalnych JAR-ów (pierwszy raz 10–20 min, pobiera zależności)
for s in users orders inventory logistic billing notification analytics rfq integration Gateway; do
  (cd backend/$s && ./gradlew bootJar -x test)
done

# uruchomienie z profilem local
export SPRING_PROFILES_ACTIVE=local
export NEXLIFY_INTERNAL_CLIENT_SECRET=nexlify-internal-dev-secret
mkdir -p logs
for s in users orders inventory logistic billing notification analytics rfq integration Gateway; do
  (cd backend/$s && nohup java -Xmx512m -jar build/libs/*-SNAPSHOT.jar > ../../logs/$s.log 2>&1 &)
done

# stan: każda usługa {"status":"UP"} (start trwa 1–3 min)
for p in 8081 8082 8083 8084 8085 8086 8087 8088 8089 8090; do echo "$p $(curl -s localhost:$p/actuator/health)"; done
```

Logi usług: `logs/<usługa>.log`. Ponowne uruchomienie bez budowania: tylko druga pętla.

Profil `local` ładuje dane demonstracyjne (firmy, użytkownicy, katalog, stany magazynowe, zamówienia) przez migracje
Flyway `db/seed`.

| Usługa | Port | | Usługa | Port |
| :-- | :-- | :-- | :-- | :-- |
| users | 8081 | | notification | 8086 |
| orders | 8082 | | analytics | 8087 |
| inventory | 8083 | | rfq | 8088 |
| logistic | 8084 | | integration | 8089 |
| billing | 8085 | | **Gateway (API)** | **8090** |

### 3.3. Interfejs WWW

```bash
cd frontend
corepack pnpm install
VITE_FIXTURES=false VITE_API_URL=http://localhost:8090 corepack pnpm dev
```

Portal: **http://localhost:3000**. Przeglądarka komunikuje się wyłącznie z bramką na porcie 8090.

### 3.4. Adresy pomocnicze

| Co | Adres | Dostęp |
| :-- | :-- | :-- |
| Portal | http://localhost:3000 | konta z sekcji 5 |
| Mailpit (wysłane e-maile: zaproszenia, powiadomienia) | http://localhost:8025 | bez logowania |
| Konsola Keycloak | http://localhost:9090 | `admin` / `admin` |
| Health bramki | http://localhost:8090/actuator/health | — |

### 3.5. Opcjonalnie

**Monitoring** (Prometheus + Grafana z dashboardami platformy):

```bash
docker compose -f Configuration/compose.yml --profile monitoring up -d prometheus grafana
```

Prometheus: http://localhost:9091, Grafana: http://localhost:3001 (`admin` / `admin`), folder „Nexlify”.

**GraphHopper** (rzeczywista macierz odległości drogowych dla planowania tras). Bez niego usługa `logistic` liczy
odległości wzorem haversine z prędkościami zastępczymi — planowanie tras działa, ale odległości są przybliżone.
Pierwszy start pobiera mapy 8 województw z Geofabrik (ok. 1,3 GB) i buduje graf: 25–60 min zależnie od łącza.

```bash
docker compose -f Configuration/compose.yml --profile routing up -d graphhopper
curl -s localhost:8989/health                         # czekać na "OK"
pkill -f logistic-0.0.1-SNAPSHOT.jar                  # restart logistic z GraphHopperem
(cd backend/logistic && GRAPHHOPPER_ENABLED=true nohup java -Xmx512m -jar build/libs/*-SNAPSHOT.jar > ../../logs/logistic.log 2>&1 &)
```

## 4. Wariant C — sam interfejs na danych testowych

```bash
cd frontend
corepack pnpm install
corepack pnpm dev
```

http://localhost:3000. Dane pochodzą z fikstur w pamięci przeglądarki; zapis nie trafia do żadnego backendu.
Ten wariant służy tylko do obejrzenia ekranów.

## 5. Logowanie i konta demonstracyjne

Hasło wszystkich kont: **`Demo1234!`**

W wariancie A na stronie logowania można wpisać e-mail i hasło albo zalogować się przez Keycloak (SSO). Po
zalogowaniu wersja deweloperska pokazuje panel ról (`DemoRoleBar`), który przełącza konto bez
ponownego logowania.

| Firma | Rola w procesie | E-mail |
| :-- | :-- | :-- |
| Hurtownia Bałtyk (kupujący) | zakupowiec | `purchaser@baltyk.pl` |
| | administrator firmy | `admin@baltyk.pl` |
| | finanse | `finance@baltyk.pl` |
| Agro-Pol (sprzedawca) | kierownik sprzedaży | `sales@agropol.pl` |
| | magazynier / kierownik magazynu | `warehouse@agropol.pl` / `supervisor@agropol.pl` |
| | administrator firmy | `admin@agropol.pl` |
| Mega-Trade (kupuje i sprzedaje, własna flota) | administrator / sprzedaż / zakupy | `admin@megatrade.pl` / `sales@megatrade.pl` / `purchaser@megatrade.pl` |
| Nexlify (operator platformy) | administrator platformy | `admin@nexlify.pl` |
| | weryfikacja firm (KYB) | `verification@nexlify.pl` |
| | moderator katalogu | `catalog@nexlify.pl` |
| | planista logistyki | `planner@nexlify.pl` |
| | kierowca (ekran 360 px) | `driver@nexlify.pl` |
| | finanse platformy | `finance@nexlify.pl` |
| Firmy oczekujące na weryfikację | administrator | `admin@braci-nowak.pl`, `admin@pomorzebud.pl`, `admin@likwidator.pl` |

Pełna lista ról: [`backend/README.md`](../backend/README.md), sekcja „Demo logins”.

## 6. Proponowany przegląd (ok. 15 minut)

Każdy krok odpowiada scenariuszowi E2E, który przechodzi automatycznie na rzeczywistym backendzie
(`frontend/e2e/real-backend-*.spec.ts`); zrzuty ekranu z tych testów są w `docs/superpowers/w2-screens/`.

1. **Zamówienie u dwóch sprzedawców (E2E-01).** `purchaser@baltyk.pl`: katalog → dodać produkty dwóch sprzedawców do
   koszyka → złożyć zamówienie. Widać podział na zamówienia sprzedawców, faktury i płatność (bramka płatności FAKE
   ze stroną symulacji). `sales@agropol.pl`: zamówienie pojawia się do realizacji.
2. **Zapytanie ofertowe (E2E-02).** `purchaser@baltyk.pl`: nowe zapytanie (RFQ) → `sales@agropol.pl` /
   `sales@megatrade.pl` składają oferty → porównanie ofert z kosztem całkowitym (landed cost) → wybór → zamówienie.
3. **Magazyn.** `warehouse@agropol.pl`: przyjęcie PZ, wydanie WZ, partie z datą ważności (FEFO), śledzenie
   i wycofanie partii.
4. **Logistyka i trasy (VRP).** `planner@nexlify.pl`: planowanie tras konsolidowanych z mapą i oszczędnością względem
   dostaw pojedynczych; `driver@nexlify.pl`: ekran kierowcy z potwierdzeniem dostawy (zdjęcia POD).
5. **Weryfikacja firm (KYB).** `verification@nexlify.pl`: sprawy weryfikacyjne firm oczekujących, punktacja ryzyka.
6. **Analityka.** `admin@agropol.pl`: karta wyników sprzedawcy, przychody i marża.

Szczegółowy scenariusz z kolejnością ekranów: [`docs/demo-scenario.md`](demo-scenario.md).

## 7. Testy

```bash
# backend: testy jednostkowe i integracyjne jednej usługi (Testcontainers — wymaga działającego Dockera)
cd backend/orders && ./gradlew test                   # raport: build/reports/tests/test/index.html
cd backend/orders && ./gradlew check                  # + pokrycie JaCoCo (próg 75 %) i reguły ArchUnit

# frontend: typy, lint, testy jednostkowe
cd frontend && corepack pnpm typecheck && corepack pnpm lint && corepack pnpm test

# E2E Playwright na danych testowych (sam uruchamia Vite)
cd frontend && corepack pnpm exec playwright install chromium && corepack pnpm test:e2e

# E2E na rzeczywistym backendzie (wymaga działającego wariantu A, sekcja 3)
cd frontend && E2E_REAL_BACKEND=1 corepack pnpm exec playwright test e2e/real-backend-e2e01-golden-path.spec.ts
```

Testy backendu jednej usługi trwają kilka minut; uruchamianie wszystkich usług naraz na komputerze z 16 GB RAM nie
jest zalecane. Testy wydajnościowe k6: [`perf/README.md`](../perf/README.md). Opis potoku CI:
[`docs/ci.md`](ci.md).

## 8. Wariant B — Kubernetes w chmurze

Budowanie obrazów, konfiguracja, klucze i wdrożenie w zarządzanym klastrze (AKS, GKE, EKS) opisuje
[`docs/WDROZENIE-KUBERNETES.md`](WDROZENIE-KUBERNETES.md). W klastrze logowanie odbywa się **wyłącznie przez SSO**
Keycloak (logowanie hasłem przez API jest wyłączone, ADR-022). Konta i hasło są takie jak w sekcji 5, a panelu zmiany
ról nie ma, bo to wersja produkcyjna interfejsu.

## 9. Zatrzymanie i sprzątanie

```bash
pkill -f 'SNAPSHOT.jar'                                        # zatrzymać usługi backendu
# Vite: Ctrl+C w jego terminalu
docker compose -f Configuration/compose.yml down               # zatrzymać infrastrukturę (dane zostają w wolumenach)
docker compose -f Configuration/compose.yml down -v            # jw. i usunąć dane (następny start = czyste dane demo)
```

## 10. Najczęstsze problemy

| Objaw | Przyczyna i rozwiązanie |
| :-- | :-- |
| `./gradlew bootJar` kończy się błędem | najczęściej brak JDK 26 w `PATH` / `JAVA_HOME` albo brak internetu przy pobieraniu zależności |
| usługa nie osiąga `UP` | na wolnym komputerze start trwa do kilku minut; sprawdzić `docker compose -f Configuration/compose.yml ps` (infrastruktura „healthy”) i `logs/<usługa>.log` |
| `UnsupportedClassVersionError` przy starcie Gateway | uruchomiono go na JDK 25 — uruchomić `java` z JDK 26 (`java -version`) |
| port zajęty przy `docker compose up` | inna instancja PostgreSQL/Redis/Kafki na 5432/6379/9092 — zatrzymać ją |
| `corepack pnpm` kończy się błędem pobierania lub weryfikacji pnpm | zaktualizować corepack: `npm install -g corepack@latest` |
| logowanie zwraca błąd 503 | Keycloak jeszcze startuje albo usługa `users` nie wystartowała — odczekać, sprawdzić http://localhost:8090/actuator/health |
| brak danych demo / chcę zacząć od nowa | `pkill -f 'SNAPSHOT.jar'`, `docker compose -f Configuration/compose.yml down -v`, a następnie kroki 3.1–3.3 |
