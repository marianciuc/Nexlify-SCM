import { createFileRoute, useRouterState } from '@tanstack/react-router';

import { WorkspaceLayout } from '@/components/navigation/WorkspaceLayout';
import { canAccessWorkspace, resolveWorkspace, useAccessSubject } from '@/lib/access';
import { requireWorkspaceAccess } from '@/lib/workspace-routing';

/**
 * `/supplier` hosts two workspaces (82 §2.3–2.4): Sprzedaż and Magazyn
 * (`/supplier/inventory|loading`, `/supplier/orders?view=fulfillment`). The guard checks the concrete screen.
 */
export const Route = createFileRoute('/supplier')({
  beforeLoad: ({ location }) =>
    requireWorkspaceAccess(resolveWorkspace(location.pathname, location.search) ?? 'supplier', location),
  component: SupplierRouteLayout,
  staticData: { crumb: { label: 'supplier' } },
});

function SupplierRouteLayout() {
  const location = useRouterState({ select: (state) => state.location });
  const subject = useAccessSubject();
  const owner = resolveWorkspace(location.pathname, location.search as Record<string, unknown>) ?? 'supplier';
  const other = owner === 'warehouse' ? 'supplier' : 'warehouse';
  // A seller opening a shared warehouse screen (e.g. stock) keeps the Sprzedaż sidebar, and vice versa.
  const workspace = canAccessWorkspace(subject, owner) || !canAccessWorkspace(subject, other) ? owner : other;

  return (
    <WorkspaceLayout
      workspace={workspace}
      bannerAriaLabel={workspace === 'warehouse' ? 'Panel magazynu (Magazyn)' : 'Panel sprzedaży (Sprzedaż)'}
    />
  );
}

export default SupplierRouteLayout;
