import { Outlet, createRootRoute } from '@tanstack/react-router';
import { TanStackRouterDevtools } from '@tanstack/react-router-devtools';
import * as React from 'react';

import { PlanUpgradeDialog } from '../components/domain/plan/PlanUpgradeDialog.tsx';
import AuthProvider from '../context/AuthContext.tsx';
import { NotFoundScreen } from '../features/shell/NotFoundScreen.tsx';
import { ServiceErrorScreen } from '../features/shell/ServiceErrorScreen.tsx';

// Dev builds only: the demo persona bar (and the seeded demo password it uses) is not part of production bundles.
const DemoRoleBar = import.meta.env.DEV ? React.lazy(() => import('../components/navigation/DemoRoleBar.tsx')) : null;

const Root = () => {
  return (
    <AuthProvider>
      <Outlet />
      <PlanUpgradeDialog />
      {DemoRoleBar ? (
        <React.Suspense fallback={null}>
          <DemoRoleBar />
        </React.Suspense>
      ) : null}
      {import.meta.env.DEV && <TanStackRouterDevtools />}
    </AuthProvider>
  );
};

export const Route = createRootRoute({
  component: Root,
  // SCR-011 Nie znaleziono / SCR-012 Usługa niedostępna (rendered inside the shell for signed-in users).
  notFoundComponent: NotFoundScreen,
  errorComponent: ServiceErrorScreen,
});
