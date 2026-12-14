import { createFileRoute } from '@tanstack/react-router';

import { ScorecardScreen } from '@/features/supplier/score/ScorecardScreen';

/** SCR-227 Ocena sprzedawcy (SAL, OWN); S frames `?scenario=new|low|excluded`. */
export const Route = createFileRoute('/supplier/scorecard')({
  component: ScorecardScreen,
  staticData: { crumb: { label: 'supplier.sales.reports.score' } },
});
