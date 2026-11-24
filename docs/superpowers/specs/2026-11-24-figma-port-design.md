# Figma → frontend port — design

Date: 2026-11-24 · Branch: `feat/figma-port` · Figma file `zQOUNHgUz6C9AAqx8m8P4q` ("Nexlify SCM — Design System & Prototype")

## 1. Intent

Bring every workflow (PF-01…PF-15) and every screen, dialog and drawer from the Figma file into the React
frontend (`frontend/`), built from one shared component library with no duplicated patterns. Figma is the
visual and structural source of truth; the Obsidian vault (`~/Documents/Obsidian/DYPLOMA`, folder `80-Design`)
is the source of truth for behaviour, routes, copy, roles and states.

Success = every Figma frame (base screen + its overlays + its E/L/X/S states) has a route or overlay in code that
visually matches the Figma screenshot, every prototype flow is clickable end to end, `pnpm typecheck`,
`pnpm test`, `pnpm build` and the e2e route smoke test pass.

### Non-goals
- Backend changes. Missing endpoints are covered by fixtures (§4.3), not by new Java code.
- Dark/tablet frames are not ported as separate screens — they are verified as the same screen under
  `.dark` and at 1024 px.
- Keycloak theme (SCR-003) is out of scope for the SPA (it is a Keycloak theme), but SCR-002/004 are in.
- Code Connect mappings in Figma (phase 7 of the design plan) — optional, after components stabilise.

### Anti-goals (failure even if it "works")
- A pattern implemented twice (two tables, two KPI cards, two status maps, two filter bars).
- Hardcoded hex/px values copied from Figma instead of tokens.
- Silent mock fallback when a real API call fails.
- Toast-only mutations (data on screen must update).
- Pages that are layer-by-layer transcriptions of Figma (absolute positioning, magic numbers).

## 2. Inputs (read these before building)

| Doc | What |
|---|---|
| `docs/figma-port/figma-inventory.md` | every component set + variant ids, tokens, every frame id per page (base / Dark / Tablet / states / overlays) |
| Vault `80-Design/86.00…86.08` | per-workspace screen notes with node-ids and screenshots |
| Vault `10-Requirements/03 …RBAC` §5.1 | role codes ↔ role names ↔ company capabilities |
| Vault `30-Services/frontend/14` | frontend stack canon (note: its workspace↔role table is older than 82 — 82 wins) |

Known duplication hot spots in current code (2026-11-24 audit): hand-written `<table>` in 29 route files; `KpiCard`
×4 and `StatCell` ×4 local copies; segmented filter chips in 13 routes; `KYC_TONE`/`ROLE_LABEL_KEY` maps copied in
4 files; ~19 inline empty states; `LIFECYCLE_STEPS` steppers ×2; mocks inline in 11 routes and in
`hooks/useScmQueries.ts`. `pnpm build` was red because `cn` locale lacks keys.
| Vault `80-Design/82 - Реестр экранов и состояний.md` | **route + states for every SCR/DLG/DRW id** (authoritative for routes) |
| Vault `80-Design/84 - Карта взаимодействий и прототипа.md` | per-element action table `[A:{ID}.{nn}]` → target (wire onClick from this) |
| Vault `80-Design/85 - Контент и микрокопирайт (PL).md` | Polish copy, error texts for API codes, empty/loading/toast patterns |
| Vault `80-Design/81 - Дизайн-система — токены и компоненты.md` | tokens (exact oklch), status→tone→icon→label maps per state machine |

## 3. Decisions

Owner decisions (asked 2026-11-24):
- **D-A Data:** real API via React Query hooks; when the endpoint does not exist, the hook returns typed fixtures
  built from the Figma demo data (Hurtownia Bracia Nowak, ChemPol S.A., ZAM/2026/11/0142 …) marked `// TODO(api)`.
  One global switch (`VITE_FIXTURES=true|false` + dev toggle) decides; **no silent fallback on error**.
- **D-B Figma is source of truth:** routes and screens follow Figma + vault note 82. Current pages without a Figma
  counterpart are deleted; their old URLs redirect to the closest Figma screen. (History stays in git.)
- **D-C Forms:** react-hook-form + zod (existing `components/forms/common`). Remove unused `@tanstack/react-form`
  and `@tanstack/zod-form-adapter`.

From the vault (not re-asked):
- Tokens: Petrol primary / Steel neutrals, IBM Plex Sans + Mono, status tones, workspace markers, route colours
  (81 §2). Light + Dark.
- Languages: `pl` primary, `en` secondary; `ru` kept for developers; `cn` removed (it breaks `validate:locale`).
- Role model: new roles (03 §5.1 / 82): OWN, BUY, SAL, WOP, WSV, CFN, ADM, VER, CAT, PLN, DSP, HUB, DRV, FIN, MOD.
  Old roles (BUYER, SUPPLIER, ADMIN, CUSTOMER…) removed from guards.
- Workspaces: `/buyer`, `/supplier` (Sprzedaż), Magazyn under `/supplier/inventory|loading|orders?view=fulfillment`
  with its own sidebar, `/logistics`, `/driver` (mobile 390), `/admin` (+ `/admin/finance`, `/admin/risk`),
  `/company`. Shared: `/`, `/auth/*`, `/workspace`, `/notifications`, `/settings/*`.
- Formatting: one `lib/format.ts` (pl-PL, Europe/Warsaw, money as strings, NIP/IBAN/doc numbers mono).

My calls (builder may revise with reason):
- **C-1 i18n split:** locale JSON split per workspace (`src/locales/{pl,en,ru}/{common,shell,buyer,supplier,warehouse,logistics,driver,finance,admin,company}.json`),
  statically imported and merged into the single `translation` namespace, so parallel workspace work never
  edits the same file. Type generation and validation scripts updated to read the merged result.
- **C-2 Data layer split:** `hooks/useScmQueries.ts` (2131 lines) is split into `src/api/<domain>/{queries.ts,fixtures.ts,types.ts}`
  with a central `src/api/query-keys.ts`; hand-written fetch clients go through one `http.ts` (auth, tenant headers,
  ProblemDetail → typed error, Idempotency-Key on mutations).
- **C-3 Overlays are URL-addressable** where 84 says they are reachable by link (`?dialog=DLG-108`) otherwise local
  state; DRW = right `Sheet` 560, driver DLG = bottom `Drawer` (vaul).
- **C-4 Workspace menus** live in `src/workspaces/<ws>/menu.ts`, filtered by role via `useCan`.

## 4. Architecture

### 4.1 Layering (one direction only)
```
tokens (styles.css)  →  ui/ (shadcn primitives)  →  components/ (app + domain components)
   →  patterns/ (ListPage, DetailPage, WizardPage, DashboardPage, SettingsPage, Shell, MobileShell, StateFrame)
   →  routes/<ws>/… (composition only: data hook + pattern + domain components)
```
A route file may not contain a `<table>`, a KPI card, a status map, a filter chip row, an empty state or a
stepper written by hand — those exist once in `components/` or `patterns/`.

### 4.2 Component library (Figma set → code)
Primitives to add with shadcn CLI: table, popover, radio-group, switch, progress, avatar, scroll-area, calendar,
command, toggle, toggle-group, accordion, hover-card, slider, drawer (vaul), chart (recharts), pagination.

App/domain components (one file each, under `src/components/<group>/`), mapped 1:1 to Figma component sets in
`figma-inventory.md` with variant properties as typed props: StatusChip (+ `status-meta.ts` with every state
machine from 81 §3), TierBadge, Money, DocumentNumber, PriceSourceTag, KpiCard, Chart wrappers, DataTable
(TanStack Table: density, selection, sort, sticky header, column visibility, skeleton/empty, card-list at 390),
FilterBar, Pagination, PageHeader (List/Detail), WizardStepper, EmptyState, ErrorState (Error/NoPermission/Offline/NotFound),
FormDialog, ConfirmDialog, DetailSheet, NumberStepper, FileUpload, DatePicker, Combobox, RadioCard,
OfferRow, TierPriceTable, MarginMeter, QuoteBreakdown, DeliveryWindowOption, OrderTimeline, CountdownTimer,
MapPanel, RouteLegendItem, LoadBar, TruckLoadPlan, StopCard, OfflineBanner, SignaturePad, PhotoCapture,
ScannerView, DockTimeline, HuScanList, BatchTraceGraph, CostAllocationTable, ComparisonMatrix, AwardAllocationRow,
RegistryCheckCard, RiskFactorList, DocumentChecklist, ImportReport, WebhookDeliveryRow, NotificationItem,
WorkspaceCard, Brand/Logo. Existing `status-badge`, `money-display`, `page-header`, local `KpiCard`/`StatCell`
copies are replaced by these.

### 4.3 Data
`src/api/<domain>/queries.ts` exports `useXQuery/useXMutation`. Each calls the real client unless
`fixturesEnabled()`; in fixture mode it resolves typed fixtures (with simulated latency) and mutations update
an in-memory store so screens visibly change. Errors surface through `ErrorState`/form errors; never swapped
for fixtures.

### 4.4 Screen porting procedure (per screen)
1. Read the screen's row in vault 82 (route, roles, states) and 84 (actions).
2. `get_design_context` on the base frame (skill `figma-design-to-code`), screenshot = visual target.
3. Compose from patterns + components; add a component only if no existing one can express it (and add it
   to `components/`, not the route).
4. Copy from 85 into `src/locales/pl/<ws>.json` (+ `en`).
5. Implement the E/L/X/S state frames listed in the inventory for that screen.
6. Render in the browser (light, dark, 1024; 390 for driver) and compare with the Figma screenshot; fix.
7. Add the route to `e2e/routes.spec.ts`.

## 5. Phases

| # | Phase | Output |
|---|---|---|
| 0 | Foundation | tokens + fonts, `format.ts`, i18n split + pl/en, cn removed, role model + workspace guards (incl. driver/company/warehouse/finance), data layer split + fixtures switch, build green |
| 1 | Primitives + core components | shadcn additions, StatusChip/status-meta, DataTable, FilterBar, KpiCard, EmptyState/ErrorState, PageHeader, WizardStepper, Money, DocumentNumber, dialogs/sheets |
| 2 | Patterns + Shell | Shell (Sidebar ×7 ws with markers, Topbar, banners), MobileShell, List/Detail/Wizard/Dashboard/Settings/State patterns; screens 00 Auth & Shell (SCR-001…016, DRW-001, DLG-001…012) |
| 3 | Domain components | the rest of §4.2 |
| 4 | Workspace screens | batches per flow: PF-01 golden path first, then PF-02 RFQ, PF-03 product, then remaining screens per workspace (buyer, seller, warehouse, logistics, driver, finance, admin, company) |
| 5 | Cleanup + verification | delete superseded pages + redirects, dead code from audit §9, e2e flows PF-01…03, full build |

Phases 0–3 are sequential. In phase 4 independent workspaces run in parallel (they touch disjoint folders
thanks to C-1/C-2/C-4).

## 6. Left to the builder
Exact file names inside the layering, fixture contents beyond the Figma demo data, which overlays are
URL-addressable (per 84), Recharts styling details, how the dev fixtures toggle is surfaced in the UI.
