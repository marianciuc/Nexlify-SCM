# RAL fan-deck redesign — executor brief

Read first: `frontend/src/styles.css` (new tokens — the contract), `PRODUCT.md`, and the approved first-viewport sketch
`.impeccable/mocks/decision/assigned.html` (screenshot of the intent; it is a thumbnail, not markup to paste).

## World in one paragraph
Every colour in Nexlify is a named industrial enamel swatch (RAL) and never appears without a label or code.
Gentian-blue rail (`bg-sidebar`), traffic-white ground (`bg-background`), white cards with 1px `border-border`,
jet-black ink. **Signal yellow (`bg-signal text-signal-foreground hover:bg-signal-hover`) = the primary action and
the current-selection marker.** `primary` (gentian blue) = links, focus ring, checked controls, secondary emphasis.
Flat enamel: no gradients, no glass/blur, no decorative shadows (overlays only: `shadow-md`/`shadow-lg`).
Radii are near-square: `rounded-sm` 2, `rounded-md` 3 (fields, buttons), `rounded-lg` 4 (cards, dialogs).

## Type
Barlow (`font-sans`) for UI; `type-label` (Barlow Semi Condensed, 11px caps, +6% tracking) for table headers,
field-group labels, swatch codes, KPI labels; JetBrains Mono (`type-mono`, `font-mono`) only for identifiers,
document numbers, amounts and quantities (tabular). Working-screen headings ≤ 24px. Rank by weight and case.

## Swatch form = state (signature, never colour alone)
Utilities in styles.css: `swatch-solid` (done/live), `swatch-hatched` (pending/in progress), `swatch-outline`
(stale/idle/neutral), `swatch-struck` (cancelled). Set the enamel with `[--swatch:var(--status-success-border)]`
or `style={{'--swatch': 'var(--ws-buyer)'}}`.
Tone → form: success/info/danger → solid · progress/warning → hatched · neutral → outline · muted → struck when the
status means cancelled/void/rejected/expired, else outline.

## Motion (Operate mode)
140 ms feedback, 200 ms state, 260 ms overlay, `ease-[var(--ease-out)]` (expo out). Exit faster than entrance.
No page-load choreography, no hover lifts that move elements, no bounce. GSAP (`gsap`, `@gsap/react` `useGSAP`)
is installed for the ONE authored moment (workspace fan deck) and selection-marker travel; everything else is CSS.
Always respect `prefers-reduced-motion` (gsap.matchMedia or skip).

## Bans (craft floor)
- No eyebrow/kicker above headings. No 01/02 numbering of nav items. No unicode glyphs/emoji as icons — lucide only.
- No one-sided coloured bar on a rounded box (left border stripes on rows/cards/alerts). Use full border, tint, or a
  leading swatch/icon. (Exception: the rail's active item may use a full-height yellow marker because the item is a
  square row flush with the rail edge — keep it.)
- No hardcoded hex/px colours in components — tokens only. No `rounded-full` pills for status (swatch plates instead);
  avatars/dots may stay round.
- Hover/focus/disabled/loading/error states for every interactive component. Focus = 2px ring offset 2px.

## Non-negotiables
- Do NOT change component APIs (props, exports, data-slot, data-testid, aria attributes, text) — 200+ screens and
  unit + Playwright tests depend on them. Restyle only; add optional props if truly needed.
- Do NOT touch files outside your assigned list. Do not run `git commit`.
- After edits run in `frontend/`: `corepack pnpm typecheck` and `corepack pnpm lint` and the relevant
  `corepack pnpm vitest run <dir>`; fix what you broke. Report: files changed, what each now looks like, test output.
