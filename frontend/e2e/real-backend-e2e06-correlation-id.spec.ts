import { randomUUID } from 'node:crypto';
import { existsSync, readFileSync } from 'node:fs';
import { resolve } from 'node:path';

import { expect, test, type APIRequestContext, type APIResponse } from '@playwright/test';

import { API, api, apiOk, poll, realBackendOnly, session as apiLogin, type ApiSession } from './real-backend-helpers';

/**
 * E2E-06 "end-to-end correlationId" (note 06 §3 envelope, ADR-021 observability) against the REAL backend:
 *
 *   E2E_REAL_BACKEND=1 corepack pnpm exec playwright test e2e/real-backend-e2e06-correlation-id.spec.ts
 *
 * A client `X-Correlation-Id` (UUID) goes gateway → service (CorrelationIdFilter → MDC) → outbox envelope
 * `correlationId` → Kafka header `correlationId` (OutboxRelay) → consumer MDC (CorrelationIdRecordInterceptor).
 *   1. error answers of two services (orders 404, rfq 409) echo it once in the `X-Correlation-Id` header and as
 *      ProblemDetail `correlationId`; a non-UUID value is replaced by one generated id used for both;
 *   2. an event produced by the call carries it: the buyer's early close of a tender (`POST /rfq/{id}/close`) emits
 *      `RfqClosed`; notification consumes it and logs `[<id>] … RfqClosed <eventId> → n recipient(s)` (dev-up logs,
 *      `backend/.run/<svc>.log`, `E2E_RUN_DIR` to override), the gateway logs the request with the same id, and the
 *      notification produced by that event reaches the buyer.
 */
realBackendOnly();

const BUYER = 'purchaser@baltyk.pl';
const AGRO_POL = '00000000-0000-0000-0000-000000000020';
const FILM = '20000000-0000-0000-0000-000000000001';
const HEADER = 'X-Correlation-Id';
const RUN_DIR = process.env.E2E_RUN_DIR ?? resolve(process.cwd(), '../backend/.run');
const UUID_RE = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;

interface Problem {
  status: number;
  code: string;
  correlationId?: string;
}
interface BuyerRfq {
  id: string;
  number: string;
  status: string;
}

let rfqId: string | null = null;

test.afterAll(async ({ request }) => {
  if (!rfqId) return;
  const buyer = await apiLogin(request, BUYER);
  await api(request, buyer, 'POST', `/api/v1/rfq/${rfqId}/cancel`, { rfqId, reason: 'OTHER', message: 'E2E-06 cleanup' });
});

/** All values of the correlation header (a duplicated header would show up as two entries). */
function correlationHeaders(res: APIResponse): string[] {
  return res
    .headersArray()
    .filter((h) => h.name.toLowerCase() === HEADER.toLowerCase())
    .flatMap((h) => h.value.split(',').map((v) => v.trim()));
}

async function call(request: APIRequestContext, s: ApiSession, method: 'GET' | 'POST', path: string, correlationId: string, data?: unknown): Promise<APIResponse> {
  return request.fetch(`${API}${path}`, { method, headers: { Authorization: `Bearer ${s.token}`, [HEADER]: correlationId }, data });
}

/** Lines of `backend/.run/<svc>.log` that carry the correlation id in the MDC slot (`[<id>] `). */
function logLines(service: string, correlationId: string): string[] {
  const file = resolve(RUN_DIR, `${service}.log`);
  if (!existsSync(file)) return [];
  return readFileSync(file, 'utf8')
    .split('\n')
    .filter((l) => l.includes(`[${correlationId}]`));
}

test('E2E-06: X-Correlation-Id reaches ProblemDetail, the outbox event and its consumer', async ({ request }) => {
  test.setTimeout(180_000);
  expect(existsSync(resolve(RUN_DIR, 'notification.log')), `dev-up logs in ${RUN_DIR} (set E2E_RUN_DIR)`).toBe(true);
  let buyer = await apiLogin(request, BUYER);

  // 1a. orders: 404 ProblemDetail echoes the client id, the header appears once.
  const notFoundId = randomUUID();
  const notFound = await call(request, buyer, 'GET', `/api/v1/orders/${randomUUID()}`, notFoundId);
  expect(notFound.status()).toBe(404);
  expect(correlationHeaders(notFound), 'one X-Correlation-Id header = client value').toEqual([notFoundId]);
  const problem = (await notFound.json()) as Problem;
  expect(problem.code).toBe('NOT_FOUND');
  expect(problem.correlationId).toBe(notFoundId);

  // 1b. A value that is not a UUID is replaced by one generated id — the same in the header and in the body.
  const replaced = await call(request, buyer, 'GET', `/api/v1/orders/${randomUUID()}`, 'not-a-uuid');
  const generated = correlationHeaders(replaced);
  expect(generated).toHaveLength(1);
  expect(generated[0]).toMatch(UUID_RE);
  expect(((await replaced.json()) as Problem).correlationId).toBe(generated[0]);

  // 1c. rfq: a domain error (409) of another service carries it as well — closing a draft.
  const draft = await apiOk<BuyerRfq & { lines: { id: string }[] }>(request, buyer, 'POST', '/api/v1/rfq', {
    params: {
      title: `E2E-06 korelacja ${Date.now()}`,
      deadline: new Date(Date.now() + 26 * 3600_000).toISOString(),
      currency: 'PLN',
      scope: 'INVITED',
      targetPriceVisible: false,
      partialQuantities: true,
      substitutesAllowed: false,
      awardPerLine: false,
      earlyAward: false,
    },
    lines: [{ id: 'l1', name: '', source: 'CATALOG', masterProductId: FILM, quantity: 5, unit: 'szt.', targetPrice: '30.00' }],
    invitedSellerIds: [AGRO_POL],
  });
  rfqId = draft.id;
  const conflictId = randomUUID();
  const conflict = await call(request, buyer, 'POST', `/api/v1/rfq/${rfqId}/close`, conflictId);
  expect(conflict.status()).toBe(409);
  expect(correlationHeaders(conflict)).toEqual([conflictId]);
  const conflictProblem = (await conflict.json()) as Problem;
  expect(conflictProblem.code).toBe('RFQ_INVALID_TRANSITION');
  expect(conflictProblem.correlationId).toBe(conflictId);

  // 2. The call that produces an event: publish, then close with a fresh id → RfqClosed{correlationId}.
  await apiOk(request, buyer, 'POST', `/api/v1/rfq/${rfqId}/publish`);
  buyer = await apiLogin(request, BUYER);
  const eventId = randomUUID();
  const closed = await call(request, buyer, 'POST', `/api/v1/rfq/${rfqId}/close`, eventId);
  expect(closed.status(), await closed.text()).toBe(200);
  expect(correlationHeaders(closed)).toEqual([eventId]);
  const closedRfq = (await closed.json()) as BuyerRfq;
  expect(closedRfq.status).toBe('CLOSED');

  // The gateway saw the request with that id …
  const gatewayLines = await poll(async () => {
    const lines = logLines('Gateway', eventId);
    return lines.some((l) => l.includes(`POST /api/v1/rfq/${rfqId}/close`)) ? lines : null;
  }, 'gateway log line of the close request');
  expect(gatewayLines.join('\n')).toContain('<-- 200');

  // … and the consumer of the event (another service, via Kafka) ran with it in its MDC.
  const consumerLine = await poll(async () => logLines('notification', eventId).find((l) => / RfqClosed [0-9a-f-]{36} → \d+ recipient/.test(l)), 'notification consumed RfqClosed with the correlation id', 60_000);
  test.info().annotations.push({ type: 'evidence', description: consumerLine.slice(0, 300) });
  const consumedEventId = / RfqClosed ([0-9a-f-]{36}) /.exec(consumerLine)![1]!;
  expect(consumedEventId, 'event id ≠ correlation id (envelope keeps both)').not.toBe(eventId);

  // The notification produced by that event reached the buyer.
  const title = `Zapytanie ${closedRfq.number} zamknięte przed terminem`;
  await poll(async () => {
    const r = await api<{ content: { title: string }[] }>(request, await apiLogin(request, BUYER), 'GET', '/api/v1/notifications?page=0&size=50');
    return r.status === 200 && r.body.content.some((n) => n.title === title);
  }, `buyer notification "${title}"`);
});
