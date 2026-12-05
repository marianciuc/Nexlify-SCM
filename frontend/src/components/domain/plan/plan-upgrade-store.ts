import { create } from 'zustand';

import { isApiError, type ApiError } from '@/api/http';

/** 402 codes that mean "the plan (or a module) does not allow this" — answered by the upgrade dialog. */
export const PLAN_RESTRICTION_CODES = ['PLAN_LIMIT_EXCEEDED', 'FEATURE_NOT_IN_PLAN', 'MODULE_NOT_ENABLED'] as const;

export function isPlanRestriction(error: unknown): error is ApiError {
  return (
    isApiError(error) &&
    error.status === 402 &&
    (PLAN_RESTRICTION_CODES as readonly string[]).includes(error.code)
  );
}

interface PlanUpgradeState {
  error: ApiError | null;
  open: (error: ApiError) => void;
  close: () => void;
}

export const usePlanUpgradeStore = create<PlanUpgradeState>((set) => ({
  error: null,
  open: (error) => set({ error }),
  close: () => set({ error: null }),
}));

/** Global QueryClient hook: opens the dialog for plan restrictions, ignores every other error. */
export function openPlanUpgradeOnError(error: unknown): void {
  if (isPlanRestriction(error)) usePlanUpgradeStore.getState().open(error);
}
