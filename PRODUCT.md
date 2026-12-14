# Product

<!-- impeccable:product-schema 1 -->

## Platform

web

## Users

Every role of a Polish B2B wholesale supply chain, weighted equally (confirmed 2026-11-25):

- **Buyer (BUY/OWN)** — procurement staff at a company: catalogue, RFQ, offer comparison and award, cart/checkout, orders, invoices, claims.
- **Seller (SAL)** — supplier sales: offers, price lists, orders, contracts.
- **Warehouse (WOP/WSV)** — operators and supervisors: inventory, map, picking/loading, documents (WZ/PZ).
- **Logistics (PLN/DSP/HUB)** — planners and dispatchers: routes, fleet, shipments, hubs.
- **Driver (DRV)** — mobile 390 px: today's stops, proof of delivery, incidents.
- **Platform (ADM/VER/CAT/FIN/MOD)** — operators: company verification, catalogue moderation, finance, risk, disputes, audit.
- **Company owner** — members, roles, integrations, billing.

They use it at a desk all working day (drivers on a phone in a cab/at a dock) to move orders and goods between companies.

## Product Purpose

Nexlify SCM connects buyers, suppliers, warehouses and carriers of the Polish wholesale market in one multi-tenant platform: from request for quotation to delivered, invoiced and settled order. Success: each role finishes its daily queue quickly and can trust every number, status and document on screen.

## Positioning

One platform that carries the whole order chain across company boundaries — the buyer's RFQ, the seller's offer, the warehouse's loading document, the carrier's route and the driver's proof of delivery are the same object seen by different roles.

## Operating Context

- Polish documents and identifiers: NIP, GTIN, HU, IBAN, ZAM/WZ/PZ document numbers, PLN amounts, Europe/Warsaw time.
- Dense data work: tables, filters, status chips, KPIs, maps with routes, multi-step wizards, dialogs/drawers.
- Desktop 1440 / tablet 1024; driver workspace mobile 390.

## Capabilities and Constraints

- React 19 + Vite + TanStack Router/Query, Tailwind 4 tokens in `frontend/src/styles.css`, Radix/shadcn primitives in `frontend/src/components/ui`.
- Fixture mode (`VITE_FIXTURES`) covers missing backend endpoints; no silent mock fallback.
- UI text in `frontend/src/locales/{pl,en,ru}`; Polish is primary.
- Behaviour, routes and tests (unit + Playwright e2e) must keep passing through any visual change.

## Brand Commitments

- Product name **Nexlify** is kept. Everything else of the visual identity (logo, palette, type, density) is open as of 2026-11-25.
- Failure conditions named by the owner: broken tests/behaviour; worse readability of data (tables, amounts, statuses); looking like a generic SaaS template.

## Evidence on Hand

Demo data from the Figma prototype (Hurtownia Bracia Nowak, ChemPol S.A., ZAM/2026/11/0142 …) in `frontend/src/api/*/fixtures.ts`. No real customers, testimonials or metrics — do not invent them.

## Product Principles

1. The same order is one object across roles — show where it is in the chain, not just its local state.
2. Numbers and documents are evidence: amounts, identifiers and statuses must be unambiguous at a glance.
3. Status is never colour alone.
4. Each workspace serves a working day; speed of the routine path beats novelty.

## Accessibility & Inclusion

WCAG 2.2 AA contrast in light and dark; keyboard access; reduced-motion respected; 48 px targets on the driver workspace.
