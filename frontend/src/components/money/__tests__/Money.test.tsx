import { cleanup, render, screen } from '@testing-library/react';
import { afterEach, beforeAll, describe, expect, it } from 'vitest';

import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { addDecimal, vatOf } from '../decimal';
import { Money } from '../Money';

beforeAll(() => initTestI18n('pl'));
afterEach(cleanup);

const text = (el: Element | null) => (el?.textContent ?? '').replace(/[\u00a0\u202f]/g, ' ');

describe('Money', () => {
  it('renders nothing for Cost=Hidden', () => {
    const { container } = render(<Money amount='12480.00' format='Hidden' />);
    expect(container.innerHTML).toBe('');
  });

  it('renders the lock placeholder for Hidden only when asked', () => {
    render(<Money amount='12480.00' format='Hidden' showHiddenPlaceholder />);
    expect(screen.getByText('brak uprawnienia')).toBeTruthy();
    expect(screen.queryByText(/12/)).toBeNull();
  });

  it('renders net amount with the netto qualifier', () => {
    const { container } = render(<Money amount='12480.00' format='Net' />);
    expect(text(container)).toBe('12 480,00 złnetto');
  });

  it('computes VAT and gross exactly for Breakdown', () => {
    const { container } = render(<Money amount='12480.00' format='Breakdown' />);
    expect(text(container)).toContain('12 480,00 zł netto');
    expect(text(container)).toContain('VAT 23 %: 2 870,40 zł');
    expect(text(container)).toContain('15 350,40 zł brutto');
  });

  it('renders a buyer-perspective delta (up = danger)', () => {
    const { container } = render(<Money amount='23.40' format='DeltaUp' delta='4.5' deltaReference='umowa' />);
    expect(text(container)).toContain('+4,5 % vs umowa');
    expect(container.querySelector('.text-status-danger-fg')).not.toBeNull();
  });
});

describe('decimal helpers', () => {
  it('does exact half-up arithmetic on strings', () => {
    expect(vatOf('18.50', 23)).toBe('4.26');
    expect(vatOf('0.10', 8)).toBe('0.01');
    expect(addDecimal('0.10', '0.20')).toBe('0.30');
  });
});
