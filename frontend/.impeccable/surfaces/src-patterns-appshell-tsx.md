---
version: 1
slug: "src-patterns-appshell-tsx"
primary_target: "src/patterns/AppShell.tsx"
related_targets: ["src/styles.css"]
---

# Surface: Nexlify SCM app (all workspaces)

Scope: whole authenticated app + auth screens. Mode: Operate. Audience: every role of the Polish B2B wholesale chain (see PRODUCT.md). Constraints: tests/behaviour unchanged; data readability must improve; must not read as a generic SaaS template.

## Direction contract

THESIS: Every colour in Nexlify is a named industrial enamel swatch carrying its code — roles, stages and statuses read like chips from a RAL fan deck. Refuses the grey-shell + one-blue-accent SaaS default.

OWN-WORLD: Gentian-blue (RAL 5010) navigation rail, traffic-white content ground, white cards on 1px warm-grey rules, jet-black ink. Signal yellow (RAL 1003) = primary action and current selection. Traffic red/green/orange, sky blue, blue-lilac as status and workspace enamels. Flat enamel only — no gradients, glass or soft shadows; radius 2–4 px. Barlow (UI) + Barlow Semi Condensed (labels, codes) + JetBrains Mono (identifiers, amounts).

STORY: Each role opens its workspace, sees where its orders stand in the chain, filters by a stage, and acts on rows whose state is legible by colour, code, label and swatch form at once.

FIRST VIEWPORT: Blue rail left (wordmark, fanned workspace swatch switcher (other workspaces peek behind the active chip), icon + label nav (no numbers — order carries no information), yellow active marker); 56 px white top bar with breadcrumb, search, company chip; page title + count with yellow primary on the right; order-chain strip of joined enamel stage tabs (code, name, count; active solid, pending hatched); filter row; dense 40 px table with mono amounts and swatch status chips.

FORM: RAL fan deck industrial colour standard, candidate 6 of 7 grounded; seed:b8841e3742673ddc. Signature interaction: the workspace swatch fan opens like a fan deck (GSAP stagger rotate); status chips encode state by swatch form (solid/hatched/outline/struck). Motion grammar: 120–220 ms, ease-out, one damped overshoot on selection marker travel; reduced motion = instant.

FINISH: unreviewed and undocumented is unfinished; this build ends with the finish review, the verdict, DESIGN.md, and every shipping raster carrying its provenance
