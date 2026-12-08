import { isRedirect } from '@tanstack/react-router';
import { describe, expect, it } from 'vitest';

import { Route } from '@/routes/supplier/inventory.forecast';
import { ANALYSIS_ROUTES } from '@/workspaces/analysis-menu';


describe('SCR-225 redirect', () => {
  it('oldForecastRouteRedirectsToTheReplenishmentScreen', () => {
    let thrown: unknown;
    try {
      (Route.options.beforeLoad as (ctx: never) => void)({} as never);
    } catch (e) {
      thrown = e;
    }
    expect(isRedirect(thrown)).toBe(true);
    expect((thrown as { options: { to: string; replace?: boolean } }).options).toMatchObject({ to: ANALYSIS_ROUTES.replenishment, replace: true });
  });
});
