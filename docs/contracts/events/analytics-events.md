# Topic `analytics-events` (owner: analytics)

Source: vault note 36 §6, note 13. Envelope v1 via `OutboxWriter` (see `order-events.md` §0),
`producer = "analytics-service"`, `aggregateType = "Company"`, key = `companyId`. Published only when a tier/score
changes or once a day as a heartbeat (note 36 §6). Consumers: orders (`company_risk` projection), inventory and rfq
(seller ranking), notification. Fields from the producer (`schemas/analytics-events.schema.json`).

| eventType | v | aggregateType | producer (class) | payload (`*` = always present) |
|---|---|---|---|---|
| `CompanyRiskScored` | 1 | `Company` | RiskScoreService.publishChanges | `companyId*`: uuid, `score*`: number, `tier*`: string, `previousTier`: string \| null, `factors*`{`kyb*`: number, `age*`: number, `pay*`: number, `exposure*`: number} |
| `SellerReliabilityScored` | 1 | `Company` | RiskScoreService.publishChanges | `companyId*`: uuid, `score*`: number, `previousScore`: number \| null, `lowReliability*`: bool, `excludedFromRanking*`: bool |

Differences to vault note 36 §6 (code wins for consumers; owner of analytics to decide): `CompanyRiskScored` has no
`ageDays`/`computedAt`; `SellerReliabilityScored` sends `lowReliability`/`excludedFromRanking` booleans instead of
`badge (NEW|OK|LOW|EXCLUDED)`, and no `factors`/`orders90d`/`computedAt`.
