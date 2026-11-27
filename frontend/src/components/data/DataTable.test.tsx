import { createColumnHelper } from '@tanstack/react-table';
import { cleanup, fireEvent, render, screen, within } from '@testing-library/react';
import { afterEach, beforeAll, describe, expect, it, vi } from 'vitest';

import { DataTable } from './DataTable';
import { MonoCell, NumberCell, TextCell } from './DataTableCells';
import { initTestI18n } from './test-i18n';

interface Order {
  id: string;
  number: string;
  company: string;
  amount: number;
}

const ORDERS: Order[] = [
  { id: 'a', number: 'ZAM/2026/11/0142', company: 'Hurtownia Bracia Nowak', amount: 12480 },
  { id: 'b', number: 'ZAM/2026/11/0141', company: 'ChemPol S.A.', amount: 640 },
  { id: 'c', number: 'ZAM/2026/11/0139', company: 'Budmat Sp. z o.o.', amount: 8214.5 },
];

const col = createColumnHelper<Order>();
const columns = [
  col.accessor('number', { header: 'Numer', meta: { type: 'mono' }, cell: (c) => <MonoCell>{c.getValue()}</MonoCell> }),
  col.accessor('company', { header: 'Sprzedawca', cell: (c) => <TextCell>{c.getValue()}</TextCell> }),
  col.accessor('amount', { header: 'Kwota netto', meta: { type: 'number' }, cell: (c) => <NumberCell>{c.getValue()}</NumberCell> }),
];

/**
 * The desktop `<table>` (the mobile card list is rendered alongside and hidden by CSS). Looked up once per test and
 * then queried through the DOM: every `*ByRole` call walks the accessibility tree of the whole document (table + card
 * list) and runs `getComputedStyle` per node, which under a loaded parallel run pushed the first test past 5 s.
 */
const getTable = () => screen.getByRole('table', { name: 'Zamówienia' });
const bodyNumbers = (table: HTMLElement) =>
  Array.from(table.querySelectorAll('tbody tr'), (row) => row.querySelector('td')?.textContent ?? null);

beforeAll(async () => {
  await initTestI18n('pl');
  // Warm-up outside the 5 s test budget: the first render of a file pays the one-off cost of React, TanStack Table
  // and dom-accessibility-api (JIT, style caches) — on a loaded parallel run that alone took seconds of test 1.
  render(<DataTable label='Zamówienia' columns={columns} data={ORDERS} getRowId={(o) => o.id} selectable />);
  within(getTable()).getAllByRole('columnheader');
  cleanup();
});
afterEach(cleanup);

describe('DataTable', () => {
  it('sorts by a column header: none → ascending → descending, with aria-sort', () => {
    render(<DataTable label='Zamówienia' columns={columns} data={ORDERS} getRowId={(o) => o.id} />);
    const table = getTable();
    const amountHeader = within(table).getByRole('columnheader', { name: /Kwota netto/ });
    expect(amountHeader.getAttribute('aria-sort')).toBe('none');
    expect(bodyNumbers(table)).toEqual(['ZAM/2026/11/0142', 'ZAM/2026/11/0141', 'ZAM/2026/11/0139']);

    const sortButton = within(amountHeader).getByRole('button', { name: 'Sortuj według: Kwota netto' });
    fireEvent.click(sortButton);
    expect(amountHeader.getAttribute('aria-sort')).toBe('ascending');
    expect(bodyNumbers(table)).toEqual(['ZAM/2026/11/0141', 'ZAM/2026/11/0139', 'ZAM/2026/11/0142']);

    fireEvent.click(sortButton);
    expect(amountHeader.getAttribute('aria-sort')).toBe('descending');
    expect(bodyNumbers(table)).toEqual(['ZAM/2026/11/0142', 'ZAM/2026/11/0139', 'ZAM/2026/11/0141']);
  });

  it('right-aligns number columns', () => {
    render(<DataTable label='Zamówienia' columns={columns} data={ORDERS} />);
    const header = within(getTable()).getByRole('columnheader', { name: /Kwota netto/ });
    expect(header.className).toContain('text-right');
  });

  it('renders the inline empty state when there are no rows', () => {
    render(<DataTable label='Zamówienia' columns={columns} data={[]} />);
    expect(within(getTable()).getByText('Brak danych')).toBeTruthy();
    expect(within(getTable()).getByText('Nie ma tu jeszcze żadnych pozycji.')).toBeTruthy();
  });

  it('renders skeleton rows while loading and no empty state', () => {
    render(<DataTable label='Zamówienia' columns={columns} data={[]} loading loadingRows={4} />);
    const table = getTable();
    expect(table.getAttribute('aria-busy')).toBe('true');
    // header row + 4 skeleton rows (hidden from assistive tech)
    expect(table.querySelectorAll('tbody tr')).toHaveLength(4);
    expect(table.querySelectorAll('tbody [data-slot="skeleton"]').length).toBeGreaterThanOrEqual(4 * columns.length);
    expect(screen.queryByText('Brak danych')).toBeNull();
  });

  it('renders the inline error state with correlation id and retry', () => {
    const onRetry = vi.fn();
    render(<DataTable label='Zamówienia' columns={columns} data={[]} error={{ correlationId: '7f3c9a2e-41b8', onRetry }} />);
    const table = getTable();
    expect(within(table).getByText('ID błędu: 7f3c9a2e-41b8')).toBeTruthy();
    fireEvent.click(within(table).getByRole('button', { name: /Spróbuj ponownie/ }));
    expect(onRetry).toHaveBeenCalledTimes(1);
  });

  it('selects rows and reports the selection; row click ignores the checkbox', () => {
    const onSelection = vi.fn();
    const onRowClick = vi.fn();
    render(
      <DataTable
        label='Zamówienia'
        columns={columns}
        data={ORDERS}
        getRowId={(o) => o.id}
        selectable
        onRowSelectionChange={onSelection}
        onRowClick={onRowClick}
      />
    );
    const table = getTable();
    const rowBoxes = within(table).getAllByLabelText('Zaznacz wiersz');
    fireEvent.click(rowBoxes[1] as HTMLElement);
    expect(onSelection).toHaveBeenLastCalledWith({ b: true });
    expect(onRowClick).not.toHaveBeenCalled();

    fireEvent.click(within(table).getByText('Budmat Sp. z o.o.'));
    expect(onRowClick).toHaveBeenCalledWith(ORDERS[2]);

    fireEvent.click(within(table).getByLabelText('Zaznacz wszystkie wiersze'));
    expect(onSelection).toHaveBeenLastCalledWith({ a: true, b: true, c: true });
  });
});
