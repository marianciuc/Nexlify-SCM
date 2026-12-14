---
name: Nexlify SCM
description: B2B wholesale supply-chain workspaces, coloured like a RAL fan deck.
colors:
  enamel-gentian-5010: "oklch(0.372 0.097 259.2)"
  enamel-sky-5015: "oklch(0.543 0.121 247.3)"
  enamel-signal-1003: "oklch(0.813 0.167 82.0)"
  enamel-traffic-orange-2009: "oklch(0.635 0.185 42.2)"
  enamel-traffic-red-3020: "oklch(0.536 0.202 27.9)"
  enamel-traffic-green-6024: "oklch(0.542 0.118 162.3)"
  enamel-blue-lilac-4005: "oklch(0.575 0.087 292.3)"
  enamel-traffic-purple-4006: "oklch(0.476 0.146 342.0)"
  enamel-honey-1005: "oklch(0.629 0.127 87.8)"
  enamel-anthracite-7016: "oklch(0.360 0.011 236.9)"
  primary: "oklch(0.439 0.133 259.3)"
  primary-foreground: "oklch(1.000 0.000 0)"
  signal: "oklch(0.813 0.167 82.0)"
  signal-hover: "oklch(0.768 0.158 81.3)"
  signal-foreground: "oklch(0.205 0.006 271.1)"
  background: "oklch(0.958 0.007 97.4)"
  foreground: "oklch(0.205 0.006 271.1)"
  card: "oklch(1.000 0.000 0)"
  muted: "oklch(0.928 0.010 93.6)"
  muted-foreground: "oklch(0.480 0.011 258.4)"
  accent: "oklch(0.941 0.014 258.3)"
  accent-foreground: "oklch(0.321 0.085 259.2)"
  border: "oklch(0.869 0.011 95.2)"
  input: "oklch(0.630 0.014 91.6)"
  destructive: "oklch(0.536 0.202 27.9)"
  success: "oklch(0.542 0.118 162.3)"
  warning: "oklch(0.735 0.161 58.8)"
  info: "oklch(0.543 0.121 247.3)"
  sidebar: "oklch(0.372 0.097 259.2)"
  sidebar-foreground: "oklch(0.923 0.017 259.4)"
  sidebar-accent: "oklch(0.423 0.104 258.8)"
  sidebar-border: "oklch(0.454 0.104 257.9)"
  basalt-50: "oklch(0.973 0.005 95.1)"
  basalt-950: "oklch(0.187 0.006 271.1)"
typography:
  display:
    fontFamily: "Barlow, ui-sans-serif, system-ui, sans-serif"
    fontSize: "1.75rem"
    fontWeight: 700
    lineHeight: "2.125rem"
    letterSpacing: "-0.015em"
  headline:
    fontFamily: "Barlow, ui-sans-serif, system-ui, sans-serif"
    fontSize: "1.5rem"
    fontWeight: 600
    lineHeight: "1.875rem"
    letterSpacing: "-0.01em"
  title:
    fontFamily: "Barlow, ui-sans-serif, system-ui, sans-serif"
    fontSize: "1.25rem"
    fontWeight: 600
    lineHeight: "1.625rem"
    letterSpacing: "-0.005em"
  title-sm:
    fontFamily: "Barlow, ui-sans-serif, system-ui, sans-serif"
    fontSize: "1rem"
    fontWeight: 600
    lineHeight: "1.375rem"
  body:
    fontFamily: "Barlow, ui-sans-serif, system-ui, sans-serif"
    fontSize: "0.875rem"
    fontWeight: 400
    lineHeight: "1.25rem"
  caption:
    fontFamily: "Barlow, ui-sans-serif, system-ui, sans-serif"
    fontSize: "0.75rem"
    fontWeight: 400
    lineHeight: "1rem"
  label:
    fontFamily: "Barlow Semi Condensed, Barlow, ui-sans-serif, sans-serif"
    fontSize: "0.6875rem"
    fontWeight: 600
    lineHeight: "0.875rem"
    letterSpacing: "0.06em"
  kpi:
    fontFamily: "Barlow, ui-sans-serif, system-ui, sans-serif"
    fontSize: "1.75rem"
    fontWeight: 600
    lineHeight: "2rem"
    letterSpacing: "-0.01em"
    fontFeature: "tnum"
  kpi-mono:
    fontFamily: "JetBrains Mono, ui-monospace, Menlo, monospace"
    fontSize: "1.625rem"
    fontWeight: 600
    lineHeight: "2rem"
    letterSpacing: "-0.02em"
    fontFeature: "tnum, zero"
  mono:
    fontFamily: "JetBrains Mono, ui-monospace, Menlo, monospace"
    fontSize: "0.8125rem"
    fontWeight: 400
    lineHeight: "1.25rem"
    fontFeature: "tnum, zero"
rounded:
  swatch: "1px"
  sm: "2px"
  md: "3px"
  lg: "4px"
  xl: "6px"
spacing:
  "1": "4px"
  "2": "8px"
  "3": "12px"
  "4": "16px"
  "5": "20px"
  "6": "24px"
  "8": "32px"
components:
  button-primary:
    backgroundColor: "{colors.signal}"
    textColor: "{colors.signal-foreground}"
    rounded: "{rounded.md}"
    padding: "8px 16px"
    height: "36px"
  button-primary-hover:
    backgroundColor: "{colors.signal-hover}"
  button-secondary:
    backgroundColor: "{colors.card}"
    textColor: "{colors.foreground}"
    rounded: "{rounded.md}"
    padding: "8px 16px"
    height: "36px"
  button-secondary-hover:
    backgroundColor: "{colors.muted}"
  button-ghost-hover:
    backgroundColor: "{colors.accent}"
    textColor: "{colors.accent-foreground}"
  input:
    backgroundColor: "{colors.card}"
    textColor: "{colors.foreground}"
    rounded: "{rounded.md}"
    padding: "4px 12px"
    height: "36px"
  card:
    backgroundColor: "{colors.card}"
    textColor: "{colors.foreground}"
    rounded: "{rounded.lg}"
    padding: "16px"
  table-cell:
    typography: "{typography.body}"
    padding: "8px 12px"
    height: "40px"
  table-head:
    typography: "{typography.label}"
    textColor: "{colors.muted-foreground}"
    padding: "0 12px"
    height: "36px"
  status-chip:
    typography: "{typography.caption}"
    height: "20px"
  kpi-plate:
    backgroundColor: "{colors.card}"
    typography: "{typography.kpi-mono}"
    padding: "16px 16px 12px"
  nav-item:
    textColor: "{colors.sidebar-foreground}"
    padding: "0 20px"
    height: "36px"
  nav-item-active:
    backgroundColor: "{colors.sidebar-accent}"
    textColor: "{colors.primary-foreground}"
  topbar:
    backgroundColor: "{colors.card}"
    height: "56px"
---

# Design System: Nexlify SCM

The code contract is `src/styles.css` (light tokens in `:root`, dark in `.dark`, exposed to Tailwind via `@theme inline`). This file describes it; when they disagree, the stylesheet wins and this file is stale. New tokens go into `:root` and `.dark`, then `@theme inline`.

## Overview

**Creative North Star: "The RAL Fan Deck"**

Every colour in Nexlify is a named industrial enamel. Roles, order stages and statuses read like chips pulled from a RAL colour standard: a flat plate of paint with its code printed beside it. The app is a work tool for every role in a Polish B2B wholesale chain, so the world is dense, square and legible first. A gentian-blue rail holds the navigation, the content sits on traffic-white ground with white cards on warm-grey hairlines, and ink is jet black.

Signal yellow is the single action colour: the primary button, the current selection, the rail's active marker, the focus ring on the rail. Everything else that carries hue is a status or workspace enamel, and an enamel never appears without a label, a code, or an icon next to it. State is encoded twice: once by colour and once by the swatch's form (solid, hatched, outline, struck), so the meaning survives greyscale and colour-blind reading. The recurring shape is the joined enamel strip: order-chain stages and KPI plates are both rows of white plates joined by 1px rules, each with its enamel rule on top and its RAL code printed.

The surface is flat enamel. Nothing at rest casts a shadow; only overlays (dialogs, popovers, menus, toasts) lift. Corners are near-square, 1 to 6 px. Motion is short and mechanical: colour transitions at 140 ms, overlays at 260 ms, one damped overshoot when the rail marker travels, and the workspace switcher that fans open like a swatch deck.

**Key Characteristics:**
- Gentian rail (RAL 5010), traffic-white ground (RAL 9016), white cards, jet-black ink (RAL 9005).
- Signal yellow (RAL 1003) is the only action fill and the only selection marker.
- Every enamel carries its name, code or icon; colour is never the only signal. Workspace swatches, order-chain stages, KPI plates and chart legends all print their RAL code.
- Status is a swatch tile plus label, not a tinted pill.
- Swatch form encodes state: solid done/live, hatched pending, strip (outline form) idle, struck cancelled.
- Flat at rest, near-square corners, 1px hairlines; shadows belong to overlays only.
- Barlow for UI, Barlow Semi Condensed for uppercase labels and codes, JetBrains Mono for identifiers and amounts.
- Light and dark ("night shift") themes share every role.

## Colors

A small set of named industrial enamels on warm neutral basalt, with one yellow reserved for action.

All values are OKLCH in `src/styles.css`; the sRGB hex sits in a comment beside each token. Dark-mode values are lifted versions of the same roles and live in `.dark`.

### Primary
- **Signal Yellow, RAL 1003** (`signal`): the primary-action fill (default Button), the current-selection marker (rail bar, order-chain underline), the skip link, text selection tint (45 %), and the focus ring on the rail. Takes jet-black ink, never white. Hover darkens to `signal-hover`.
- **Gentian Ink** (`primary`): a readable gentian blue used as link colour, input focus border, caret, selected-card ring, `accent-color` for native controls and the global focus ring (`ring`). It is an ink, not a button fill.

### Secondary
- **Gentian Rail, RAL 5010** (`sidebar`, `enamel-gentian-5010`): the navigation rail and the auth hero panel. Rail hover and active rows step up to `sidebar-accent`; rail hairlines are `sidebar-border`. The rail footer prints "RAL 5010 · Enzianblau" beside an outline swatch.

### Tertiary (status and workspace enamels)
- **Sky Blue, RAL 5015**: info status, buyer workspace, chart and route series.
- **Blue Lilac, RAL 4005**: in-progress status, seller workspace.
- **Traffic Green, RAL 6024**: success status, logistics workspace, the third strip of the logo.
- **Traffic Orange, RAL 2009**: driver workspace, chart and route series.
- **Traffic Red, RAL 3020**: danger status, destructive actions, platform workspace.
- **Anthracite, RAL 7016**: company workspace.
- **Honey Yellow RAL 1005, Traffic Purple RAL 4006**: route series 7 and 8 only.

Status tones are a three-token set per tone (`status-{neutral,info,progress,warning,success,danger,muted}-{bg,fg,border}`): `border` is the full enamel and paints the swatch tile; `fg` is the readable ink for the chip label; `bg` is a pale tint kept for alerts, toasts, invalid fields and notification rows, never behind a status chip. Workspace enamels are `ws-{buyer,seller,warehouse,logistics,driver,platform,company}`; the static class map and RAL codes live in `src/components/shell/workspace-accent.ts`. Charts use `chart-1..5`, each bound to a printed code in `CHART_RAL` (`src/components/charts/chart-types.ts`: 1 RAL 5010, 2 RAL 2009, 3 RAL 6024, 4 RAL 4005, 5 RAL 3020); map routes `route-1..8` (colour plus number, repeat after 8).

### Neutral
- **Traffic White, RAL 9016** (`background`): page ground.
- **Plate White** (`card`, `popover`): cards, tables, top bar, inputs, overlays.
- **Jet Black, RAL 9005** (`foreground`): ink.
- **Basalt** (`basalt-50..950`): warm-grey scale. `muted` (#e9e7e0) for read-only fields and quiet fills, `muted-foreground` (#5a5e64) for secondary text, `border` (#d6d4cc) for every hairline, `input` (#8c8980) for field strokes (used at 60 to 70 % opacity at rest).
- **Overlay scrim** (`overlay`): basalt-950 at 52 % (black at 66 % in dark) under dialogs and sheets.

### Named Rules
**The One Signal Rule.** Signal yellow is the only action fill and the only selection marker. A screen has one yellow button; secondary actions are white plates or ghosts.

**The Labelled Enamel Rule.** An enamel swatch never stands alone. It sits beside its name, its RAL code, or an icon plus text. Workspace swatches print "RAL nnnn" in mono; chart legends and KPI plates print it in Label at 70 % ink. The printed code and the painted enamel must agree (OrderChainStrip resolves the colour from the code).

**The Marker-Not-Fill Rule.** Workspace enamels mark (swatch tile, 3px bar, rivet, switcher plate); they never fill a button.

## Typography

**Display Font:** Barlow (with ui-sans-serif, system-ui)
**Body Font:** Barlow (400/500/600/700)
**Label Font:** Barlow Semi Condensed (500/600), uppercase
**Mono Font:** JetBrains Mono (400/500), tabular and slashed zero

Fonts load from Google Fonts in `index.html`. Every role is a `type-*` utility in `src/styles.css`.

**Character:** Barlow is the lettering of road signs and plant floors: plain, slightly narrow, sturdy at small sizes. The semi-condensed cut gives the uppercase labels the feel of a stamped colour code, and the mono makes identifiers read as identifiers.

### Hierarchy
- **Display** (700, 28/34, -1.5 %): the auth hero line on the rail panel. Not used inside working screens.
- **Headline** (600, 24/30, -1 %): page titles (`PageHeader`), large auth cards.
- **Title** (600, 20/26, -0.5 %): auth card titles, section heads.
- **Title Small** (600, 16/22): card titles, dialog sections.
- **Body** (400 and 500 strong, 14/20): the base for tables, forms and prose. Body Large (16/24) for driver mobile and roomy forms.
- **Caption** (400 and 500 strong, 12/16): metadata, helper text, status chip labels.
- **Label** (Semi Condensed 600, 11/14, +6 %, uppercase): table heads, field group heads, KPI and key-value labels, menu group heads, RAL codes beside KPI captions and chart legend entries.
- **KPI Mono** (JetBrains Mono 600, 26/32, -2 %, tabular, slashed zero): KPI strip values.
- **KPI** (Barlow 600, 28/32, tabular): standalone big figures (donut centre, supplier scorecard).
- **Mono** (400 and 500 strong, 13/20, tabular, slashed zero): NIP, GTIN, HU, IBAN, document numbers, page counts, stage codes and counts in the order chain.

### Named Rules
**The 24px Ceiling Rule.** Working screens never set type above 24px. Rank comes from weight, case and position, not size; the 28px display lives only on the auth panel, and big figures (28px KPI, 26px KPI mono) are numbers, not headings.

**The Identifier Rule.** Anything a person might copy or compare (identifiers, amounts, codes) is JetBrains Mono with tabular figures; amounts and table numbers are right-aligned.

## Layout

Three canonical viewports, kept from the previous system and still true in code:

- **Desktop 1440**: gentian rail 256px (16rem), 48px wide when collapsed to icons; sticky 56px white top bar (breadcrumb, search, company chip); main content padding 32px horizontal, 28px vertical, 24px gap between blocks.
- **Tablet 1024**: the rail starts collapsed (`(max-width: 1024px)` in `AppShell`). Auth screens drop the 640px rail hero below 1024 (`lg`).
- **Mobile 390** (driver and small screens): below 768px the rail becomes an off-canvas sheet (288px), content padding 16px horizontal, 20px vertical; `MobileBottomBar` is a sticky 72px bar with 48px minimum targets and a full-width primary action. Data tables switch to stacked card lists below `md`.

Spacing is the Tailwind 4px scale. Inside fields 8 to 12px, between fields 16px, between sections 24px (32px on large forms). Density is a work tool's: 36px buttons and inputs, 36px table heads, 40px table rows, 36px rail rows.

The screen story is fixed: page title with mono count and the yellow primary on the right, then the order-chain strip (or the KPI strip on dashboards), then the filter row, then the dense table. The KPI strip is 1 column on mobile, 2 from `sm`, 3 or 4 from `lg`.

Breadcrumbs in the top bar shed ancestors as width drops: below `md` only the root and current crumb remain; below `sm` only the current crumb shows, carrying the workspace swatch itself.

**Formatting and copy.** All numbers, money, quantities, percentages, dates and identifiers go through `src/lib/format.ts` (pl-PL by default, Europe/Warsaw, money as decimal strings, `—` for missing KPIs). UI text lives in `src/locales/{pl,en,ru}/*.json` (see `src/locales/README.md`); Polish is primary.

## Elevation & Depth

Flat by default. Cards, tables, the top bar and the rail sit on 1px hairlines with no shadow; depth comes from the white plate against traffic-white ground and the gentian rail against both. Only things that float above the page get a shadow, tinted RAL 9005 with tight offsets.

### Shadow Vocabulary
- **xs** (`0 1px 0 0 rgb(22 23 26 / 0.04)`): map markers over tiles.
- **sm** (`0 1px 2px 0 rgb(22 23 26 / 0.06)`): larger map stop markers.
- **lg** (`0 12px 28px -6px rgb(22 23 26 / 0.22), 0 2px 4px 0 rgb(22 23 26 / 0.06)`): the one overlay shadow, shared by dialogs, alert dialogs, sheets, drawers, popovers, hover cards, menus, selects, toasts and the skip link.

`shadow-md` and `shadow-xl` are defined in the stylesheet but unused; prefer `lg` for anything new that floats.

### Named Rules
**The Only-Overlays-Lift Rule.** A surface at rest has no shadow. Hover changes border colour or tint, never elevation. Shadows mean "this floats above the page".

## Shapes

Enamel plates are near-square. Radius steps: 1px for swatch tiles, 2px (`sm`) for status chips and badges, 3px (`md`) for buttons, inputs and the order-chain strip, 4px (`lg`) for cards, dialogs and popovers, 6px (`xl`) rarely. Rail rows are square (0) and become 2px plates when the rail collapses. Full round is kept for avatars, map markers and the rail "rivet" (the pivot dot on workspace swatches).

Borders are 1px hairlines in `border`. The hatch is a -45° stripe: on swatch tiles and the order-chain band it is 2px enamel on a 6px period over a clear ground (`SWATCH_TILE_HATCH`), so two or three stripes read at 12px; the larger `swatch-hatched` utility keeps a 5px period over a 14 % tint. Hatch is never laid under text. Struck swatches use a single 1.5px diagonal. A 3px enamel rule tops each order-chain stage and KPI plate; a 3px signal bar under the order chain marks its selected stage; a 3px signal bar marks the active rail row.

### Named Rules
**The Clean-Plate Rule.** Pattern lives in the swatch, never under type. Labels, codes and counts always sit on a clean white plate or a solid enamel.

## Components

### Buttons
Flat enamel plates with a 1px press.
- **Shape:** slightly squared corners (3px), heights 28 / 32 / 36 / 40px; icon buttons 28 to 48px (48px is the driver touch target).
- **Primary:** signal yellow fill, jet-black ink, semibold, 36px high, 16px horizontal padding. Hover steps to `signal-hover`.
- **Secondary:** white plate with a 1px `border` hairline; hover fills `muted`.
- **Outline:** transparent with the `input` stroke at 70 %; hover fills `accent` and the stroke goes full.
- **Ghost:** no stroke; hover fills `accent` with gentian ink.
- **Destructive:** traffic red fill, white ink.
- **Link:** gentian ink, underline on hover, no press.
- **Hover / Focus:** colour-only transitions at 140 ms expo-out; `translate-y-px` on press; focus is a 2px `ring` with 2px offset. Loading shows a spinner before the unchanged label and sets `aria-busy`.

### Status chips (signature)
- **Style:** no plate, no border, no tint: a square enamel swatch tile (12px in tables at 20px row height, 14px in page headers at 24px) followed by the label in the tone's `fg` ink, caption size at 500.
- **Swatch tile:** 1px corners, the tone's enamel. Its form is the state: solid (success, info, danger) with a tiny knocked-out contrast icon; hatched (progress, warning; 1.5px stripes on a 3.5px period at +45°) and struck (cancelled codes, a single diagonal the other way, label also struck through) carry no icon, so the pattern itself must read. The idle form (neutral, muted) is not a square: it is a 14×5px borderless enamel strip at 70 %, a fan-deck swatch edge, so it can never read as an empty checkbox.
- **Source:** tone, icon and label come from `status-meta.ts` per state machine; the text is always rendered.

### Order chain strip (signature)
Joined enamel stage plates in one bordered strip (3px corners, 1px dividers), each at least 136px wide, scrolling horizontally on narrow screens. Each plate: an enamel band on top, the stage code in mono with the enamel's RAL code small at the right (10px mono), the label in body-strong, the count in 20px mono semibold. State by form: active is the solid enamel plate; pending is an 8px hatched band with a 1px enamel rule beneath it, text on clean white; done is a full 3px enamel rule; idle is the rule at 45 % with muted text. A known RAL code paints the stage in that enamel, so code and colour agree. The selection is a 3px signal-yellow bar under the strip that travels to the chosen plate (GSAP, 220 ms expo-out, width settling from 1.08 to 1 over 280 ms; instant under reduced motion, re-seated without animation on resize). As a filter, each plate is a toggle button (`aria-pressed`) with an inset focus ring.

### KPI strip (signature)
`KpiGrid` joins `KpiCard` plates into one bordered strip (4px corners, 1px rules between plates), the same family as the order chain. Each plate: a 3px enamel rule on top, an uppercase Label caption with its RAL code at the right, the value in KPI Mono, and a caption hint line (delta in mono strong with a trend icon, success or danger ink). No corner icons. Without a `tone`, the plate takes the chart enamel of its position (chart-1 to 5, repeating) with that enamel's RAL code; a `tone` (e.g. danger for overdue) swaps in the status enamel and its code. A standalone KpiCard is the same plate with its own border. Missing data shows `—` with a caption; loading is skeleton bars; error shows a red message and a ghost "Ponów".

### Chart legends
Each legend entry is a 12px solid swatch tile, the series label in foreground ink, then the enamel's RAL code in Label at 70 % muted ink.

### Cards / Containers
- **Corner Style:** 4px.
- **Background:** white plate (`card`) on traffic-white ground.
- **Shadow Strategy:** none (see Elevation).
- **Border:** 1px `border`; interactive cards darken to `input` on hover; selected cards take a gentian border plus inset 1px ring.
- **Internal Padding:** 16px; header title in Title Small, description in caption.

### Inputs / Fields
- **Style:** white plate, 1px `input` stroke at 60 % (full on hover), 3px corners, 36px high (48px `lg` for driver and auth).
- **Focus:** stroke turns gentian with a 1px gentian ring.
- **Error / Disabled:** traffic-red stroke over a 40 % danger tint with a trailing alert icon; read-only fields fill `muted`; disabled at 50 % opacity.

### Tables
36px head row in uppercase Label on a 50 % `muted` band; 40px body rows on 1px hairlines; hover and expanded rows tint `accent` at 40 %; selected rows take full `accent`. Amounts in mono, right-aligned; status in sm chips.

### Navigation
- **Rail:** gentian, 256px. Wordmark on top (the three-strip fan-deck mark: RAL 1003, 5015, 6024), then the workspace switcher, then (with no group caption) 36px nav rows of icon plus label in body-medium. Hover tints `sidebar-accent` at 60 %; the active row fills `sidebar-accent`, goes semibold white, and carries the 3px signal marker on its left edge. The marker travels between rows (200 ms expo-out with a 1.18 to 1 vertical overshoot over 260 ms). Footer prints the rail's own RAL code.
- **Workspace switcher:** the current workspace is a 40px enamel plate with a rivet, the semi-condensed uppercase name and its RAL code. At rest up to three other workspaces peek behind it as thin enamel edges, each 4px higher and turned 1° further on the rivet. Opening fades the peeks and fans one deck out from the rivet (GSAP, 260 ms expo-out, 25 ms stagger), each swatch with name and RAL code; the open trigger takes a 2px signal ring.
- **Top bar:** sticky, 56px, white, 1px bottom hairline: breadcrumb (current crumb carries the workspace swatch on phones), global search, notifications, company chip.
- **Mobile:** rail becomes an off-canvas sheet; actions move to the sticky bottom bar.

### Auth layout
Split screen at 1024px and up: a 640px gentian panel (wordmark, fanned workspace swatch deck with RAL codes, display hero line, mono stats with Label captions, RAL 5010 footer), and the form on white at max 400px. Below 1024px the panel drops and a compact brand lockup leads the form.

## Do's and Don'ts

### Do:
- **Do** use signal yellow (`bg-signal`) for exactly one primary action per view and for the current-selection marker.
- **Do** pair every enamel with its label, RAL code or icon plus text; print workspace codes as "RAL nnnn" in mono.
- **Do** encode state by swatch form as well as colour: solid done/live, hatched pending, strip (outline form) idle, struck cancelled.
- **Do** use status chips from `status-meta.ts` (`<StatusChip machine=... status=... />`): swatch tile plus label, no tinted plate.
- **Do** present related metrics or stages as one joined enamel strip (`KpiGrid`, `OrderChainStrip`), each plate with its enamel rule and RAL code.
- **Do** set identifiers, amounts and counts in JetBrains Mono with tabular figures, right-aligned in tables.
- **Do** keep surfaces flat on 1px hairlines; reserve `shadow-lg` for overlays.
- **Do** keep corners between 1 and 4px for plates, chips, fields and cards.
- **Do** use semantic tokens (`bg-card`, `text-muted-foreground`, `bg-status-warning-bg`) and add any new token to `:root`, `.dark` and `@theme inline` together.
- **Do** keep colour transitions at 140 ms, state changes at 200 ms and overlays at 260 ms, all expo-out; reduced motion makes them instant.

### Don't:
- **Don't** fill a button with a workspace enamel or with gentian; gentian is the rail and an ink.
- **Don't** use gradients, glass or backdrop blur; the only patterned fills are the hatched and struck swatch forms.
- **Don't** put a shadow on a resting card, table or bar, or lift on hover.
- **Don't** set type above 24px on working screens.
- **Don't** let colour be the only signal for a status, stage or workspace.
- **Don't** put status chips on tinted pills, put corner icons on KPI plates, or lay a hatch under text.
- **Don't** hardcode hex or px values from mocks in components; use the tokens.
- **Don't** reach for raw `basalt-*` or legacy `steel-*` primitives where a semantic token exists.
