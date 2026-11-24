import { Outlet, createRootRoute } from '@tanstack/react-router';
import { TanStackRouterDevtools } from '@tanstack/react-router-devtools';

import DemoRoleBar from '../components/navigation/DemoRoleBar.tsx';
import AuthProvider from '../context/AuthContext.tsx';
import { NotFoundScreen } from '../features/shell/NotFoundScreen.tsx';
import { ServiceErrorScreen } from '../features/shell/ServiceErrorScreen.tsx';

const Root = () => {
  return (
    <AuthProvider>
      <Outlet />
      <DemoRoleBar />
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
