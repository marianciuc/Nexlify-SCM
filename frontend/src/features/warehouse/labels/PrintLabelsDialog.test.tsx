import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeAll, describe, expect, it, vi } from 'vitest';

import { labelCount, labelRequestWire, MAX_LABELS } from '@/api/warehouse/labels';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { installDomPolyfills } from '../__tests__/dom-polyfills';

import { PrintLabelsDialog, type LabelSubject } from './PrintLabelsDialog';

vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => true }));

const products: LabelSubject = {
  kind: 'products',
  items: [{ productId: 'p1', name: 'Taśma pakowa' }],
};

const renderDialog = (subject: LabelSubject = products) =>
  render(
    <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
      <PrintLabelsDialog open onOpenChange={vi.fn()} subject={subject} />
    </QueryClientProvider>
  );

beforeAll(async () => {
  await initTestI18n('pl');
  installDomPolyfills();
  URL.createObjectURL = vi.fn(() => 'blob:labels');
  URL.revokeObjectURL = vi.fn();
  window.open = vi.fn();
});
afterEach(cleanup);

describe('PrintLabelsDialog (DLG-324)', () => {
  it('creates the PDF and offers to open or download it', async () => {
    renderDialog();
    fireEvent.click(await screen.findByRole('button', { name: /Utwórz PDF/ }));
    expect(await screen.findByText('Plik PDF jest gotowy.')).toBeTruthy();
    expect(screen.getByRole('link', { name: /Otwórz PDF/ }).getAttribute('href')).toBe('blob:labels');
  });

  it('blocks more than 2000 labels with the limit in the message', async () => {
    renderDialog();
    fireEvent.change(await screen.findByLabelText(/Liczba kopii/), { target: { value: '2001' } });
    expect(await screen.findByText(/Najwyżej 2\s?000 etykiet/)).toBeTruthy();
    fireEvent.click(screen.getByRole('button', { name: /Utwórz PDF/ }));
    await waitFor(() => expect(screen.queryByText('Plik PDF jest gotowy.')).toBeNull());
  });

  it('a posted PZ asks for one label per line or per unit', async () => {
    renderDialog({ kind: 'document', documentId: 'd1', number: 'PZ/SZC1/2026/12/0001' });
    expect(await screen.findByText('Jedna etykieta na pozycję dokumentu')).toBeTruthy();
    expect(screen.getByText('Jedna etykieta na każdą sztukę')).toBeTruthy();
  });
});

describe('label request wire format', () => {
  it('sends items for products and documentId + per for a document', () => {
    expect(labelRequestWire({ kind: 'products', format: 'A4_3X7', items: [{ productId: 'p1', copies: 2 }] })).toEqual({
      path: '/api/v1/inventory/labels/products',
      body: { format: 'A4_3X7', items: [{ productId: 'p1', copies: 2 }] },
    });
    expect(labelRequestWire({ kind: 'productsOfDocument', format: 'SINGLE_60X40', documentId: 'd1', per: 'UNIT' })).toEqual({
      path: '/api/v1/inventory/labels/products',
      body: { format: 'SINGLE_60X40', documentId: 'd1', per: 'UNIT' },
    });
  });

  it('counts copies over all items and leaves a document count to the server', () => {
    expect(labelCount({ kind: 'locations', format: 'A4_3X7', items: [{ locationId: 'a', copies: 3 }, { locationId: 'b', copies: 4 }] })).toBe(7);
    expect(labelCount({ kind: 'productsOfDocument', format: 'A4_3X7', documentId: 'd', per: 'LINE' })).toBeNull();
    expect(MAX_LABELS).toBe(2000);
  });
});
