import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { subscriptionFixtures } from '@/api/company/fixtures';
import { resetAllFixtures } from '@/api/fixture-store';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { installDomPolyfills } from '../../warehouse/__tests__/dom-polyfills';
import { orderWrapper as wrapper, signIn } from '../orders/order-test-utils';

import { deliveryBlocksConfirm, draftFromServer, draftToInput, EMPTY_DELIVERY } from './delivery-draft';
import { DeliverySection } from './DeliverySection';
import { NEW_ORDER, SalesOrderScreen } from './SalesOrderScreen';

vi.setConfig({ testTimeout: 20_000 });

const navigate = vi.hoisted(() => vi.fn());
vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => true }));
vi.mock('@tanstack/react-router', async importOriginal => ({
  ...(await importOriginal<typeof import('@tanstack/react-router')>()),
  useNavigate: () => navigate,
  Link: ({ children, to }: { children: React.ReactNode; to: string }) => <a href={to}>{children}</a>,
}));
vi.mock('@/components/navigation/BackLink', () => ({
  BackLink: ({ children }: { children: React.ReactNode }) => <a href='/back'>{children}</a>,
}));
vi.mock('@/components/navigation/crumb-label', () => ({ useCrumbLabel: () => undefined }));

beforeAll(async () => {
  await initTestI18n('pl');
  installDomPolyfills();
});
beforeEach(() => {
  resetAllFixtures();
  navigate.mockReset();
  signIn(['COMPANY_ADMIN']);
});
afterEach(cleanup);

const enableTransport = () => subscriptionFixtures.update(() => true, s => ({ ...s, modules: [...s.modules, 'TRANSPORT'] }));
const NOWAK = /Hurtownia Bracia Nowak/;

describe('delivery draft', () => {
  it('blocksConfirmUntilTheOwnFleetAddressHasCoordinates', () => {
    expect(deliveryBlocksConfirm(EMPTY_DELIVERY)).toBe(false);
    const own = { ...EMPTY_DELIVERY, mode: 'OWN_FLEET' as const, street: 'Długa 1', postalCode: '00-001', city: 'Warszawa' };
    expect(deliveryBlocksConfirm(own)).toBe(true);
    expect(deliveryBlocksConfirm({ ...own, lat: 52.2, lng: 21 })).toBe(false);
  });

  it('sendsOnlyTheModeForAPickupAndTheWholeBlockForOwnFleet', () => {
    expect(draftToInput(EMPTY_DELIVERY)).toEqual({ mode: 'PICKUP' });
    const input = draftToInput({ ...EMPTY_DELIVERY, mode: 'OWN_FLEET', street: ' Długa 1 ', city: 'Warszawa', lat: 52.2, lng: 21 });
    expect(input).toMatchObject({ mode: 'OWN_FLEET', street: 'Długa 1', city: 'Warszawa', lat: 52.2, lng: 21, windowFrom: '08:00', windowTo: '16:00' });
    expect(draftFromServer(undefined)).toEqual(EMPTY_DELIVERY);
  });
});

describe('DeliverySection', () => {
  it('prefillsTheCounterpartyAddressAndResetsCoordinatesOnEdit', async () => {
    const changes: unknown[] = [];
    function Host() {
      const [draft, setDraft] = React.useState(EMPTY_DELIVERY);
      changes.push(draft);
      return <DeliverySection draft={draft} onChange={setDraft} counterparty={{ street: 'Długa 5', postalCode: '60-001', city: 'Poznań' }} />;
    }
    render(<Host />, { wrapper });
    expect(screen.queryByRole('textbox', { name: 'Ulica i numer' })).toBeNull();
    fireEvent.click(screen.getByRole('radio', { name: 'Dostawa własnym transportem' }));
    expect((screen.getByRole('textbox', { name: 'Ulica i numer' }) as HTMLInputElement).value).toBe('Długa 5');
    expect((screen.getByRole('textbox', { name: 'Miasto' }) as HTMLInputElement).value).toBe('Poznań');
    expect(screen.getByTestId('delivery-coords-hint')).toBeTruthy();

    fireEvent.click(screen.getByRole('button', { name: 'Wyznacz współrzędne' }));
    await waitFor(() => expect(screen.getByTestId('delivery-coords')).toBeTruthy());

    fireEvent.change(screen.getByRole('textbox', { name: 'Ulica i numer' }), { target: { value: 'Krótka 2' } });
    expect(screen.queryByTestId('delivery-coords')).toBeNull();
  });

  it('flagsTheFieldsTheServerRefused', () => {
    render(
      <DeliverySection
        draft={{ ...EMPTY_DELIVERY, mode: 'OWN_FLEET' }}
        onChange={() => undefined}
        flagged={['street', 'city']}
      />,
      { wrapper }
    );
    expect(screen.getAllByText('Uzupełnij to pole')).toHaveLength(2);
  });
});

describe('SalesOrderScreen delivery', () => {
  it('hiddenWithoutTransport', async () => {
    render(<SalesOrderScreen orderId={NEW_ORDER} />, { wrapper });
    await screen.findByRole('combobox', { name: 'Klient' });
    await new Promise(r => setTimeout(r, 50));
    expect(screen.queryByRole('radio', { name: 'Dostawa własnym transportem' })).toBeNull();
  });

  it('confirmStaysDisabledWithoutCoordinates', async () => {
    enableTransport();
    render(<SalesOrderScreen orderId={NEW_ORDER} />, { wrapper });
    const confirm = () => screen.getByRole('button', { name: 'Zatwierdź' }) as HTMLButtonElement;
    expect(confirm().disabled).toBe(false);
    fireEvent.click(await screen.findByRole('radio', { name: 'Dostawa własnym transportem' }));
    expect(confirm().disabled).toBe(true);
    fireEvent.click(screen.getByRole('radio', { name: 'Odbiór własny' }));
    expect(confirm().disabled).toBe(false);
    // the counterparty is not needed here: the picker is only there to prove the form renders
    expect(screen.getByRole('combobox', { name: 'Klient' })).toBeTruthy();
    void NOWAK;
  });
});
