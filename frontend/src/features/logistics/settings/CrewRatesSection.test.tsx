import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, cleanup, fireEvent, render, renderHook, screen, waitFor } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { resetAllFixtures } from '@/api/fixture-store';
import { useCrewRatesQuery, useSaveCrewRatesMutation } from '@/api/logistics';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { CrewRatesSection } from './PlanningSettingsScreen';

vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => true }));

function makeWrapper() {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } });
  function Wrapper({ children }: { children: React.ReactNode }) {
    return <QueryClientProvider client={client}>{children}</QueryClientProvider>;
  }
  return Wrapper;
}

beforeAll(() => initTestI18n('pl'));
beforeEach(() => resetAllFixtures());
afterEach(cleanup);

describe('crew rates (SCR-418) with fixtures on', () => {
  it('returns the configuration defaults before any change', async () => {
    const { result } = renderHook(() => useCrewRatesQuery(), { wrapper: makeWrapper() });
    await waitFor(() => expect(result.current.isSuccess).toBe(true));
    expect(result.current.data).toEqual({
      overnightAllowance: 180,
      secondDriverPerHour: 45,
      overtimeFactor: 1.5,
      updatedAt: null,
    });
  });

  it('persists a save in the session store', async () => {
    const wrapper = makeWrapper();
    const { result } = renderHook(() => ({ query: useCrewRatesQuery(), save: useSaveCrewRatesMutation() }), {
      wrapper,
    });
    await waitFor(() => expect(result.current.query.isSuccess).toBe(true));
    await act(() =>
      result.current.save.mutateAsync({ overnightAllowance: 200, secondDriverPerHour: 50.5, overtimeFactor: 1.75 })
    );
    await waitFor(() => expect(result.current.query.data?.overnightAllowance).toBe(200));
    expect(result.current.query.data).toMatchObject({ secondDriverPerHour: 50.5, overtimeFactor: 1.75 });
    expect(result.current.query.data?.updatedAt).toEqual(expect.any(String));
  });

  it('edits and saves the rates from the section', async () => {
    render(<CrewRatesSection />, { wrapper: makeWrapper() });
    const overnight = await screen.findByLabelText(/Ryczałt za nocleg poza bazą/);
    expect((overnight as HTMLInputElement).value).toBe('180');
    expect(screen.getByText('Obowiązują wartości domyślne z konfiguracji')).toBeTruthy();

    fireEvent.change(overnight, { target: { value: '220' } });
    fireEvent.click(screen.getByRole('button', { name: 'Zapisz stawki' }));

    await waitFor(() => expect(screen.getByText(/Ostatnia zmiana:/)).toBeTruthy());
    expect((screen.getByLabelText(/Ryczałt za nocleg poza bazą/) as HTMLInputElement).value).toBe('220');
  });

  it('rejects a negative value on the client and does not save', async () => {
    render(<CrewRatesSection />, { wrapper: makeWrapper() });
    const secondDriver = await screen.findByLabelText(/Stawka drugiego kierowcy/);

    fireEvent.change(secondDriver, { target: { value: '-5' } });
    fireEvent.click(screen.getByRole('button', { name: 'Zapisz stawki' }));

    expect(await screen.findByText('Podaj wartość od 0 do 10 000')).toBeTruthy();
    expect(screen.getByText('Obowiązują wartości domyślne z konfiguracji')).toBeTruthy();
  });
});
