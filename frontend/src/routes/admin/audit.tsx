import { createFileRoute } from '@tanstack/react-router';

import { parseAuditSearch, type AuditSearch } from '@/features/platform/audit/audit-filters';
import { AuditLogScreen } from '@/features/platform/audit/AuditLogScreen';

/** SCR-725 Dziennik audytu — `/admin/audit`, roles ADM MOD (vault 82). */
export const Route = createFileRoute('/admin/audit')({
  validateSearch: (search: Record<string, unknown>): AuditSearch => parseAuditSearch(search),
  component: AuditLogPage,
  staticData: { crumb: { label: 'admin.nav.auditCrumb' } },
});

function AuditLogPage() {
  return <AuditLogScreen search={Route.useSearch()} />;
}
