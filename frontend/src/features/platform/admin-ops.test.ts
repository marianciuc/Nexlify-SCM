import { beforeEach, describe, expect, it } from 'vitest';

import { resetAllFixtures } from '@/api/fixture-store';
import { auditEntriesFixtures } from '@/api/platform/admin-ops-fixtures';
import { appendAuditEntry, sodConflict } from '@/api/platform/admin-ops-queries';
import type { AuditEntry } from '@/api/platform/admin-ops-types';

import { filterAuditEntries, parseAuditSearch } from './audit/audit-filters';

const NOW = new Date('2026-11-25T12:00:00+01:00').getTime();

describe('SCR-725 audit filters', () => {
  beforeEach(() => resetAllFixtures());

  it('shows the last 7 days by default (Figma: 5 rows of 20–21.11)', () => {
    const rows = filterAuditEntries(auditEntriesFixtures.all(), parseAuditSearch({}), NOW);
    expect(rows.map((r) => r.object)).toEqual(['ZAM/2026/11/0151', 'KYB/2026/11/0042', 'Środki BHP', 'SPR/2026/11/0007', 'Bud-Mix Radom']);
  });

  it('filters by period, role, action domain and correlationId text', () => {
    const all = auditEntriesFixtures.all();
    expect(filterAuditEntries(all, { period: 'all' }, NOW)).toHaveLength(all.length);
    expect(filterAuditEntries(all, { period: 'all', role: 'FIN' }, NOW).every((e: AuditEntry) => e.role === 'FIN')).toBe(true);
    expect(filterAuditEntries(all, { role: 'system' }, NOW).map((e) => e.action)).toEqual(['company.block']);
    expect(filterAuditEntries(all, { period: 'all', action: 'kyb' }, NOW)).toHaveLength(2);
    expect(filterAuditEntries(all, { q: '4d0a' }, NOW).map((e) => e.object)).toEqual(['SPR/2026/11/0007']);
  });

  it('keeps the default period out of the URL', () => {
    expect(parseAuditSearch({ period: '7' }).period).toBeUndefined();
    expect(parseAuditSearch({ period: '30' }).period).toBe('30');
    expect(parseAuditSearch({ period: 'x' }).period).toBeUndefined();
  });

  it('appendAuditEntry adds a row with a correlation id', () => {
    const row = appendAuditEntry({ actor: 'Joanna Wrona', role: 'ADM', action: 'staff.invite', object: 'm.kaminska@nexlify.pl' });
    expect(row.correlationId).toMatch(/^[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}$/);
    expect(auditEntriesFixtures.find((e) => e.id === row.id)?.object).toBe('m.kaminska@nexlify.pl');
  });
});

describe('SCR-731 separation of duties', () => {
  it('blocks VER + FIN only', () => {
    expect(sodConflict(['VER', 'FIN'])).toEqual(['VER', 'FIN']);
    expect(sodConflict(['VER', 'MOD', 'FIN'])).toEqual(['VER', 'FIN']);
    expect(sodConflict(['VER', 'MOD'])).toBeNull();
    expect(sodConflict(['FIN', 'ADM'])).toBeNull();
  });
});
