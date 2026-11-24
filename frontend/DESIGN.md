# Nexlify SCM — frontend design system

Source of truth: Figma `zQOUNHgUz6C9AAqx8m8P4q` ("Nexlify SCM — Design System & Prototype") and vault note
`80-Design/81 - Дизайн-система — токены и компоненты` (tokens, status maps) + `85` (Polish copy and formats).
The code contract is **`src/styles.css`** — this file only summarises it. Port plan:
`docs/superpowers/specs/2026-11-24-figma-port-design.md`.

## Principles (81 §1)
- One primary colour — **Petrol** (`petrol-700` #01606e, dark `petrol-300` #80ccdb); neutrals — **Steel**.
- Workspace colours are markers only (3 px bar / icon), never button colours.
- No gradients, glass/blur, ALL CAPS labels or "→" in buttons. Dense "work tool" layout, 14/20 base text.
- Colour is never the only signal: status chips always carry icon + text.
- Hardcoded hex/px from Figma are forbidden in components — use the tokens below.

## Colour tokens (Light in `:root`, Dark in `.dark`, exposed via `@theme inline`)
| Group | CSS variables | Tailwind examples |
|---|---|---|
| shadcn semantic | `--background --foreground --card --popover --primary --secondary --muted --accent --destructive` (+ `-foreground`), `--border --input --ring` | `bg-primary text-primary-foreground border-border` |
| feedback | `--success --warning --info` (+ `-foreground`) | `bg-success text-success-foreground` |
| scrim | `--overlay` | `bg-overlay` |
| sidebar | `--sidebar`, `--sidebar-{foreground,primary,primary-foreground,accent,accent-foreground,border,ring}` | `bg-sidebar` |
| charts | `--chart-1..5` | `fill-chart-1` |
| status tones | `--status-{neutral,info,progress,warning,success,danger,muted}-{bg,fg,border}` | `bg-status-warning-bg text-status-warning-fg border-status-warning-border` |
| map routes | `--route-1..8` (colour + number, repeat after 8) | `bg-route-3` |
| workspaces | `--ws-{buyer,seller,warehouse,logistics,driver,platform,company}` | `bg-ws-buyer`, `text-ws-logistics` |
| primitives | `--petrol-50..950`, `--steel-50..950` | `bg-petrol-700` (prefer semantic tokens) |

Values are oklch with the Figma hex in a comment; contrast pairs are verified in 81 §2.4 (WCAG 2.2 AA, 0 failures).

## Typography
IBM Plex Sans 400/500/600 (`--font-sans`) and IBM Plex Mono 400/500 (`--font-mono`), loaded in `index.html`.
13 Figma text styles → `type-*` utilities in `styles.css`:
`type-display` 30/36 · `type-heading-1` 24/32 · `type-heading-2` 20/28 · `type-heading-3` 16/24 ·
`type-body` 14/20 · `type-body-strong` · `type-body-lg` 16/24 · `type-body-lg-strong` · `type-caption` 12/16 ·
`type-caption-strong` · `type-kpi` 28/32 tnum · `type-mono` 13/20 · `type-mono-strong`.
Identifiers (NIP, GTIN, HU, IBAN, document numbers) use `type-mono`; amounts/table numbers `tabular-nums`, right-aligned.

## Spacing, radius, elevation, motion
- Spacing: Tailwind 4 px scale (0.5…24). Inside fields 8–12, between fields 16, between sections 24–32.
- Radius: `rounded-sm` 6 · `rounded-md` 8 (fields, buttons) · `rounded-lg` 10 (cards, dialogs) · `rounded-xl` 14 · `rounded-full` (chips).
- Shadows: `shadow-xs…xl` = Figma `shadow/*` tinted steel-950 (sm cards, md popovers, lg dialogs, xl toasts).
- Motion: 150 ms hover, 200 ms popover/tab, 250 ms dialog/sheet, `ease-out`; reduced motion disables animation.
- Focus: 2 px `ring` outline, 2 px offset.

## Layout
Desktop 1440 (sidebar 256 / 64 collapsed, topbar 56, content padding 32), tablet 1024 (sidebar collapsed),
driver mobile 390 (bottom bar 72, 48 px targets). Tables hide secondary columns at 1024, become card lists at 390.

## Formatting and copy
All numbers, money, dates and identifiers go through `src/lib/format.ts` (pl-PL by default, Europe/Warsaw,
money as decimal strings, `—` for missing KPIs). UI text lives in `src/locales/{pl,en,ru}/*.json`
(see `src/locales/README.md`); Polish is primary.
