import { cleanup, render, screen } from '@testing-library/react';
import { afterEach, beforeAll, describe, expect, it } from 'vitest';

import { initTestI18n } from '@/components/data/test-i18n';

import { MarginMeter, marginBlocksSave, marginMeterLevel } from '../MarginMeter';

beforeAll(() => initTestI18n('pl'));
afterEach(cleanup);

const override = { approvedBy: 'J. Wiśniewski', approvedAt: '2026-11-18T10:00:00Z' };

describe('marginMeterLevel (81 §3.1: ≥ 10 / 5–10 / < 5 %)', () => {
  it.each([
    [14.2, 'Good'],
    [10, 'Good'],
    [9.99, 'Low'],
    [7.1, 'Low'],
    [5, 'Low'],
    [4.99, 'Below'],
    [3.4, 'Below'],
    [-2, 'Below'],
  ] as const)('%s %% → %s', (percent, level) => {
    expect(marginMeterLevel(percent)).toBe(level);
  });

  it('turns Below into Override only with an approved exception', () => {
    expect(marginMeterLevel(4.1, override)).toBe('Override');
    expect(marginMeterLevel(7.1, override)).toBe('Low');
    expect(marginMeterLevel(12, override)).toBe('Good');
  });

  it('blocks saving below the minimum without an exception', () => {
    expect(marginBlocksSave(4.9)).toBe(true);
    expect(marginBlocksSave(4.9, override)).toBe(false);
    expect(marginBlocksSave(5)).toBe(false);
  });
});

describe('MarginMeter', () => {
  it('renders the value, a meter and the Below rule', () => {
    const { container } = render(<MarginMeter percent={3.4} />);
    expect(container.querySelector('[data-level="Below"]')).not.toBeNull();
    expect(screen.getByRole('meter').getAttribute('aria-valuenow')).toBe('3.4');
    expect(screen.getByText('Minimum platformy 5 % — zapis zablokowany.')).toBeTruthy();
    expect(screen.getByText(/3,4/)).toBeTruthy();
  });

  it('shows the override badge and approver', () => {
    render(<MarginMeter percent={4.1} override={override} />);
    expect(screen.getByText('Wyjątek zatwierdzony')).toBeTruthy();
    expect(screen.getByText('Zatwierdził: J. Wiśniewski, 18.11.2026')).toBeTruthy();
  });
});
