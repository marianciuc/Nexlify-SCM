import { createFileRoute } from '@tanstack/react-router';

import { PageHeader } from '@/components/page-header';
import { useLocale } from '@/hooks/useLocale';
import type { TranslationPath } from '@/types/generated-locale';

/** SCR-801 Pierwsze kroki — stub landing; the real screen is built in phase 4. */
export const Route = createFileRoute('/company/onboarding')({
  component: CompanyOnboardingPage,
  staticData: { crumb: { label: 'onboarding' } },
});

function CompanyOnboardingPage() {
  const { t } = useLocale();
  return <PageHeader title={t('company.onboarding.title' as TranslationPath, { defaultValue: 'Pierwsze kroki' })} />;
}

export default CompanyOnboardingPage;
