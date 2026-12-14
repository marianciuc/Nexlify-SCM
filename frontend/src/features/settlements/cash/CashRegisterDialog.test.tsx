import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { cashRegisterFixtures } from '@/api/billing/settlements-fixtures';
import { resetAllFixtures } from '@/api/fixture-store';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { signIn } from '../../trade/orders/order-test-utils';
import { installDomPolyfills } from '../../warehouse/__tests__/dom-polyfills';

import { CashRegisterDialog } from './CashRegisterDialog';

vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => true }));
vi.mock('@/components/forms/DatePicker', () => ({
  DatePicker: ({ 'aria-label': label, disabled }: { 'aria-label'?: string; disabled?: boolean }) => <input type='date' aria-label={label} disabled={disabled} readOnly />,
}));

function wrapper({ children }: { children: React.ReactNode }) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } });
  return <QueryClientProvider client={client}>{children}</QueryClientProvider>;
}

beforeAll(async () => {
  await initTestI18n('pl');
  installDomPolyfills();
});
beforeEach(() => {
  resetAllFixtures();
  signIn(['COMPANY_ADMIN']);
});
afterEach(cleanup);

describe('CashRegisterDialog', () => {
  it('validatesCodeAndNameBeforeSending', async () => {
    const onSaved = vi.fn();
    render(<CashRegisterDialog open onOpenChange={() => undefined} onSaved={onSaved} />, { wrapper });
    fireEvent.change(screen.getByRole('textbox', { name: 'Kod kasy' }), { target: { value: 'za-dlugi-kod' } });
    fireEvent.click(screen.getByRole('button', { name: 'Załóż kasę' }));
    expect(await screen.findByText('Kod ma 1–6 znaków: wielkie litery i cyfry.')).toBeTruthy();
    expect(screen.getByText('Podaj nazwę kasy.')).toBeTruthy();
    expect(onSaved).not.toHaveBeenCalled();
  });

  it('editShowsTheNoteAndKeepsIt', async () => {
    const k1 = cashRegisterFixtures.find(r => r.id === 'reg-k1')!;
    const onSaved = vi.fn();
    render(<CashRegisterDialog open onOpenChange={() => undefined} register={{ ...k1, actions: { ...k1.actions, canEdit: true } }} onSaved={onSaved} />, { wrapper });
    const note = screen.getByRole('textbox', { name: 'Notatka' }) as HTMLTextAreaElement;
    expect(note.value).toBe('Kasa przy wejściu do biura');
    expect((screen.getByRole('textbox', { name: 'Kod kasy' }) as HTMLInputElement).disabled).toBe(true);
    fireEvent.change(screen.getByRole('textbox', { name: 'Nazwa' }), { target: { value: 'Kasa główna 2' } });
    fireEvent.click(screen.getByRole('button', { name: 'Zapisz zmiany' }));
    await waitFor(() => expect(onSaved).toHaveBeenCalled());
    expect(cashRegisterFixtures.find(r => r.id === 'reg-k1')!.note).toBe('Kasa przy wejściu do biura');
    expect(cashRegisterFixtures.find(r => r.id === 'reg-k1')!.name).toBe('Kasa główna 2');
  });
});
