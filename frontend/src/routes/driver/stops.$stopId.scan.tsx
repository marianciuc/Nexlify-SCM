import { createFileRoute } from '@tanstack/react-router';

import { ScanScreen } from '@/features/driver/scan/ScanScreen';

/** SCR-503 Skaner HU. */
export const Route = createFileRoute('/driver/stops/$stopId/scan')({
  component: DriverScanPage,
  staticData: { crumb: { label: 'scan' } },
});

function DriverScanPage() {
  const { stopId } = Route.useParams();
  return <ScanScreen stopId={stopId} />;
}

export default DriverScanPage;
