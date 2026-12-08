import { useTranslation } from 'react-i18next';

import { PageHeader } from '@/components/layout/PageHeader';

/**
 * Stand-in of the analysis screens (SCR-A01 … A04) until each one is built: the route and its title exist, so the
 * menu, the redirect of the old forecast address and the access table already lead somewhere.
 */
export function AnalysisPendingScreen({ screen }: { screen: 'replenishment' | 'product' | 'stockHealth' | 'prices' }) {
  const { t } = useTranslation();
  return <PageHeader type='list' title={t(`analysis.screens.${screen}.title`)} subtitle={t(`analysis.screens.${screen}.subtitle`)} />;
}
