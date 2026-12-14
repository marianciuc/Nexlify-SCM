/**
 * The one global switch between the real API and typed fixtures (design decision D-A).
 *
 * - `VITE_FIXTURES=true|false` decides per build; unset → `true` in `vite dev`, `false` in builds and unit tests.
 * - In dev only, `localStorage['nexlify_mock_mode_enabled'] = 'true'|'false'` overrides it (toggle in the
 *   environment switcher / admin settings). Production builds ignore the override.
 * - There is no silent fallback: when fixtures are off, a failing request surfaces as an error.
 */
export const FIXTURES_OVERRIDE_KEY = 'nexlify_mock_mode_enabled';

type Listener = (enabled: boolean) => void;
const listeners = new Set<Listener>();

function readOverride(): boolean | null {
  if (!import.meta.env.DEV || typeof window === 'undefined') return null;
  try {
    const value = window.localStorage.getItem(FIXTURES_OVERRIDE_KEY);
    return value === 'true' ? true : value === 'false' ? false : null;
  } catch {
    return null;
  }
}

function buildDefault(): boolean {
  const flag = import.meta.env.VITE_FIXTURES;
  if (flag === 'true') return true;
  if (flag === 'false') return false;
  return Boolean(import.meta.env.DEV) && import.meta.env.MODE !== 'test';
}

export function fixturesEnabled(): boolean {
  return readOverride() ?? buildDefault();
}

/** Dev-only override; `null` clears it and falls back to `VITE_FIXTURES`. Notifies listeners on change. */
export function setFixturesOverride(enabled: boolean | null): void {
  const before = fixturesEnabled();
  if (typeof window !== 'undefined') {
    try {
      if (enabled === null) window.localStorage.removeItem(FIXTURES_OVERRIDE_KEY);
      else window.localStorage.setItem(FIXTURES_OVERRIDE_KEY, String(enabled));
    } catch {
      // Storage unavailable: the build default stays in effect.
    }
  }
  const after = fixturesEnabled();
  if (after !== before) listeners.forEach((listener) => listener(after));
}

export function onFixturesModeChange(listener: Listener): () => void {
  listeners.add(listener);
  return () => listeners.delete(listener);
}
