---
name: distributed-systems-design-checklist
description: >-
  Use when designing or reviewing microservices with async messaging: sagas,
  outbox, idempotency, ordering, retries/DLQ, consistency, concurrency, security
  propagation and observability.
---
# Distributed systems design checklist

Apply to every cross-service flow and every service.

## Messaging
- Event envelope: eventId (UUID, set by producer), type, version, occurredAt, aggregateId, correlationId/causationId, tenant, payload.
- Transactional outbox in every producer; relay with locking (e.g. SKIP LOCKED / leader election) so multiple replicas don't duplicate.
- Consumers idempotent via processed-events table keyed by eventId; same transaction as the side effect.
- Partition key = aggregate id for ordering; state which flows need ordering.
- Retries with backoff, then DLT; poison-message handling and replay procedure.
- Topic ownership: only the owning domain writes its topic; others send commands or have their own topic.
- Schema evolution rules (additive changes, version field), contract tests.

## Sagas
- Orchestrated vs choreographed: choose per flow, justify. Orchestrator state persisted with explicit states.
- For each step: command, success event, failure event, compensation, timeout, retry policy.
- Semantic locks / pending states; what the user sees during each state.
- Handle duplicates, out-of-order events, and late responses after timeout.

## Data and concurrency
- Each service owns its data; no cross-schema joins or writes.
- Concurrency control: optimistic versioning or `SELECT ... FOR UPDATE`; distributed locks only when DB locking can't work, and never released before commit.
- Reservations with expiry and a sweeper job.
- Read models / CQRS projections for analytics; rebuildable from events.

## Sync calls
- Timeouts, retries only for idempotent ops, circuit breaker, no long synchronous chains in the write path.

## Security
- Edge auth at gateway, and each service validates the token itself (zero trust); roles/permissions per operation; tenant from token, never from client input.
- Object-level authorization (no reading others' records by id); server-side prices/amounts.
- Webhook signature verification; secrets in a secret store, none in repo.
- WebSocket auth via token, not client headers.

## Operability
- Health/readiness probes, metrics (RED + business KPIs), distributed tracing with correlationId, structured logs.
- Replicas: check in-memory state (sessions, WS brokers, schedulers) is safe to scale.

## Testing
- Unit for domain/state machines, integration with Testcontainers, consumer-driven contract tests for APIs/events, end-to-end saga tests including failure paths.
