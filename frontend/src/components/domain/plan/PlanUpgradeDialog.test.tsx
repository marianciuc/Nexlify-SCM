import { act, cleanup, render, screen } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, describe, expect, it, vi } from 'vitest';

import { ApiError } from '@/api/http';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';
import useAuthStore from '@/service/auth/auth-store';

import { openPlanUpgradeOnError, usePlanUpgradeStore } from './plan-upgrade-store';
import { PlanUpgradeDialog } from './PlanUpgradeDialog';

vi.mock('@tanstack/react-router', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@tanstack/react-router')>()),
  Link: ({ children, to }: { children: React.ReactNode; to: string }) => <a href={to}>{children}</a>,
}));

const limitError = () =>
  new ApiError({ status: 402, code: 'PLAN_LIMIT_EXCEEDED', detail: 'x', extra: { limit: 'WAREHOUSES', max: 1, current: 1 } });
const signIn = (roles: string[]) =>
  useAuthStore.setState({ isAuthenticated: true, userData: { id: 'u', email: '', firstName: '', lastName: '', roles } });

beforeAll(() => initTestI18n('pl'));
afterEach(() => {
  cleanup();
  usePlanUpgradeStore.getState().close();
});

describe('PlanUpgradeDialog', () => {
  it('opens on 402 PLAN_LIMIT_EXCEEDED with the max and offers the plan screen to the owner', () => {
    signIn(['COMPANY_ADMIN']);
    render(<PlanUpgradeDialog />);
    act(() => openPlanUpgradeOnError(limitError()));
    expect(screen.getByText('Ta funkcja wymaga wyższego planu')).toBeTruthy();
    expect(screen.getByText(/limit planu: 1 \(magazyny\)/)).toBeTruthy();
    expect(screen.getByRole('link', { name: 'Zmień plan' }).getAttribute('href')).toBe('/company/subscription');
  });

  it('tells a non-owner to ask the administrator', () => {
    signIn(['SALES_MANAGER']);
    render(<PlanUpgradeDialog />);
    act(() => openPlanUpgradeOnError(limitError()));
    expect(screen.getByText('Poproś administratora firmy o zmianę planu')).toBeTruthy();
    expect(screen.queryByRole('link', { name: 'Zmień plan' })).toBeNull();
  });

  it('offers to switch the Transport module on after 402 MODULE_NOT_ENABLED', () => {
    signIn(['COMPANY_ADMIN']);
    render(<PlanUpgradeDialog />);
    act(() =>
      openPlanUpgradeOnError(new ApiError({ status: 402, code: 'MODULE_NOT_ENABLED', detail: 'x', extra: { module: 'TRANSPORT' } }))
    );
    expect(screen.getByText('Ten moduł nie jest włączony')).toBeTruthy();
    expect(screen.getByText('Moduł „Transport” nie jest włączony w Twojej firmie.')).toBeTruthy();
    expect(screen.getByRole('link', { name: 'Włącz moduł Transport' }).getAttribute('href')).toBe('/company/subscription');
  });

  it('ignores other errors', () => {
    signIn(['COMPANY_ADMIN']);
    render(<PlanUpgradeDialog />);
    act(() => openPlanUpgradeOnError(new ApiError({ status: 409, code: 'PLAN_DOWNGRADE_BLOCKED', detail: '' })));
    expect(screen.queryByText('Ta funkcja wymaga wyższego planu')).toBeNull();
  });
});
