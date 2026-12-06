import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, within } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { resetAllFixtures } from '@/api/fixture-store';
import { zoneFixtures } from '@/api/warehouse/locations';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { installDomPolyfills } from '../__tests__/dom-polyfills';

import { NewStocktakeDialog } from './NewStocktakeDialog';

vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => true }));
vi.mock('@tanstack/react-router', async importOriginal => ({
  ...(await importOriginal<typeof import('@tanstack/react-router')>()),
  useNavigate: () => vi.fn(),
}));

const renderDialog = () =>
  render(
    <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
      <NewStocktakeDialog open onOpenChange={vi.fn()} />
    </QueryClientProvider>
  );

/** Opens the "Zakres" select of the dialog once; options fill in as the zones load. */
function openScope() {
  const dialog = screen.getByRole('dialog');
  const [, scope] = within(dialog).getAllByRole('combobox');
  fireEvent.keyDown(scope!, { key: 'Enter' });
}

beforeAll(async () => {
  await initTestI18n('pl');
  installDomPolyfills();
});
beforeEach(resetAllFixtures);
afterEach(cleanup);

describe('NewStocktakeDialog (DLG-308)', () => {
  it('lists the real zones of the chosen warehouse', async () => {
    zoneFixtures.upsert({ id: 'SZC1-Z', warehouseId: 'SZC1', code: 'Z', name: 'strefa testowa', kind: 'STORAGE' }, z => z.id);
    renderDialog();
    await screen.findByText('Nowa inwentaryzacja');
    openScope();
    await screen.findByRole('option', { name: 'Strefa Z — strefa testowa' });
    const options = screen.getAllByRole('option').map(o => o.textContent);
    expect(options.at(-1)).toBe('Cały magazyn');
    expect(options.slice(0, -1).sort()).toEqual(
      [
        'Strefa PRZYJĘCIA — Przyjęcia',
        'Strefa A — chemia',
        'Strefa C — chemia gospodarcza',
        'Strefa D — opakowania',
        'Strefa Z — strefa testowa',
      ].sort()
    );
  });
});
