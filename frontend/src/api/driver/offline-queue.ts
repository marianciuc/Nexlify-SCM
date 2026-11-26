/**
 * Driver offline queue (82 SCR-501 S / SCR-505 S, 85 "Brak połączenia. Zapiszemy dane i wyślemy, gdy sieć wróci.").
 *
 * Every driver action is applied locally at once and, while the device is offline, appended to a small queue
 * persisted in localStorage. When the network returns the queue is flushed in order.
 * With fixtures off a flush posts each action to `POST /api/v1/logistics/driver/events` in order (the action `id`
 * dedupes replays server-side); in fixture mode the local store already holds the result, so a flush only drains
 * the queue (with a short "Syncing" phase).
 */
import { fixtureId } from '@/api/fixture-store';
import { fixturesEnabled } from '@/api/fixtures-mode';
import { http, isApiError } from '@/api/http';

import type { DriverQueuedAction } from './types';

export const DRIVER_QUEUE_KEY = 'nexlify.driver.queue';
const SYNC_DELAY_MS = import.meta.env.MODE === 'test' ? 0 : 1200;

export type DriverSyncPhase = 'idle' | 'offline' | 'syncing' | 'synced';

export interface DriverSyncSnapshot {
  phase: DriverSyncPhase;
  pending: number;
  syncedAt: string | null;
}

type Listener = () => void;
const listeners = new Set<Listener>();

function readQueue(): DriverQueuedAction[] {
  if (typeof window === 'undefined') return [];
  try {
    const raw = window.localStorage.getItem(DRIVER_QUEUE_KEY);
    const parsed: unknown = raw ? JSON.parse(raw) : [];
    return Array.isArray(parsed) ? (parsed as DriverQueuedAction[]) : [];
  } catch {
    return [];
  }
}

function writeQueue(queue: DriverQueuedAction[]): void {
  if (typeof window === 'undefined') return;
  try {
    if (queue.length) window.localStorage.setItem(DRIVER_QUEUE_KEY, JSON.stringify(queue));
    else window.localStorage.removeItem(DRIVER_QUEUE_KEY);
  } catch {
    // Storage unavailable (private mode): the action stays applied locally, only persistence is lost.
  }
}

function isOnline(): boolean {
  return typeof navigator === 'undefined' ? true : navigator.onLine;
}

let snapshot: DriverSyncSnapshot = {
  phase: isOnline() ? 'idle' : 'offline',
  pending: readQueue().length,
  syncedAt: null,
};

function emit(next: Partial<DriverSyncSnapshot>): void {
  snapshot = { ...snapshot, ...next };
  listeners.forEach(l => l());
}

let flushing = false;

/** Send queued actions (in order). */
export async function flushDriverQueue(): Promise<void> {
  if (flushing || !isOnline()) return;
  const queue = readQueue();
  if (!queue.length) return;
  flushing = true;
  emit({ phase: 'syncing', pending: queue.length });
  if (!fixturesEnabled()) {
    await replayQueue(queue);
    flushing = false;
    const left = readQueue().length;
    if (left) emit({ phase: isOnline() ? 'idle' : 'offline', pending: left });
    else emit({ phase: 'synced', pending: 0, syncedAt: new Date().toISOString() });
    return;
  }
  await new Promise(resolve => setTimeout(resolve, SYNC_DELAY_MS));
  flushing = false;
  if (!isOnline()) {
    emit({ phase: 'offline', pending: readQueue().length });
    return;
  }
  writeQueue([]);
  emit({ phase: 'synced', pending: 0, syncedAt: new Date().toISOString() });
}

/**
 * Posts queued actions in order and drops each one after a 2xx. A business rejection (4xx) is dropped too — the
 * trip refetch shows the server state; a network error stops the replay (the rest stays queued).
 */
async function replayQueue(queue: DriverQueuedAction[]): Promise<void> {
  const remaining = [...queue];
  while (remaining.length) {
    const action = remaining[0]!;
    const payload = (action.payload ?? {}) as Record<string, unknown>;
    try {
      await http('/api/v1/logistics/driver/events', {
        method: 'POST',
        idempotencyKey: action.id,
        body: { id: action.id, type: action.type, tripId: payload.tripId, payload, queuedAt: action.queuedAt },
      });
    } catch (error) {
      const rejected = isApiError(error) && error.status >= 400 && error.status < 500;
      if (!rejected) break;
    }
    remaining.shift();
    writeQueue(remaining);
  }
}

/** Record an action. Online → nothing to queue (the request is sent directly); offline → persisted. */
export function recordDriverAction(type: string, payload: unknown): void {
  if (isOnline()) return;
  const queue = readQueue();
  queue.push({ id: fixtureId('act'), type, payload, queuedAt: new Date().toISOString() });
  writeQueue(queue);
  emit({ phase: 'offline', pending: queue.length });
}

/** Synced banner hid itself. */
export function acknowledgeDriverSync(): void {
  if (snapshot.phase === 'synced') emit({ phase: 'idle' });
}

let wired = false;
function wire(): void {
  if (wired || typeof window === 'undefined') return;
  wired = true;
  window.addEventListener('offline', () => emit({ phase: 'offline', pending: readQueue().length }));
  window.addEventListener('online', () => {
    if (readQueue().length) void flushDriverQueue();
    else emit({ phase: 'idle' });
  });
  window.addEventListener('storage', e => {
    if (e.key === DRIVER_QUEUE_KEY) emit({ pending: readQueue().length });
  });
  // Actions left over from a previous session go out as soon as we are online.
  if (isOnline() && readQueue().length) void flushDriverQueue();
}

export function subscribeDriverSync(listener: Listener): () => void {
  wire();
  listeners.add(listener);
  return () => listeners.delete(listener);
}

export function getDriverSyncSnapshot(): DriverSyncSnapshot {
  return snapshot;
}

/** Tests: forget the queue and the in-memory state. */
export function resetDriverQueue(): void {
  writeQueue([]);
  flushing = false;
  snapshot = { phase: isOnline() ? 'idle' : 'offline', pending: 0, syncedAt: null };
}
