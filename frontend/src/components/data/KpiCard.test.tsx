import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, beforeAll, describe, expect, it, vi } from 'vitest';

import { KpiCard } from './KpiCard';
import { initTestI18n } from './test-i18n';

beforeAll(async () => {
  await initTestI18n('pl');
});
afterEach(cleanup);

describe('KpiCard', () => {
  it('renders the NoData state for a null value: dash + "Za mało danych", never 0', () => {
    const { container } = render(<KpiCard label='Wartość zamówień (30 dni)' value={null} />);
    expect(container.querySelector('[data-slot="kpi-card"]')?.getAttribute('data-state')).toBe('noData');
    expect(screen.getByText('—')).toBeTruthy();
    expect(screen.getByText('Za mało danych')).toBeTruthy();
    expect(screen.queryByText('0')).toBeNull();
  });

  it('uses a custom NoData hint', () => {
    render(<KpiCard label='Wartość zamówień (30 dni)' value={undefined} noDataText='Za mało danych (min. 7 dni)' />);
    expect(screen.getByText('Za mało danych (min. 7 dni)')).toBeTruthy();
  });

  it('renders value and an Up delta in the success tone', () => {
    render(<KpiCard label='Wartość zamówień (30 dni)' value='1 248 300 zł' delta={{ value: '+12,4 %', direction: 'up' }} comparison='vs poprzednie 30 dni' />);
    expect(screen.getByText('1 248 300 zł')).toBeTruthy();
    expect(screen.getByText('+12,4 %').className).toContain('text-status-success-fg');
  });

  it('renders the error state with retry', () => {
    const onRetry = vi.fn();
    render(<KpiCard label='Wartość zamówień (30 dni)' error onRetry={onRetry} />);
    expect(screen.getByText('Nie udało się wczytać')).toBeTruthy();
    fireEvent.click(screen.getByRole('button', { name: 'Ponów' }));
    expect(onRetry).toHaveBeenCalledTimes(1);
  });
});
