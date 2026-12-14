import { createFileRoute, redirect } from '@tanstack/react-router';

/**
 * Superseded by SCR-722 Firma — szczegóły (`/admin/companies/$companyId`, vault 82). Company ids (`cmp-…`) map 1:1;
 * old tenant ids fall back to the SCR-721 list.
 */
export const Route = createFileRoute('/admin/users/$tenantId')({
  beforeLoad: ({ params }) => {
    if (params.tenantId.startsWith('cmp-')) {
      throw redirect({ to: '/admin/companies/$companyId', params: { companyId: params.tenantId }, replace: true });
    }
    throw redirect({ to: '/admin/companies', search: {}, replace: true });
  },
});
