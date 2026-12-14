import { describe, expect, it } from 'vitest';

import en from '@/locales/en/common.json';
import pl from '@/locales/pl/common.json';
import ru from '@/locales/ru/common.json';

import {
  STATUS_MACHINES,
  STATUS_META,
  STATUS_TONES,
  statusCodes,
  VAULT_MACHINES,
} from '../status-meta';

type Json = { [key: string]: Json | string };
const lookup = (json: Json, path: string): unknown =>
  path.split('.').reduce<unknown>((node, key) => (node && typeof node === 'object' ? (node as Json)[key] : undefined), json);

/** Every state machine of vault 81 §3. */
const EXPECTED_MACHINES = [
  'order',
  'shipment',
  'invoice',
  'planningRun',
  'trip',
  'dockSlot',
  'transfer',
  'rfq',
  'bid',
  'masterProduct',
  'productProposal',
  'offer',
  'reservation',
  'stocktake',
  'kyb',
  'import',
  'dispute',
  'warehouseDocument',
];

describe('status-meta registry', () => {
  it('covers every state machine from vault 81 §3', () => {
    expect([...VAULT_MACHINES].sort()).toEqual([...EXPECTED_MACHINES].sort());
    expect(STATUS_MACHINES).toEqual(expect.arrayContaining(EXPECTED_MACHINES));
  });

  it.each(STATUS_MACHINES)('%s: every status has a tone, an icon and a label key present in pl/en/ru', machine => {
    const codes = statusCodes(machine);
    expect(codes.length).toBeGreaterThan(0);
    for (const code of codes) {
      const meta = (STATUS_META[machine] as Record<string, (typeof STATUS_META)['order']['DRAFT']>)[code]!;
      expect(STATUS_TONES).toContain(meta.tone);
      expect(meta.icon).toBeTruthy();
      expect(meta.labelKey).toBe(`status.${machine}.${code}`);
      for (const [lng, json] of Object.entries({ pl, en, ru })) {
        const label = lookup(json as unknown as Json, meta.labelKey);
        expect(typeof label, `${lng}:${meta.labelKey}`).toBe('string');
        expect((label as string).length, `${lng}:${meta.labelKey}`).toBeGreaterThan(0);
      }
    }
  });

  it('uses the Polish labels and tones from vault 81 for the order machine', () => {
    expect(STATUS_META.order.AWAITING_PAYMENT.tone).toBe('warning');
    expect(lookup(pl as unknown as Json, STATUS_META.order.AWAITING_PAYMENT.labelKey)).toBe('Oczekuje na płatność');
    expect(STATUS_META.order.CANCELLED.tone).toBe('muted');
    expect(STATUS_META.order.IN_PROCESSING.tone).toBe('progress');
  });
});
