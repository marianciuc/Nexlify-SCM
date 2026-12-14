import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { resetAllFixtures } from '@/api/fixture-store';
import { courierFixtures, type CourierView } from '@/api/logistics/courier';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { CreateParcelDialog } from './CreateParcelDialog';

vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => true }));

function renderDialog(props: Partial<React.ComponentProps<typeof CreateParcelDialog>> = {}) {
  const onCreated = vi.fn<(parcel: CourierView) => void>();
  const onOpenChange = vi.fn();
  render(
    <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
      <CreateParcelDialog open onOpenChange={onOpenChange} onCreated={onCreated} {...props} />
    </QueryClientProvider>
  );
  return { onCreated, onOpenChange };
}

const type = (label: string | RegExp, value: string) => fireEvent.change(screen.getByLabelText(label), { target: { value } });

beforeAll(async () => {
  globalThis.ResizeObserver ??= class {
    observe() {}
    unobserve() {}
    disconnect() {}
  } as unknown as typeof ResizeObserver;
  await initTestI18n('pl');
});
beforeEach(resetAllFixtures);
afterEach(cleanup);

describe('CreateParcelDialog (WS-7)', () => {
  it('showsTheThreeSourcesTheServicesAndTheSizesWithDimensions', async () => {
    renderDialog();
    expect(await screen.findByRole('radio', { name: 'Zamówienie sprzedaży (sprzedaż bezpośrednia)' })).toBeTruthy();
    expect(screen.getByRole('radio', { name: 'Zamówienie rynkowe z dostawą własną' })).toBeTruthy();
    expect(screen.getByRole('radio', { name: 'Bez powiązania' })).toBeTruthy();
    expect(screen.getByRole('radio', { name: 'Paczkomat' })).toBeTruthy();
    expect(screen.getByRole('radio', { name: 'Kurier' })).toBeTruthy();
    expect(screen.getByRole('radio', { name: 'A · 8 × 38 × 64 cm' })).toBeTruthy();
    expect(screen.getByRole('radio', { name: 'B · 19 × 38 × 64 cm' })).toBeTruthy();
    expect(screen.getByRole('radio', { name: 'C · 41 × 38 × 64 cm' })).toBeTruthy();
    // the price per label of the carrier is named in the description
    expect(await screen.findByText(/Przewoźnik: Przewoźnik testowy\. Pierwsze pobranie etykiety kosztuje 8,90/)).toBeTruthy();
  });

  it('emptyFormShowsErrorsAndSendsNothing', async () => {
    const { onCreated } = renderDialog();
    fireEvent.click(await screen.findByRole('button', { name: 'Utwórz przesyłkę' }));
    expect(await screen.findAllByText('To pole jest wymagane.')).not.toHaveLength(0);
    type(/^Waga/, '30');
    fireEvent.click(screen.getByRole('button', { name: 'Utwórz przesyłkę' }));
    expect(await screen.findByText('Podaj wagę od 0,1 do 25 kg.')).toBeTruthy();
    expect(onCreated).not.toHaveBeenCalled();
    expect(courierFixtures.all()).toHaveLength(2);
  });

  it('lockerParcelIsCreatedWithWholeGrams', async () => {
    const { onCreated, onOpenChange } = renderDialog();
    fireEvent.click(await screen.findByRole('radio', { name: 'B · 19 × 38 × 64 cm' }));
    type(/^Waga/, '1,5');
    type(/^Imię/, 'Ewa');
    type(/^Nazwisko/, 'Lis');
    type(/^E-mail/, 'ewa@example.pl');
    type(/^Telefon/, '+48 600 100 200');
    type(/^Kod paczkomatu/, 'kra010');
    fireEvent.click(screen.getByRole('button', { name: 'Utwórz przesyłkę' }));
    await waitFor(() => expect(onCreated).toHaveBeenCalledTimes(1));
    const parcel = onCreated.mock.calls[0]![0];
    expect(parcel).toMatchObject({ service: 'LOCKER', parcelSize: 'B', weightKg: 1.5, lockerCode: 'KRA010', receiverName: 'Ewa Lis', status: 'LABEL_READY' });
    expect(onOpenChange).toHaveBeenCalledWith(false);
    expect(courierFixtures.all()).toHaveLength(3);
  });

  it('courierServiceAsksForTheAddressInsteadOfTheLocker', async () => {
    renderDialog();
    expect(await screen.findByLabelText(/^Kod paczkomatu/)).toBeTruthy();
    fireEvent.click(screen.getByRole('radio', { name: 'Kurier' }));
    expect(screen.queryByLabelText(/^Kod paczkomatu/)).toBeNull();
    for (const label of [/^Ulica/, /^Numer budynku/, /^Kod pocztowy/, /^Miejscowość/]) expect(screen.getByLabelText(label)).toBeTruthy();
    type(/^Kod pocztowy/, '31019');
    fireEvent.click(screen.getByRole('button', { name: 'Utwórz przesyłkę' }));
    expect(await screen.findByText('Podaj kod w formacie 00-000.')).toBeTruthy();
  });

  it('aPrefilledSalesOrderIsFixedAndCarriedInTheRequest', async () => {
    const { onCreated } = renderDialog({
      initial: { sourceType: 'SALES_ORDER', salesOrderId: 'so-1', sourceNumber: 'ZS/2026/12/0007', companyName: 'Sklep Krakowski Hurt', email: 'biuro@sklep.pl', phone: '123456789', service: 'COURIER', street: 'Floriańska', buildingNumber: '18', city: 'Kraków', postCode: '31-019' },
      sourceLabel: 'Zamówienie sprzedaży ZS/2026/12/0007',
    });
    expect((await screen.findByTestId('courier-source-fixed')).textContent).toBe('Zamówienie sprzedaży ZS/2026/12/0007');
    expect(within(screen.getByTestId('courier-source')).queryByRole('radio')).toBeNull();
    expect((screen.getByLabelText(/^Firma/) as HTMLInputElement).value).toBe('Sklep Krakowski Hurt');
    type(/^Waga/, '12');
    type(/^Imię/, 'Jan');
    type(/^Nazwisko/, 'Kowalski');
    fireEvent.click(screen.getByRole('button', { name: 'Utwórz przesyłkę' }));
    await waitFor(() => expect(onCreated).toHaveBeenCalledTimes(1));
    expect(onCreated.mock.calls[0]![0]).toMatchObject({ sourceType: 'SALES_ORDER', sourceId: 'so-1', sourceNumber: 'ZS/2026/12/0007', service: 'COURIER', address: 'Floriańska 18, 31-019 Kraków' });
  });
});
