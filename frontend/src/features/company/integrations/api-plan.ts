import { ApiError } from '@/api/http';
import { usePlanUpgradeStore } from '@/components/domain/plan/plan-upgrade-store';

/** The plan feature API keys need (Magazyn Pro, WS-0 / WS-0b). */
export const API_FEATURE = 'API';

/** Opens the same upgrade dialog a 402 `FEATURE_NOT_IN_PLAN` of the backend would: no request is sent to learn it. */
export function openApiUpgrade(): void {
  usePlanUpgradeStore
    .getState()
    .open(new ApiError({ status: 402, code: 'FEATURE_NOT_IN_PLAN', detail: 'Feature not in plan', extra: { feature: API_FEATURE } }));
}
