import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { cashRegisterFixtures, cashReportFixtures, paymentFixtures } from '@/api/billing/settlements-fixtures';
import { resetAllFixtures } from '@/api/fixture-store';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { signIn } from '../../trade/orders/order-test-utils';
import { installDomPolyfills } from '../../warehouse/__tests__/dom-polyfills';

import { CashRegisterScreen } from './CashRegisterScreen';

vi.setConfig({ testTimeout: 20_000 });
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
vi.mock('@/components/forms/DatePicker', () => ({
  DatePicker: ({ 'aria-label': label }: { 'aria-label'?: string }) => <input type='date' aria-label={label} readOnly />,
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

const text = () => document.body.textContent?.replace(/\s/g, '') ?? '';
const k1 = () => cashRegisterFixtures.find(r => r.id === 'reg-k1')!;
const patchK1 = (patch: Partial<ReturnType<typeof k1>>) => cashRegisterFixtures.upsert({ ...k1(), ...patch }, r => r.id);
const show = async () => {
  render(<CashRegisterScreen registerId='reg-k1' />, { wrapper });
  await screen.findByText('Kasa główna');
};
const openTab = (name: string) => fireEvent.mouseDown(screen.getByRole('tab', { name }), { button: 0 });

describe('CashRegisterScreen (SCR-F02)', () => {
  it('headerShowsBalanceAndOpenFrom', async () => {
    await show();
    expect(text()).toContain('2650,00');
    expect(text()).toContain('03.12.2026');
  });

  it('kpKwButtonsNeedOperateAndActiveRegister', async () => {
    await show();
    expect(screen.getByRole('button', { name: 'KP' })).toBeTruthy();
    expect(screen.getByRole('button', { name: 'KW' })).toBeTruthy();
    cleanup();
    // the server's flag wins: the register says this user cannot operate it
    patchK1({ actions: { ...k1().actions, canOperate: false } });
    await show();
    expect(screen.queryByRole('button', { name: 'KP' })).toBeNull();
    expect(screen.queryByRole('button', { name: 'KW' })).toBeNull();
    cleanup();
    patchK1({ actions: { ...k1().actions, canOperate: true } });
    signIn(['PURCHASER']);
    await show();
    expect(screen.queryByRole('button', { name: 'KP' })).toBeNull();
  });

  it('closeReportOnlyForManage', async () => {
    patchK1({ actions: { ...k1().actions, canCloseReport: true } });
    await show();
    expect(screen.getByRole('button', { name: 'Zamknij raport' })).toBeTruthy();
    cleanup();
    signIn(['WAREHOUSE_SUPERVISOR']);
    await show();
    expect(screen.getByRole('button', { name: 'KP' })).toBeTruthy();
    expect(screen.queryByRole('button', { name: 'Zamknij raport' })).toBeNull();
  });

  it('archivedRegisterHasNoButtons', async () => {
    patchK1({ status: 'ARCHIVED', actions: { canOperate: true, canEdit: true, canArchive: true, canCloseReport: true } });
    await show();
    expect(screen.getByText('Zarchiwizowana')).toBeTruthy();
    for (const name of ['KP', 'KW', 'Zamknij raport', 'Edytuj', 'Archiwizuj']) expect(screen.queryByRole('button', { name })).toBeNull();
  });

  it('documentsShowCancelledAndWarnings', async () => {
    const kp = paymentFixtures.find(p => p.id === 'pay-kp-1')!;
    paymentFixtures.upsert({ ...kp, id: 'pay-kp-x', number: 'KP/K1/2026/0007', status: 'CANCELLED', date: '2026-12-04', warnings: [] }, p => p.id);
    paymentFixtures.upsert({ ...kp, id: 'pay-kp-y', number: 'KP/K1/2026/0008', amount: '20000.00', date: '2026-12-05', warnings: ['CASH_LIMIT'] }, p => p.id);
    await show();
    const cancelled = await screen.findByTestId('doc-pay-kp-x');
    expect(cancelled.textContent).toContain('Anulowana');
    expect(cancelled.querySelector('a')?.getAttribute('href')).toBe('/supplier/inventory/finance/payments/pay-kp-x');
    const warned = screen.getByTestId('doc-pay-kp-y');
    expect(warned.textContent).toContain('Limit gotówki');
    expect(screen.getByTestId('doc-pay-kw-1').textContent).toContain('KW/K1/2026/0001');
    expect(text()).not.toMatch(/CASH_LIMIT/);
  });

  it('reportsTabReopenOnlyOwnerOnLatest', async () => {
    const rk1 = cashReportFixtures.find(r => r.id === 'rk-1')!;
    // an older report that the server would not offer to reopen, but a stale flag must not show the button either
    cashReportFixtures.upsert({ ...rk1, id: 'rk-0', number: 'RK/K1/2026/000', periodFrom: '2026-11-01', periodTo: '2026-11-30', actions: { canReopen: true } }, r => r.id);
    await show();
    openTab('Raporty kasowe');
    expect(await screen.findByText('RK/K1/2026/001')).toBeTruthy();
    expect(screen.getByText('RK/K1/2026/000')).toBeTruthy();
    expect(screen.getAllByRole('button', { name: 'Otwórz ponownie' })).toHaveLength(1);
    expect(screen.getByTestId('report-rk-1').textContent).toContain('Otwórz ponownie');
    expect(screen.getAllByRole('button', { name: 'PDF' }).length).toBe(2);
    cleanup();
    signIn(['COMPANY_FINANCE']);
    await show();
    openTab('Raporty kasowe');
    await screen.findByText('RK/K1/2026/001');
    expect(screen.queryByRole('button', { name: 'Otwórz ponownie' })).toBeNull();
  });
});
