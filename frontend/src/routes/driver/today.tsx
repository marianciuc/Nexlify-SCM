import { createFileRoute } from '@tanstack/react-router';

import { PageHeader } from '@/components/page-header';
import { useLocale } from '@/hooks/useLocale';
import type { TranslationPath } from '@/types/generated-locale';

/** SCR-501 Mój kurs dziś — stub landing; the real screen is built in phase 4. */
export const Route = createFileRoute('/driver/today')({
  component: DriverTodayPage,
  staticData: { crumb: { label: 'today' } },
});

function DriverTodayPage() {
  const { t } = useLocale();
  return <PageHeader title={t('driver.today.title' as TranslationPath, { defaultValue: 'Mój kurs dziś' })} />;
}

export default DriverTodayPage;
