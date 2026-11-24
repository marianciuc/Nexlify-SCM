import { createFileRoute } from '@tanstack/react-router';

import { LoadingBoardScreen } from '@/features/warehouse/loading/LoadingBoardScreen';

/** SCR-318 Załadunki (+ DLG-315 via `?dialog=DLG-315`). */
export const Route = createFileRoute('/supplier/loading/')({
  component: LoadingBoardScreen,
});
