import { createFileRoute, Outlet } from '@tanstack/react-router';

/** Dokumenty magazynowe section (SCR-306 list, SCR-307…309 forms, SCR-310 detail). */
export const Route = createFileRoute('/supplier/inventory/documents')({
  component: Outlet,
  staticData: { crumb: { label: 'warehouse.stockDocs.crumbs.list' } },
});
