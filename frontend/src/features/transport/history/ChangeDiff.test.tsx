import { cleanup, render, screen } from '@testing-library/react';
import { afterEach, beforeAll, describe, expect, it } from 'vitest';

import { tripDriverLabel } from '@/components/domain/orders/delivery-carrier';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { ChangeDiff, formatAuditValue } from './ChangeDiff';

beforeAll(() => initTestI18n('pl'));
afterEach(cleanup);

describe('ChangeDiff labels', () => {
  it('translatesKnownKeysAndEnumValues', () => {
    render(
      <ChangeDiff
        row={{
          before: { status: 'AVAILABLE', typeCode: 'VAN_3_5T', enabled: false },
          after: { status: 'RETIRED', typeCode: 'TRUCK_12T', enabled: true },
        }}
      />
    );
    const diff = screen.getByTestId('change-diff');
    for (const text of ['Status:', 'Typ pojazdu:', 'Włączone:', 'Dostępny', 'Wycofany', 'Furgon 3,5 t', 'Solówka 12 t', 'Tak', 'Nie'])
      expect(diff.textContent).toContain(text);
    expect(diff.textContent).not.toMatch(/AVAILABLE|RETIRED|TRUCK_12T|VAN_3_5T|enabled/);
  });

  it('showsCreationValuesAndKeepsUnknownKeysAndValues', () => {
    render(<ChangeDiff row={{ before: null, after: { changedBy: 'MANUAL', somethingNew: 'WAW1', lat: 52.2 } }} />);
    const diff = screen.getByTestId('change-diff');
    expect(diff.textContent).toContain('Zmienił:');
    expect(diff.textContent).toContain('Ręcznie');
    expect(diff.textContent).toContain('Szerokość geogr.:');
    expect(diff.textContent).toContain('somethingNew:');
    expect(diff.textContent).toContain('WAW1');
  });

  it('formatsWithoutATranslatorAsBefore', () => {
    expect(formatAuditValue('RETIRED')).toBe('RETIRED');
    expect(formatAuditValue(null)).toBe('—');
  });
});

describe('tripDriverLabel', () => {
  it('dropsTheSeparatorWhileAPartIsEmpty', () => {
    expect(tripDriverLabel('TW-0015', '')).toBe('TW-0015');
    expect(tripDriverLabel('TW-0015', null)).toBe('TW-0015');
    expect(tripDriverLabel('', 'Jan Kowalski')).toBe('Jan Kowalski');
    expect(tripDriverLabel('TW-0015', 'Jan Kowalski')).toBe('TW-0015 · Jan Kowalski');
  });
});

describe('driver list subtitle', () => {
  it('showsATranslatedRoleLabelNotTheRoleCode', async () => {
    const i18n = await initTestI18n('pl');
    expect(i18n.t('logistics.driverList.subtitle')).not.toContain('DRIVER');
    expect(i18n.t('logistics.driverList.subtitle')).toContain('Kierowca');
  });
});
