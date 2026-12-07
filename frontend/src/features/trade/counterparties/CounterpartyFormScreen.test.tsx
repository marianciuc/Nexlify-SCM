import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { resetAllFixtures } from '@/api/fixture-store';
import { counterpartyFixtures, priceListFixtures } from '@/api/trade';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';
import useAuthStore from '@/service/auth/auth-store';

import { installDomPolyfills } from '../../warehouse/__tests__/dom-polyfills';

import { CounterpartyFormScreen } from './CounterpartyFormScreen';

vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => true }));
vi.mock('@tanstack/react-router', async importOriginal => ({
  ...(await importOriginal<typeof import('@tanstack/react-router')>()),
  useNavigate: () => vi.fn(),
  Link: ({ children, to }: { children: React.ReactNode; to: string }) => <a href={to}>{children}</a>,
}));
vi.mock('@/components/navigation/BackLink', () => ({
  BackLink: ({ children }: { children: React.ReactNode }) => <a href='/back'>{children}</a>,
}));
vi.mock('@/components/navigation/crumb-label', () => ({ useCrumbLabel: () => undefined }));

function wrapper({ children }: { children: React.ReactNode }) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } });
  return <QueryClientProvider client={client}>{children}</QueryClientProvider>;
}

const signIn = (roles: string[]) =>
  useAuthStore.setState({
    isAuthenticated: true,
    userData: { id: 'u1', email: '', firstName: '', lastName: '', companyId: 'cmp-nowak', roles },
  });

beforeAll(async () => {
  await initTestI18n('pl');
  installDomPolyfills();
});
beforeEach(() => {
  resetAllFixtures();
  signIn(['COMPANY_ADMIN']);
});
afterEach(cleanup);

const nipInput = () => screen.getByRole('textbox', { name: /^NIP/ });
const nameInput = () => screen.getByRole('textbox', { name: /^Nazwa(?! skrócona)/ });
const typeNip = (nip: string) => fireEvent.change(nipInput(), { target: { value: nip } });
const lookup = () => fireEvent.click(screen.getByRole('button', { name: /Pobierz z rejestru/ }));

describe('CounterpartyFormScreen (SCR-T02)', () => {
  it('lookupButtonFillsNameAddressRegonKrs', async () => {
    render(<CounterpartyFormScreen />, { wrapper });
    typeNip('526-025-02-74');
    lookup();

    await waitFor(() => expect((nameInput() as HTMLInputElement).value).toContain('HURTOWNIA BRACIA NOWAK'));
    expect((screen.getByRole('textbox', { name: /^Miejscowość/ }) as HTMLInputElement).value).toBe('Warszawa');
    expect((screen.getByRole('textbox', { name: /^Ulica/ }) as HTMLInputElement).value).toBe('ul. Targowa 8');
    expect((screen.getByRole('textbox', { name: /^REGON/ }) as HTMLInputElement).value).toBe('012345678');
    expect((screen.getByRole('textbox', { name: /^KRS/ }) as HTMLInputElement).value).toBe('0000123456');
    // Mock mode of the registry is shown as a discreet hint, not as a warning.
    expect(screen.getByTestId('registry-mock').textContent).toBe('dane testowe');
  });

  it('unavailableRegistryShowsWarningAndKeepsManualEntry', async () => {
    render(<CounterpartyFormScreen />, { wrapper });
    typeNip('1112223332');
    lookup();

    expect(await screen.findByText('Rejestr jest niedostępny')).toBeTruthy();
    expect(screen.queryByTestId('registry-mock')).toBeNull();
    // Nothing was overwritten and the fields stay editable.
    const name = nameInput() as HTMLInputElement;
    expect(name.disabled).toBe(false);
    fireEvent.change(name, { target: { value: 'Firma wpisana ręcznie' } });
    expect(name.value).toBe('Firma wpisana ręcznie');
    expect((screen.getByRole('button', { name: /Zapisz kontrahenta/ }) as HTMLButtonElement).disabled).toBe(false);
  });

  it('an entity inactive in the registry warns but is filled and may be saved', async () => {
    render(<CounterpartyFormScreen />, { wrapper });
    typeNip('1234567854');
    lookup();

    expect(await screen.findByText('Podmiot nieaktywny w rejestrze')).toBeTruthy();
    await waitFor(() => expect((nameInput() as HTMLInputElement).value).toContain('ZEFIR'));
    expect((screen.getByRole('button', { name: /Zapisz kontrahenta/ }) as HTMLButtonElement).disabled).toBe(false);
  });

  it('invalidNipShowsFieldError', async () => {
    render(<CounterpartyFormScreen />, { wrapper });
    typeNip('5260250275');
    fireEvent.change(nameInput(), { target: { value: 'Firma z błędnym NIP' } });
    fireEvent.click(screen.getByRole('button', { name: /Zapisz kontrahenta/ }));

    expect(await screen.findByText(/Nieprawidłowy NIP/)).toBeTruthy();
  });

  it('a duplicate NIP shows the field error from the 409', async () => {
    render(<CounterpartyFormScreen />, { wrapper });
    typeNip('5260250274');
    fireEvent.change(nameInput(), { target: { value: 'Drugi Nowak' } });
    fireEvent.click(screen.getByRole('button', { name: /Zapisz kontrahenta/ }));

    expect(await screen.findByText('Kontrahent z tym NIP już istnieje.')).toBeTruthy();
  });

  it('supplierOnlyHidesDiscountField', async () => {
    render(<CounterpartyFormScreen />, { wrapper });
    expect(screen.getByRole('textbox', { name: /^Rabat stały/ })).toBeTruthy();

    fireEvent.click(screen.getByRole('checkbox', { name: 'Klient' }));
    fireEvent.click(screen.getByRole('checkbox', { name: 'Dostawca' }));

    await waitFor(() => expect(screen.queryByRole('textbox', { name: /^Rabat stały/ })).toBeNull());
    expect(screen.queryByText('Cennik')).toBeNull();
  });

  it('lookupOverwritesFieldsWithRegistryData', async () => {
    // The button is an explicit request for the registry's data: what was typed in these fields is replaced.
    render(<CounterpartyFormScreen />, { wrapper });
    fireEvent.change(nameInput(), { target: { value: 'Moja robocza nazwa' } });
    fireEvent.change(screen.getByRole('textbox', { name: /^Miejscowość/ }), { target: { value: 'Gdynia' } });
    typeNip('5260250274');
    lookup();

    await waitFor(() => expect((nameInput() as HTMLInputElement).value).toContain('HURTOWNIA BRACIA NOWAK'));
    expect((screen.getByRole('textbox', { name: /^Miejscowość/ }) as HTMLInputElement).value).toBe('Warszawa');
  });

  it('the NIP error of a lookup clears as soon as the NIP is edited', async () => {
    render(<CounterpartyFormScreen />, { wrapper });
    typeNip('5260250275');
    lookup();
    expect(await screen.findByText(/Nieprawidłowy NIP/)).toBeTruthy();
    typeNip('526025027');
    await waitFor(() => expect(screen.queryByText(/Nieprawidłowy NIP/)).toBeNull());
  });

  it('"already in directory" links to the card of the existing counterparty', async () => {
    render(<CounterpartyFormScreen />, { wrapper });
    typeNip('5260250274');
    lookup();
    const notice = await screen.findByText(/Ten kontrahent już jest w Twojej bazie/);
    const link = within(notice.closest('[role="status"]') as HTMLElement).getByRole('link', { name: 'Otwórz kartę' });
    expect(link.getAttribute('href')).toBe('/supplier/inventory/trade/counterparties/cp-nowak');
  });

  it('shows an archived price list of the counterparty by name, marked as archived, not by id', async () => {
    counterpartyFixtures.upsert({ ...counterpartyFixtures.find(c => c.id === 'cp-nowak')!, priceListId: 'pl-old' }, c => c.id);
    expect(priceListFixtures.find(l => l.id === 'pl-old')?.active).toBe(false);
    render(<CounterpartyFormScreen counterpartyId='cp-nowak' />, { wrapper });
    const select = await screen.findByRole('combobox', { name: 'Cennik' });
    await waitFor(() => expect(select.textContent).toBe('Cennik 2025 (archiwalny)'));
    expect(select.textContent).not.toContain('pl-old');
  });
});
