import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { resetAllFixtures } from '@/api/fixture-store';
import { driversFixtures } from '@/api/logistics/ops-fixtures';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { AddDriverDialog } from './AddDriverDialog';

vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => true }));

const invited = vi.hoisted(() => ({ calls: [] as unknown[] }));
vi.mock('@/api/company', async importOriginal => ({
  ...(await importOriginal<typeof import('@/api/company')>()),
  useInviteEmployeeMutation: () => ({
    isPending: false,
    error: null,
    mutateAsync: async (input: unknown) => {
      invited.calls.push(input);
      return input;
    },
  }),
}));
const toasts = vi.hoisted(() => ({ success: vi.fn(), info: vi.fn(), error: vi.fn(), warning: vi.fn() }));
vi.mock('@/components/overlays/toast', () => ({ toast: toasts }));

function renderDialog(props: Partial<React.ComponentProps<typeof AddDriverDialog>> = {}) {
  const onOpenChange = vi.fn();
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  render(
    <QueryClientProvider client={client}>
      <AddDriverDialog open onOpenChange={onOpenChange} pollIntervalMs={20} pollTimeoutMs={200} {...props} />
    </QueryClientProvider>
  );
  return onOpenChange;
}

function fill() {
  fireEvent.change(screen.getByLabelText(/Imię i nazwisko/), { target: { value: 'Jan Kierowca' } });
  fireEvent.change(screen.getByLabelText(/E-mail/), { target: { value: 'jan.kierowca@mega-trade.pl' } });
  fireEvent.change(screen.getByLabelText(/Telefon/), { target: { value: '+48 601 222 333' } });
  fireEvent.click(screen.getByRole('button', { name: 'Wyślij zaproszenie' }));
}

const profile = {
  id: 'drv-jan',
  name: 'Jan Kierowca',
  phone: '+48 601 222 333',
  email: 'jan.kierowca@mega-trade.pl',
  depot: null,
  status: 'INVITED' as const,
  nextTripId: null,
  categories: [],
};

beforeAll(() => initTestI18n('pl'));
beforeEach(() => {
  resetAllFixtures();
  invited.calls.length = 0;
  Object.values(toasts).forEach(fn => fn.mockClear());
});
afterEach(cleanup);

describe('AddDriverDialog (Dodaj kierowcę)', () => {
  it('sendsInviteWithFleetDriverRole', async () => {
    // the profile is already there, so the wait ends at once and nothing is left running
    driversFixtures.set([...driversFixtures.all(), profile]);
    renderDialog();
    fill();
    await waitFor(() => expect(invited.calls).toHaveLength(1));
    await waitFor(() => expect(toasts.success).toHaveBeenCalled());
    expect(invited.calls[0]).toMatchObject({
      email: 'jan.kierowca@mega-trade.pl',
      name: 'Jan Kierowca',
      phone: '+48 601 222 333',
      roles: ['FLEET_DRIVER'],
    });
  });

  it('waitsForDriverRow', async () => {
    const onOpenChange = renderDialog({ pollTimeoutMs: 2_000 });
    fill();
    await waitFor(() => expect(invited.calls).toHaveLength(1));
    // the profile reaches logistic by an event a moment later
    expect(onOpenChange).not.toHaveBeenCalled();
    window.setTimeout(() => driversFixtures.set([...driversFixtures.all(), profile]), 80);
    await waitFor(() => expect(toasts.success).toHaveBeenCalledWith('Kierowca Jan Kierowca dodany', expect.anything()));
    expect(onOpenChange).toHaveBeenCalledWith(false);
    expect(toasts.info).not.toHaveBeenCalled();
  });

  it('timeoutShowsPendingNotice', async () => {
    const onOpenChange = renderDialog({ pollTimeoutMs: 120 });
    fill();
    await waitFor(() =>
      expect(toasts.info).toHaveBeenCalledWith('Zaproszenie wysłane — kierowca pojawi się po chwili', expect.anything())
    );
    expect(onOpenChange).toHaveBeenCalledWith(false);
    expect(toasts.success).not.toHaveBeenCalled();
  });
});
