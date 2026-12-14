import { act, cleanup, fireEvent, render, screen } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import type { CompanyVerification } from '@/api/company';
import { ApiError } from '@/api/http';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { SubmitVerificationDialog } from './VerificationScreen';

const state = vi.hoisted(() => ({ mutate: vi.fn(), reset: vi.fn(), error: null as unknown }));

vi.mock('@/api/company', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@/api/company')>()),
  useCompanyProfileQuery: () => ({ data: { name: 'Magazyn Północ', nip: '5250001009', capabilities: [] } }),
  useSubmitVerificationMutation: () => ({
    mutate: state.mutate,
    reset: state.reset, // stable: the dialog resets its form when `reset` changes
    isPending: false,
    isError: state.error !== null,
    error: state.error,
  }),
}));

const verification = (requestedCapabilities?: CompanyVerification['requestedCapabilities']): CompanyVerification => ({
  status: 'NOT_VERIFIED',
  submittedAt: null,
  validUntil: null,
  reverificationDueAt: null,
  rejectionReason: null,
  infoRequest: null,
  registries: [],
  documents: [],
  ...(requestedCapabilities === undefined ? {} : { requestedCapabilities }),
});

function renderDialog(v: CompanyVerification) {
  return render(<SubmitVerificationDialog open onOpenChange={vi.fn()} verification={v} />);
}

const submitButton = () => screen.getByRole('button', { name: /Wyślij/ });

beforeAll(() => {
  initTestI18n('pl');
  // Radix (radio group / dialog) measures elements; jsdom has no ResizeObserver.
  globalThis.ResizeObserver ??= class {
    observe() {}
    unobserve() {}
    disconnect() {}
  } as unknown as typeof ResizeObserver;
});
beforeEach(() => {
  state.mutate.mockClear();
  state.error = null;
});
afterEach(cleanup);

describe('DLG-803: market capabilities of a warehouse-only company (WS-0)', () => {
  it('without requested capabilities: the choice is shown and required, BUY+SELL is sent', async () => {
    renderDialog(verification([]));
    expect(screen.getByTestId('verification-market-choice')).toBeTruthy();
    expect(screen.getByText('Kupujemy na rynku')).toBeTruthy();
    expect(screen.getByText('Kupujemy i sprzedajemy na rynku')).toBeTruthy();

    await act(async () => fireEvent.click(screen.getByRole('checkbox')));
    expect(submitButton().hasAttribute('disabled')).toBe(true); // consent alone is not enough

    await act(async () => fireEvent.click(screen.getByRole('radio', { name: /Kupujemy i sprzedajemy na rynku/ })));
    expect(submitButton().hasAttribute('disabled')).toBe(false);
    await act(async () => fireEvent.click(submitButton()));

    expect(state.mutate).toHaveBeenCalledTimes(1);
    expect(state.mutate.mock.calls[0]![0]).toEqual({ capabilities: ['BUY', 'SELL'] });
  });

  it('"Kupujemy na rynku" sends BUY only', async () => {
    renderDialog(verification([]));
    await act(async () => fireEvent.click(screen.getByRole('radio', { name: /^Kupujemy na rynku/ })));
    await act(async () => fireEvent.click(screen.getByRole('checkbox')));
    await act(async () => fireEvent.click(submitButton()));
    expect(state.mutate.mock.calls[0]![0]).toEqual({ capabilities: ['BUY'] });
  });

  it('with requested capabilities: no choice, the stored ones are used (no body)', async () => {
    renderDialog(verification(['BUY']));
    expect(screen.queryByTestId('verification-market-choice')).toBeNull();
    await act(async () => fireEvent.click(screen.getByRole('checkbox')));
    await act(async () => fireEvent.click(submitButton()));
    expect(state.mutate.mock.calls[0]![0]).toBeUndefined();
  });

  it('an older backend without the field: no choice', () => {
    renderDialog(verification());
    expect(screen.queryByTestId('verification-market-choice')).toBeNull();
  });

  it('KYB_CAPABILITIES_INVALID is explained in plain words', () => {
    state.error = new ApiError({ status: 422, code: 'KYB_CAPABILITIES_INVALID', detail: 'capabilities' });
    renderDialog(verification([]));
    expect(screen.getByText('Wybierz, co firma będzie robić na rynku')).toBeTruthy();
  });
});
