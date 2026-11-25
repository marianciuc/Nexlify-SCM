import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, beforeAll, describe, expect, it, vi } from 'vitest';

import { KpiCard } from './KpiCard';
import { KpiGrid } from './KpiGrid';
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

describe('KpiGrid', () => {
  it('joins the cards into one strip and gives each plate its chart enamel + RAL code', () => {
    const { container } = render(
      <KpiGrid label='Wskaźniki'>
        <>
          <KpiCard label='A' value='1' />
          {false}
          <KpiCard label='B' value='2' />
        </>
        <KpiCard label='C' value='3' tone='danger' />
      </KpiGrid>
    );
    expect(screen.getByRole('group', { name: 'Wskaźniki' }).getAttribute('data-slot')).toBe('kpi-grid');
    const cards = Array.from(container.querySelectorAll<HTMLElement>('[data-slot="kpi-card"]'));
    expect(cards).toHaveLength(3);
    expect(cards[0]!.className).toContain('rounded-none');
    expect(cards[0]!.style.getPropertyValue('--kpi-enamel')).toBe('var(--chart-1)');
    expect(cards[1]!.style.getPropertyValue('--kpi-enamel')).toBe('var(--chart-2)');
    expect(cards[2]!.style.getPropertyValue('--kpi-enamel')).toBe('var(--status-danger-border)');
    expect(screen.getByText('RAL 3020')).toBeTruthy();
  });

  it('renders a standalone card as a single bordered plate without a corner icon', () => {
    const { container } = render(<KpiCard label='A' value='1' />);
    const card = container.querySelector<HTMLElement>('[data-slot="kpi-card"]')!;
    expect(card.className).toContain('rounded-lg');
    expect(card.querySelector('svg')).toBeNull();
  });
});
