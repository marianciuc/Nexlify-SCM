import { createFileRoute } from '@tanstack/react-router';

import { PageHeader } from '@/components/page-header';
import { useLocale } from '@/hooks/useLocale';
import type { TranslationPath } from '@/types/generated-locale';

/** SCR-700 Pulpit platformy — stub landing; the real screen is built in phase 4. */
export const Route = createFileRoute('/admin/')({
  component: PlatformDashboardPage,
  staticData: { crumb: { label: 'dashboard' } },
});

function PlatformDashboardPage() {
  const { t } = useLocale();
  return <PageHeader title={t('admin.dashboard.title' as TranslationPath, { defaultValue: 'Pulpit platformy' })} />;
}

export default PlatformDashboardPage;
