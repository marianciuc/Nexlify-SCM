# Topic `analytics-events` (owner: analytics)

Source: vault note 36 §6, note 13. Envelope v1 via `OutboxWriter` (see `order-events.md` §0),
`producer = "analytics-service"`, `aggregateType = "Company"`, key = `companyId`. Consumers: orders (`company_risk`
projection), inventory and rfq (seller ranking), notification. Fields from the producer
(`schemas/analytics-events.schema.json`).

| eventType | v | aggregateType | producer (class) | payload (`*` = always present) |
|---|---|---|---|---|
| `CompanyRiskScored` | 1 | `Company` | RiskScoreService.publishChanges | `companyId*`: uuid, `score*`: number, `tier*`: `A\|B\|C\|D`, `previousTier`: `A\|B\|C\|D` \| null, `factors*`{`kyb*`: number, `age*`: number, `pay*`: number, `exposure*`: number}, `ageDays*`: int, `computedAt*`: timestamp |
| `SellerReliabilityScored` | 1 | `Company` | RiskScoreService.publishChanges | `companyId*`: uuid, `score`: number \| null, `badge*`: `NEW\|OK\|LOW\|EXCLUDED`, `factors*`{`otif`: number \| null, `cancelRate*`: number, `disputeRate*`: number, `readyOnTime`: number \| null}, `orders90d*`: int, `computedAt*`: timestamp |

## When the events are published

Scores are recomputed by the nightly job (03:00 Europe/Warsaw, ShedLock), on startup and lazily on the first read
(note 13 §5). Note 36 §6: "published only on a tier/badge change **or** once a day (heartbeat for R8)".

- **`CompanyRiskScored`** — on the first score of a buyer, on a tier change, and as a **heartbeat** when the tier
  is unchanged but the last publication is older than `nexlify.analytics.risk-heartbeat` (default `PT20H`,
  tracked in `analytics.risk_scores.risk_published_at`). A heartbeat has the same payload with
  `previousTier == tier` and a fresh `computedAt`. Because the interval is below 24 h every nightly run is a
  heartbeat for every buyer, while restarts and lazy recomputes during the day do not duplicate it — at most one
  event per buyer per interval; the outbox relay sends them in batches (`nexlify.outbox.relay.batch-size`, 100).
  Why: orders' RiskPolicy R8 treats a `company_risk` row with `computed_at` older than 48 h as tier C (unpaid-order
  limit 3); without the heartbeat every buyer whose tier did not change was downgraded 48 h after its last change.
- **`SellerReliabilityScored`** — only on a badge change (NEW → OK/LOW/EXCLUDED, between bands, or back to NEW);
  its consumers (inventory, rfq ranking) have no freshness rule, so it has no heartbeat.

Consumers:

- **orders** upserts `company_risk` (tier, score, ageDays, computed_at) on every `CompanyRiskScored`, heartbeat
  included; an event whose `computedAt` is older than the stored row (redelivery, replay) is ignored, so the
  projection is idempotent and never moves back (`ProjectionHandler.onCompanyRiskScored`).
- **notification** does not route `CompanyRiskScored` (`notification-routing.md` §3), so heartbeats send no messages.
