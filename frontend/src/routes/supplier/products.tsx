import { createFileRoute, Outlet } from '@tanstack/react-router';

/** Legacy `/supplier/products/*` URLs — every child redirects to the Figma screens (SCR-202, SCR-206). */
export const Route = createFileRoute('/supplier/products')({
  component: Outlet,
});
