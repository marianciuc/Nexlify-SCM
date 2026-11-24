import { fixturesEnabled } from './fixtures-mode';

/**
 * Demo scenarios for fixture mode: `?scenario=<name>` in the URL makes fixture hooks return a specific
 * state frame (Figma E/X/S variants), e.g. `/buyer/checkout?scenario=quoteChanged`. Ignored with the real API.
 */
export function fixtureScenario(): string | null {
  if (!fixturesEnabled() || typeof window === 'undefined') return null;
  return new URLSearchParams(window.location.search).get('scenario');
}

export const isScenario = (name: string): boolean => fixtureScenario() === name;
