import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, beforeAll, describe, expect, it } from 'vitest';

import { usePlanUpgradeStore } from '@/components/domain/plan/plan-upgrade-store';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { ProLock } from './ProLock';
import { Undefined } from './Undefined';

beforeAll(() => initTestI18n('pl'));
afterEach(() => {
  cleanup();
  usePlanUpgradeStore.getState().close();
});

describe('ProLock', () => {
  it('sayWhichPlanAndOpenTheUpgradeDialog', () => {
    render(<ProLock />);
    expect(screen.getByText('Prognoza i dozamawianie są dostępne w planie Magazyn Pro')).toBeTruthy();
    fireEvent.click(screen.getByRole('button', { name: 'Zobacz plan' }));
    const error = usePlanUpgradeStore.getState().error;
    expect(error).toMatchObject({ status: 402, code: 'FEATURE_NOT_IN_PLAN' });
    expect(error?.extra.feature).toBe('FORECAST');
  });

  it('aGivenTitleReplacesTheDefault', () => {
    render(<ProLock title='Historia przeliczeń' />);
    expect(screen.getByText('Historia przeliczeń')).toBeTruthy();
  });
});

describe('Undefined', () => {
  it('dashWithTheReasonAsHint', () => {
    render(<Undefined reason='NO_HISTORY' />);
    const dash = screen.getByText('—');
    expect(dash.getAttribute('title')).toBe('Za mało historii sprzedaży (poniżej 8 tygodni)');
  });

  it('unknownReasonGetsTheGenericHintNeverTheCode', () => {
    render(<Undefined reason='SOMETHING_NEW' />);
    const dash = screen.getByText('—');
    expect(dash.getAttribute('title')).toBe('Wartość nieokreślona');
  });
});
