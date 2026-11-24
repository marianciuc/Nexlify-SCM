# Agent brief — Figma port (read before any work)

Repo `/Users/vladimirmarianciuc/Nexlify-SCM`, frontend in `./frontend`, branch `feat/figma-port`.
**No git write commands** (the orchestrator commits). `pnpm` is not on PATH → use `corepack pnpm …`; for
`corepack pnpm build` prefix `PATH=/private/tmp/claude-501/-Users-vladimirmarianciuc-Nexlify-SCM/357087cd-bddb-4f2c-8f66-0c4e91c42663/scratchpad/bin:$PATH`.
Do not add npm dependencies without saying why in your report.

## Sources of truth
- Contract: `docs/superpowers/specs/2026-11-24-figma-port-design.md` (layering, anti-goals, decisions D-A…C-4).
- Figma frames/components/tokens: `docs/figma-port/figma-inventory.md`.
- Vault `/Users/vladimirmarianciuc/Documents/Obsidian/DYPLOMA/80-Design/`:
  `82` routes + roles + states per screen id · `84` per-element actions `[A:ID.nn]` → targets ·
  `85` Polish copy, API error texts, empty/loading/toast patterns · `81` status/tier meta ·
  `86.0x` per-workspace screen notes. Flows: vault `40-Flows/`. Don't invent behaviour — look it up there;
  if it is truly absent, choose the simplest option consistent with neighbours and list it under "my calls".

## Figma access
Load skill `figma:figma-design-to-code` (Skill tool) first. Then ToolSearch
`select:mcp__plugin_figma_figma__get_design_context,mcp__plugin_figma_figma__get_screenshot,mcp__plugin_figma_figma__get_metadata`.
fileKey `zQOUNHgUz6C9AAqx8m8P4q`, sessionId `fe834d17-9fe8-4f93-8e18-d21be20f8aa3` on every call.
Design context output is a reference: translate to our components + tokens, never paste absolute layouts or hex.
Overlay frames (DLG/DRW) are full copies of the parent screen + scrim + dialog: request the dialog child node.

## What already exists (reuse, never re-create)
- Tokens: `src/styles.css` (status-*, ws-*, route-*, chart-*, petrol/steel, `type-*` typography utilities).
- Format: `src/lib/format.ts` (money strings, dates Europe/Warsaw, NIP, IBAN, counts).
- Access: `src/lib/access` (`useCan`, `can`, roles, workspaces, screens.ts from note 82).
- Data: `src/api/<domain>/{queries,fixtures,types}.ts`, `src/api/http.ts`, `fixturesEnabled()`; add new hooks
  there (fixtures with Figma demo data: Hurtownia Bracia Nowak, ChemPol S.A., ZAM/2026/11/0142, DST/2026/11/0087,
  TR-0412 …; `// TODO(api)` when no endpoint). Fixture mutations must update the store so the screen changes.
- UI primitives: `src/components/ui/*` (shadcn incl. table, chart, drawer, calendar, command…).
- Components: `src/components/data` (DataTable, DataPagination, FilterBar, SegmentedFilter, KpiCard, KpiGrid, StatCell),
  `layout` (PageHeader, Section, DetailLayout), `feedback` (EmptyState, ErrorState, LoadingState), `charts`,
  `status` (StatusChip + status-meta, TierBadge), `money` (Money, QuantityDisplay, DocumentNumber, PriceSourceTag),
  `forms` (FormField, NumberStepper, FileUpload, DatePicker, Combobox, RadioCard, SwitchField, SliderField + forms/common),
  `overlays` (FormDialog, ConfirmDialog, DetailSheet, MobileDrawer, useUrlDialog, toast), `wizard` (WizardStepper, WizardFooter).
  Gallery: `/dev/components` (sections auto-loaded from `src/dev/gallery/*.tsx`).
Before creating anything: `grep -r` for it. If an existing component almost fits, extend it with a
backward-compatible prop. New shared components go to `src/components/<group>/`, never into a route file.

## Route files = composition only
A route file contains: data hooks, a pattern/layout, components, handlers. No hand-written `<table>`, KPI cards,
status maps, filter chips, empty states, steppers. Long screens → split into `src/features/<workspace>/<screen>/` section components.

## Per screen
1. 82 row (route, roles, states) + 84 actions. 2. get_design_context on the base frame. 3. Compose. 4. Copy from 85
into `src/locales/{pl,en,ru}/<file>.json` (ru may equal en; only your assigned file/top-level key). 5. States E/L/X/S
listed in the inventory. 6. Overlays wired to their parent (URL `?dialog=` via useUrlDialog when 84 links to them).
7. Add route to `frontend/e2e/routes.spec.ts` if you own that file in your brief, else list it in the report.

## Verify (mandatory, evidence in report)
`corepack pnpm typecheck`, `test`, `lint` (0 errors), `validate:locale`. Then run vite dev on a free port and
render each screen in a real browser (Playwright + cached chromium headless shell, as earlier agents did; scripts
in the scratchpad `smoke*.cjs`) at 1440 light + dark (and 1024; 390 for driver), compare with
`get_screenshot` of the Figma frame, fix mismatches, save `scratchpad/<prefix>-<ID>.png`. Stop the dev server.

## Phase 4 rules (screen batches run in parallel)
- Patterns exist in `src/patterns/` (ListPage, DetailPage, WizardPage, DashboardPage, SettingsPage, StateFrame,
  MobileShell/MobilePage) and shell components in `src/components/shell/` — every screen uses them.
- Ownership per batch is in your prompt: route folder(s), `src/features/<ws>/**`, one locale file
  (`src/locales/{pl,en,ru}/<ws>.json`), and your workspace menu `src/workspaces/<ws>/menu.ts` (update to the
  Figma sidebar items of your screens). Other batches run at the same time in other workspaces.
- Shared files you may need (`src/api/<domain>/*`, `src/lib/access/screens.ts`, `e2e/routes.spec.ts`,
  `src/components/**`): make small additive edits only, re-read right before editing, never reformat or
  reorder whole files. Do not run prettier on files you don't own.
- Existing route at the same path as a Figma screen → rewrite it in place to the Figma screen. Existing routes
  with no Figma counterpart in your batch: leave them, list them in the report (cleanup is phase 5).
- Dev server: use the port given in your prompt. `src/routeTree.gen.ts` is regenerated by the router plugin;
  never hand-edit it.
- Do not edit `src/components/{ui,data,layout,feedback,status,money,forms,overlays,wizard,domain,shell}`
  beyond backward-compatible additions you explain in the report.

## Lessons from wave 1 (apply)
- Shared helpers now exist: `components/layout/KeyValueList`, `components/data/FacetMenu`, DataTable `renderSubRow`,
  `DetailSheet` width 880, `DetailPage` `above/below`, `WizardPage` `notice`, menu items `activeFor`, `lib/csv.ts`,
  `api/fixture-scenario.ts` (`?scenario=` to show E/X/S states in fixture mode — use it for your variants).
  Feature-local helpers in `features/supplier/common` and `features/buyer/shared` — reuse instead of re-creating.
- The global mutation retry no longer retries 4xx — do NOT add `retry: false`.
- Money is always grouped (`2 885,12 zł`) by `lib/format`.
- Parallel dev servers reload each other via `routeTree.gen.ts`. For flow checks use
  `VITE_FIXTURES=true vite build --outDir <scratchpad dir>` + `vite preview --port <yours>` or a scratchpad
  vite config with HMR off. Never leave temp config files in `frontend/`.
- Figma MCP (Education plan) rate-limits. Fetch base frames first, then overlays, then variants; on a limit, wait and
  retry once, then fall back to vault `80-Design/figures/**` PNGs + note 82 text, and list every frame you could
  not compare under "not verified against Figma".
- The scratchpad can be wiped; keep nothing there that you need later.
- Existing links from wave-1 screens already point at future routes (e.g. `/buyer/invoices/<FV>?dialog=DLG-109`,
  `/buyer/claims/<SPR>`, `/supplier/offers/$offerId`, `/supplier/inventory/documents/new?type=PZ`,
  `/supplier/inventory/batches/:id`, `/company/locations`, `/company/verification`, `/buyer/dashboard`,
  `/supplier/profit`): if a screen of yours is one of these, use exactly that path (check note 82).
- You do not own `e2e/routes.spec.ts`: list the paths to add in your report.

## Report
Files created/changed · screens done (ID → route) · new shared components · "my calls" · deviations ·
verification output · undone items.
