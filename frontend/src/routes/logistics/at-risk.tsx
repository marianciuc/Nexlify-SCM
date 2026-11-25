import { createFileRoute } from '@tanstack/react-router';

import { AtRiskScreen } from '@/features/logistics/risk/AtRiskScreen';

/** SCR-415 Przesyłki zagrożone (+ DLG-410 via ?dialog=DLG-410). */
export const Route = createFileRoute('/logistics/at-risk')({
  component: AtRiskScreen,
  staticData: { crumb: { label: 'logistics.atRisk.title' } },
});
