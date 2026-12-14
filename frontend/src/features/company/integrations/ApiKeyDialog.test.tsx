import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, beforeAll, describe, expect, it, vi } from 'vitest';

import type { CreatedConnection } from '@/api/company';
import { usePlanUpgradeStore } from '@/components/domain/plan/plan-upgrade-store';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { ApiKeyDialog } from './ApiKeyDialog';
import { ApiPlanNotice } from './ApiPlanNotice';

beforeAll(() => initTestI18n('pl'));
afterEach(() => {
  cleanup();
  usePlanUpgradeStore.getState().close();
});

const created: CreatedConnection = {
  secret: 'nx_live_ABCDEFGHJKLMNPQRSTUVWXYZabcdefgh',
  connection: {
    id: 'con-1',
    name: 'ERP Optima',
    type: 'CSV_API',
    scopes: ['OFFERS'],
    keyMask: 'nx_live_…efgh',
    lastUsedAt: null,
    status: 'ACTIVE',
    createdAt: '2026-12-14T10:00:00Z',
    createdBy: 'Anna',
    rateLimitPerMinute: 600,
    rotatedAt: null,
  },
};

function renderWithClient(ui: React.ReactElement) {
  return render(<QueryClientProvider client={new QueryClient()}>{ui}</QueryClientProvider>);
}

describe('ApiKeyDialog', () => {
  it('showsTheSecretOnceWithAnExampleCallAndOnlyWayOutIsConfirm', () => {
    const onConfirm = vi.fn();
    renderWithClient(<ApiKeyDialog created={created} onConfirm={onConfirm} />);
    expect(screen.getByTestId('api-key-secret').textContent).toContain(created.secret);
    expect(screen.getByText('Zapisz klucz teraz')).toBeTruthy();
    expect(document.body.textContent).toContain(`Authorization: ApiKey ${created.secret}`);
    fireEvent.click(screen.getByTestId('api-key-confirm'));
    expect(onConfirm).toHaveBeenCalledOnce();
  });

  it('rendersNothingWithoutAFreshSecret', () => {
    renderWithClient(<ApiKeyDialog created={null} onConfirm={() => undefined} />);
    expect(screen.queryByTestId('api-key-secret')).toBeNull();
  });
});

describe('ApiPlanNotice', () => {
  it('sendsTheOwnerToTheUpgradeDialogForTheApiFeature', () => {
    render(<ApiPlanNotice />);
    expect(screen.getByText('Dostęp przez API jest w planie Magazyn Pro')).toBeTruthy();
    fireEvent.click(screen.getByRole('button', { name: 'Zobacz plan' }));
    const error = usePlanUpgradeStore.getState().error;
    expect(error).toMatchObject({ status: 402, code: 'FEATURE_NOT_IN_PLAN' });
    expect(error?.extra.feature).toBe('API');
  });
});
