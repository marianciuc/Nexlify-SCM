import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeAll, describe, expect, it, vi } from 'vitest';

import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { ConfirmDialog } from '../ConfirmDialog';

beforeAll(() => initTestI18n('pl'));
afterEach(cleanup);

describe('ConfirmDialog', () => {
  it('shows the question, consequences and verb-repeating actions (vault 85 §4)', () => {
    render(
      <ConfirmDialog
        open
        onOpenChange={() => undefined}
        type='destructive'
        title='Anulować zamówienie ZAM/2026/11/0142?'
        description='Rezerwacja 40 szt. zostanie zwolniona, faktury anulowane.'
        confirmLabel='Anuluj zamówienie'
        cancelLabel='Nie anuluj'
        onConfirm={() => undefined}
      />
    );
    expect(screen.getByRole('alertdialog', { name: 'Anulować zamówienie ZAM/2026/11/0142?' })).toBeTruthy();
    expect(screen.getByText('Rezerwacja 40 szt. zostanie zwolniona, faktury anulowane.')).toBeTruthy();
    expect(screen.getByRole('button', { name: 'Anuluj zamówienie' })).toBeTruthy();
    expect(screen.getByRole('button', { name: 'Nie anuluj' })).toBeTruthy();
    expect(screen.queryByRole('button', { name: /^(OK|Tak)$/ })).toBeNull();
  });

  it('defaults the safe action to "Nie, wróć"', () => {
    render(
      <ConfirmDialog
        open
        onOpenChange={() => undefined}
        title='Złożyć zamówienie?'
        description='Zamówienie trafi do 3 sprzedawców.'
        confirmLabel='Złóż zamówienie'
        onConfirm={() => undefined}
      />
    );
    expect(screen.getByRole('button', { name: 'Nie, wróć' })).toBeTruthy();
  });

  it('awaits an async confirm, then closes', async () => {
    const onOpenChange = vi.fn();
    let resolve!: () => void;
    const onConfirm = vi.fn(() => new Promise<void>(r => (resolve = r)));
    render(
      <ConfirmDialog
        open
        onOpenChange={onOpenChange}
        type='destructive'
        title='Anulować?'
        description='Skutki.'
        confirmLabel='Anuluj zamówienie'
        onConfirm={onConfirm}
      />
    );
    fireEvent.click(screen.getByRole('button', { name: 'Anuluj zamówienie' }));
    expect(onConfirm).toHaveBeenCalledTimes(1);
    await waitFor(() => expect(screen.getByRole('button', { name: 'Anuluj zamówienie' }).getAttribute('aria-busy')).toBe('true'));
    resolve();
    await waitFor(() => expect(onOpenChange).toHaveBeenCalledWith(false));
  });
});
