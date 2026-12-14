import {
  Outlet,
  RouterProvider,
  createMemoryHistory,
  createRootRoute,
  createRoute,
  createRouter,
} from '@tanstack/react-router';
import { act, cleanup, render, screen } from '@testing-library/react';
import { afterEach, beforeAll, describe, expect, it } from 'vitest';

import { initTestI18n } from '@/components/data/test-i18n';

import { useCrumbLabel, useCrumbLabelStore } from './crumb-label';
import { ShellBreadcrumbs } from './ShellBreadcrumbs';

beforeAll(async () => {
  await initTestI18n('pl');
});
afterEach(() => {
  cleanup();
  useCrumbLabelStore.setState({ labels: {} });
});

function OfferScreen() {
  const label = new URLSearchParams(window.location.search).get('label') ?? undefined;
  useCrumbLabel(label);
  return <p>offer screen</p>;
}

function setup(path: string) {
  const root = createRootRoute({
    component: () => (
      <>
        <ShellBreadcrumbs workspace='supplier' />
        <Outlet />
      </>
    ),
  });
  const offer = createRoute({
    getParentRoute: () => root,
    path: '/supplier/offers/$offerId',
    component: OfferScreen,
  });
  const other = createRoute({
    getParentRoute: () => root,
    path: '/supplier/other',
    component: () => <p>other</p>,
  });
  const router = createRouter({
    routeTree: root.addChildren([offer, other]),
    history: createMemoryHistory({ initialEntries: [path] }),
  });
  window.history.replaceState(null, '', path);
  render(<RouterProvider router={router} />);
  return router;
}

/** The current (last) crumb. */
const current = () =>
  [...document.querySelectorAll('[data-slot="breadcrumb-item"]')].at(-1)?.textContent;

describe('useCrumbLabel', () => {
  it('shows the label registered by the screen for its record crumb', async () => {
    setup('/supplier/offers/off-fs-23-500?label=Folia%20stretch%2023%20%C2%B5m');
    await screen.findByText('offer screen');
    expect(current()).toBe('Folia stretch 23 µm');
    expect(useCrumbLabelStore.getState().labels).toEqual({
      '/supplier/offers/off-fs-23-500': 'Folia stretch 23 µm',
    });
  });

  it('falls back to the decoded URL param when no label is set', async () => {
    setup('/supplier/offers/ZAM%2F2026%2F11%2F0142');
    await screen.findByText('offer screen');
    expect(current()).toBe('ZAM/2026/11/0142');
    expect(useCrumbLabelStore.getState().labels).toEqual({});
  });

  it('clears the label when the screen unmounts', async () => {
    const router = setup('/supplier/offers/off-fs-23-500?label=Folia');
    await screen.findByText('offer screen');
    expect(current()).toBe('Folia');
    act(() => router.history.push('/supplier/other'));
    await screen.findByText('other');
    expect(useCrumbLabelStore.getState().labels).toEqual({});
  });
});
