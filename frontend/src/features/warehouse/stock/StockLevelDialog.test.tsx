import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { resetAllFixtures } from '@/api/fixture-store';
import { stockFixtures } from '@/api/warehouse/fixtures';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { installDomPolyfills } from '../__tests__/dom-polyfills';

import { StockLevelDialog } from './StockLevelDialog';

vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => true }));

const stock = () => stockFixtures.all().find(s => s.productName.startsWith('Folia stretch 23'))!;

function setup() {
  const onOpenChange = vi.fn();
  render(
    <QueryClientProvider client={new QueryClient({ defaultOptions: { mutations: { retry: false } } })}>
      <StockLevelDialog stock={stock()} open onOpenChange={onOpenChange} />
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
beforeEach(resetAllFixtures);
afterEach(cleanup);

describe('StockLevelDialog (DLG-302)', () => {
  it('rejects max below min before submitting', async () => {
    const onOpenChange = setup();
    fireEvent.change(field(/^Minimum/), { target: { value: '50' } });
    fireEvent.change(field(/^Maksimum/), { target: { value: '20' } });
    save();

    expect(await screen.findByText('Maksimum nie może być mniejsze niż minimum (50).')).toBeTruthy();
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
});
