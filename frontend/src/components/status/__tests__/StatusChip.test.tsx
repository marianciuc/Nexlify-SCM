import { cleanup, render, screen } from '@testing-library/react';
import { afterEach, beforeAll, describe, expect, it } from 'vitest';

import { StatusChip } from '../StatusChip';
import { TierBadge } from '../TierBadge';

import { initTestI18n } from './test-i18n';

beforeAll(() => initTestI18n('pl'));
afterEach(cleanup);

describe('StatusChip', () => {
  it('renders the swatch tile (form = non-colour signal) and the Polish label for a machine status', () => {
    const { container } = render(<StatusChip machine='order' status='AWAITING_PAYMENT' />);
    expect(screen.getByText('Oczekuje na płatność')).toBeTruthy();
    const chip = container.querySelector('[data-slot="status-chip"]')!;
    expect(chip.getAttribute('data-tone')).toBe('warning');
    expect(chip.getAttribute('data-form')).toBe('hatched');
    const tile = chip.querySelector('[data-slot="swatch-tile"]')!;
    expect(tile.getAttribute('data-form')).toBe('hatched');
    // The hatch must read: no icon over a pending pattern.
    expect(tile.querySelector('svg')).toBeNull();
  });

  it('always renders icon + text for an ad-hoc tone chip', () => {
    const { container } = render(<StatusChip tone='danger' label='Niski stan' size='md' />);
    expect(screen.getByText('Niski stan')).toBeTruthy();
    expect(container.querySelector('svg')).not.toBeNull();
    expect(container.querySelector('[data-slot="status-chip"]')!.className).toContain('h-6');
  });

  it('falls back to the raw code for an unknown status', () => {
    render(<StatusChip machine='order' status={'NEW_BACKEND_STATUS' as 'DRAFT'} />);
    expect(screen.getByText('NEW_BACKEND_STATUS')).toBeTruthy();
  });
});

describe('TierBadge', () => {
  it('renders the scale label with the interpolated value', () => {
    render(<TierBadge scale='margin' level='Mid' value='7,1 %' />);
    expect(screen.getByText('Niska marża 7,1 %')).toBeTruthy();
  });
});
