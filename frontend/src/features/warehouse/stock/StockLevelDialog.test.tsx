import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { resetAllFixtures } from '@/api/fixture-store';
import { ApiError } from '@/api/http';
import { stockFixtures } from '@/api/warehouse/fixtures';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';
import useAuthStore from '@/service/auth/auth-store';

import { installDomPolyfills } from '../__tests__/dom-polyfills';

import { StockLevelDialog } from './StockLevelDialog';

vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => true }));

const stock = () => stockFixtures.all().find(s => s.productName.startsWith('Folia stretch 23'))!;

function setup(productId?: string) {
  const onOpenChange = vi.fn();
  render(
    <QueryClientProvider
      client={new QueryClient({ defaultOptions: { mutations: { retry: false } } })}
    >
      <StockLevelDialog stock={stock()} productId={productId} open onOpenChange={onOpenChange} />
    </QueryClientProvider>
  );
  return onOpenChange;
}

const field = (name: RegExp) => screen.getByRole('textbox', { name }) as HTMLInputElement;
const save = () => fireEvent.click(screen.getByRole('button', { name: 'Zapisz' }));

beforeAll(async () => {
  await initTestI18n('pl');
  installDomPolyfills();
});
const signIn = (roles: string[]) =>
  useAuthStore.setState({
    isAuthenticated: true,
    userData: { id: 'u1', email: '', firstName: '', lastName: '', companyId: 'cmp-nowak', roles },
  });

beforeEach(() => {
  resetAllFixtures();
  signIn(['WAREHOUSE_SUPERVISOR']);
});
afterEach(cleanup);

describe('StockLevelDialog (DLG-302)', () => {
  it('rejects max below min before submitting', async () => {
    const onOpenChange = setup();
    fireEvent.change(field(/^Minimum/), { target: { value: '50' } });
    fireEvent.change(field(/^Maksimum/), { target: { value: '20' } });
    save();

    expect(
      await screen.findByText('Maksimum nie może być mniejsze niż minimum (50).')
    ).toBeTruthy();
    expect(field(/^Maksimum/).getAttribute('aria-invalid')).toBe('true');
    expect(onOpenChange).not.toHaveBeenCalled();
    expect(stock().reorderPoint).not.toBe(50); // nothing was sent
  });

  it('saves min, max and reorder quantity', async () => {
    const onOpenChange = setup();
    fireEvent.change(field(/^Minimum/), { target: { value: '40' } });
    fireEvent.change(field(/^Maksimum/), { target: { value: '400' } });
    fireEvent.change(field(/^Ilość do zamówienia/), { target: { value: '120' } });
    save();

    await waitFor(() => expect(onOpenChange).toHaveBeenCalledWith(false));
    expect(stock()).toMatchObject({ reorderPoint: 40, max: 400, reorderQty: 120 });
  });

  it('rejects values above the API integer range with a field message', async () => {
    const onOpenChange = setup();
    fireEvent.change(field(/^Minimum/), { target: { value: '2147483648' } });
    fireEvent.change(field(/^Maksimum/), { target: { value: '99999999999' } });
    fireEvent.change(field(/^Ilość do zamówienia/), { target: { value: '2147483648' } });
    save();

    expect(
      (await screen.findAllByText(/Największa dozwolona wartość to 2\s?147\s?483\s?647/)).length
    ).toBe(3);
    expect(field(/^Minimum/).getAttribute('aria-invalid')).toBe('true');
    expect(onOpenChange).not.toHaveBeenCalled();

    fireEvent.change(field(/^Minimum/), { target: { value: '2147483647' } });
    fireEvent.change(field(/^Maksimum/), { target: { value: '2147483647' } });
    fireEvent.change(field(/^Ilość do zamówienia/), { target: { value: '2147483647' } });
    save();
    await waitFor(() => expect(onOpenChange).toHaveBeenCalledWith(false));
  });

  it('without the role of the notify endpoint the notify controls are not rendered and bounds still save', async () => {
    signIn(['SALES_MANAGER']); // may open nothing here on the server, but the dialog must not offer notify
    const before = [...stock().notify];
    const onOpenChange = setup();
    expect(screen.queryByText('Kogo powiadomić')).toBeNull();
    fireEvent.change(field(/^Minimum/), { target: { value: '33' } });
    save();
    await waitFor(() => expect(onOpenChange).toHaveBeenCalledWith(false));
    expect(stock()).toMatchObject({ reorderPoint: 33, notify: before });
  });

  it('saves the notify roles only when they were changed', async () => {
    const onOpenChange = setup();
    expect(screen.getByText('Kogo powiadomić')).toBeTruthy();
    fireEvent.click(screen.getByRole('checkbox', { name: 'Sprzedawca' }));
    save();
    await waitFor(() => expect(onOpenChange).toHaveBeenCalledWith(false));
    expect(stock().notify).toContain('SAL');
  });

  it('shows a server rejection of the reorderPoint field on the minimum, never silently', async () => {
    const original = stockFixtures.update.bind(stockFixtures);
    vi.spyOn(stockFixtures, 'update').mockImplementationOnce(() => {
      throw new ApiError({
        status: 422,
        code: 'REORDER_POINT_INVALID',
        detail: 'x',
        errors: [{ field: 'reorderPoint', message: 'MAX' }],
      });
    });
    const onOpenChange = setup();
    fireEvent.click(screen.getByRole('checkbox', { name: 'Sprzedawca' })); // notify changed: that call goes first
    save();
    expect(await screen.findByText(/Serwer odrzucił to minimum/)).toBeTruthy();
    expect(field(/^Minimum/).getAttribute('aria-invalid')).toBe('true');
    expect(onOpenChange).not.toHaveBeenCalled();
    vi.restoreAllMocks();
    void original;
  });

  it('an empty notify list is allowed: bounds still save and nobody is notified', async () => {
    const onOpenChange = setup();
    for (const box of screen.getAllByRole('checkbox')) {
      if ((box as HTMLElement).getAttribute('data-state') === 'checked') fireEvent.click(box);
    }
    fireEvent.change(field(/^Minimum/), { target: { value: '44' } });
    save();
    await waitFor(() => expect(onOpenChange).toHaveBeenCalledWith(false));
    expect(stock()).toMatchObject({ reorderPoint: 44, notify: [] });
  });

  it('lists the reorder-point history only when it knows the product (WS-5)', async () => {
    const { unmount } = render(
      <QueryClientProvider client={new QueryClient()}>
        <StockLevelDialog stock={stock()} open onOpenChange={vi.fn()} />
      </QueryClientProvider>
    );
    expect(screen.queryByTestId('stock-level-history')).toBeNull();
    unmount();
    setup('prd-folia');
    expect(await screen.findByTestId('stock-level-history')).toBeTruthy();
  });
});
