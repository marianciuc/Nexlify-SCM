import { createFileRoute } from '@tanstack/react-router';

import { TradeReportsScreen } from '@/features/trade/reports/TradeReportsScreen';

/** SCR-T10 Raporty sprzedaży i zakupów. */
export const Route = createFileRoute('/supplier/inventory/trade/reports')({
  component: TradeReportsScreen,
  staticData: { crumb: { label: 'trade.reports.crumb' } },
});
