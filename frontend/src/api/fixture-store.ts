/**
 * In-memory fixture collections. Fixture mutations write here and the hooks invalidate their queries,
 * so screens visibly change (no toast-only mutations). State lives for the browser session only.
 */
const clone = <T,>(value: T): T => (value === undefined ? value : structuredClone(value));

export interface FixtureCollection<T> {
  all(): T[];
  find(predicate: (item: T) => boolean): T | undefined;
  set(next: T[]): void;
  upsert(item: T, key: (item: T) => string): T;
  update(predicate: (item: T) => boolean, patch: (item: T) => T): T | undefined;
  reset(): void;
}

const registry = new Set<FixtureCollection<unknown>>();

export function createFixtureCollection<T>(seed: () => T[]): FixtureCollection<T> {
  let data = clone(seed());
  const collection: FixtureCollection<T> = {
    all: () => clone(data),
    find: (predicate) => clone(data.find(predicate)),
    set: (next) => {
      data = clone(next);
    },
    upsert: (item, key) => {
      const id = key(item);
      data = [clone(item), ...data.filter((existing) => key(existing) !== id)];
      return clone(item);
    },
    update: (predicate, patch) => {
      let updated: T | undefined;
      data = data.map((item) => {
        if (!predicate(item)) return item;
        updated = patch(item);
        return updated;
      });
      return clone(updated);
    },
    reset: () => {
      data = clone(seed());
    },
  };
  registry.add(collection as FixtureCollection<unknown>);
  return collection;
}

/** Reset every collection to its seed (tests, "reset demo data"). */
export function resetAllFixtures(): void {
  registry.forEach((collection) => collection.reset());
}

const LATENCY_MS = import.meta.env.MODE === 'test' ? 0 : 250;

/** Resolve a fixture value with simulated latency, as a structured clone (callers cannot mutate the store). */
export function fixtureResponse<T>(value: T | (() => T), latencyMs = LATENCY_MS): Promise<T> {
  return new Promise((resolve, reject) => {
    setTimeout(() => {
      try {
        resolve(clone(typeof value === 'function' ? (value as () => T)() : value));
      } catch (error) {
        reject(error);
      }
    }, latencyMs);
  });
}

export function fixtureId(prefix: string): string {
  return `${prefix}-${Math.random().toString(36).slice(2, 9)}`;
}
