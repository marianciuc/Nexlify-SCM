import { RouterProvider, createMemoryHistory, createRootRoute, createRoute, createRouter } from '@tanstack/react-router';
import { cleanup, render, screen, within } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, describe, expect, it } from 'vitest';

import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { SetupChecklist, firstMissingStep, type SetupStep } from './SetupChecklist';

function renderChecklist(steps: SetupStep[]) {
  const root = createRootRoute({ component: () => <SetupChecklist steps={steps} /> });
  const router = createRouter({
    routeTree: root.addChildren([createRoute({ getParentRoute: () => root, path: '/$' })]),
    history: createMemoryHistory({ initialEntries: ['/transport/planner'] }),
  });
  render(<RouterProvider router={router} />);
}

const steps = (done: boolean[]): SetupStep[] =>
  (['depot', 'vehicle', 'driver', 'selfDelivery'] as const).map((id, i) => ({ id, done: done[i]! }));

beforeAll(() => initTestI18n('pl'));
afterEach(cleanup);

describe('SetupChecklist', () => {
  it('firstMissingStepHighlighted', async () => {
    renderChecklist(steps([true, false, false, false]));
    const list = await screen.findByTestId('setup-checklist');
    const current = list.querySelectorAll('[aria-current="step"]');
    expect(current).toHaveLength(1);
    expect(current[0]!.getAttribute('data-step')).toBe('vehicle');
    // the highlighted step carries its action, into the partner workspace
    const link = within(current[0] as HTMLElement).getByRole('link', { name: 'Dodaj pojazd' });
    expect(link.getAttribute('href')).toBe('/transport/fleet?dialog=DLG-406');
    // the later missing steps stay quiet: no second action
    expect(within(list).getAllByRole('link')).toHaveLength(1);
  });

  it('startsWithTheDepotWhenNothingExists', async () => {
    renderChecklist(steps([false, false, false, false]));
    const list = await screen.findByTestId('setup-checklist');
    expect(list.querySelector('[aria-current="step"]')!.getAttribute('data-step')).toBe('depot');
    expect(within(list).getByRole('link', { name: 'Dodaj depo' }).getAttribute('href')).toBe('/transport/depots?dialog=DLG-409');
  });

  it('firstMissingStepOrNull', () => {
    expect(firstMissingStep(steps([true, true, false, false]))).toBe('driver');
    expect(firstMissingStep(steps([true, true, true, true]))).toBeNull();
  });
});
