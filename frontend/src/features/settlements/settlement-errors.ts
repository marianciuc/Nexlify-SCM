import type { TFunction } from 'i18next';
import { useTranslation } from 'react-i18next';

import type { OperationError } from '@/components/overlays/FormDialog';
import { apiErrorCopy } from '@/lib/api-error-copy';

/**
 * Codes of the cash desk, payment journal, rozrachunki and supplier invoice API that have copy under
 * `settlement.errors.{CODE}.title|description` (billing `SettlementErrors`, plus `INVOICE_ADVANCE_PAYMENT_INVALID` of the
 * advance invoice and `SALES_ORDER_HAS_ADVANCES` of inventory). The test parses the Java file: a new code fails it until it has copy.
 */
export const SETTLEMENT_ERROR_CODES = [
  'VALIDATION_FAILED',
  'DEPENDENCY_UNAVAILABLE',
  'NOT_FOUND',
  'IDEMPOTENCY_IN_PROGRESS',
  'IDEMPOTENCY_KEY_REUSED',
  'CASH_REGISTER_CODE_TAKEN',
  'CASH_REGISTER_CODE_IMMUTABLE',
  'CASH_REGISTER_INVALID',
  'CASH_REGISTER_OPENING_LOCKED',
  'CASH_REGISTER_ARCHIVED',
  'CASH_REGISTER_HAS_BALANCE',
  'CASH_REGISTER_PERIOD_OPEN',
  'CASH_DATE_INVALID',
  'CASH_DATE_IN_CLOSED_PERIOD',
  'CASH_INSUFFICIENT_FUNDS',
  'CASH_CANCEL_NOT_ALLOWED',
  'CASH_STORNO_NOT_ALLOWED',
  'CASH_REPORT_PERIOD_INVALID',
  'CASH_REPORT_NOT_LATEST',
  'PAYMENT_INPUT_INVALID',
  'PAYMENT_COUNTERPARTY_UNKNOWN',
  'PAYMENT_WARNINGS_NOT_ACKNOWLEDGED',
  'PAYMENT_DUPLICATE_REFERENCE',
  'PAYMENT_NOT_POSTED',
  'PAYMENT_PDF_NOT_AVAILABLE',
  'ALLOCATION_TARGET_INVALID',
  'ALLOCATION_EXCEEDS_PAYMENT',
  'ALLOCATION_EXCEEDS_OPEN',
  'ALLOCATION_ALREADY_RELEASED',
  'ALLOCATION_NOT_RELEASABLE',
  'PURCHASE_INVOICE_INVALID',
  'PURCHASE_INVOICE_DUPLICATE',
  'PURCHASE_INVOICE_HAS_ALLOCATIONS',
  'PURCHASE_INVOICE_NOT_REGISTERED',
  'SETTLEMENT_NOTHING_OVERDUE',
  'SETTLEMENT_DEMAND_TOO_LARGE',
  'INVOICE_ADVANCE_PAYMENT_INVALID',
  'SALES_ORDER_HAS_ADVANCES',
] as const;

const KNOWN = new Set<string>(SETTLEMENT_ERROR_CODES);

export interface SettlementErrorCopy {
  title: string;
  description?: string;
}

const copyOf = (t: TFunction, error: unknown) =>
  apiErrorCopy(t, error, {
    scope: 'settlement.errors',
    known: KNOWN,
    generic: {
      title: 'settlement.errors.generic.title',
      description: 'settlement.errors.generic.description',
      descriptionWithId: 'settlement.errors.generic.descriptionWithId',
    },
    fallbackCode: 'generic',
  });

/**
 * API error → copy (`settlement.errors.{CODE}`), never the code itself. An unknown code, a network error or a
 * non-API error gets the generic text, with the correlation id when the server sent one.
 */
export function settlementErrorCopy(t: TFunction, error: unknown): SettlementErrorCopy {
  const { title, description } = copyOf(t, error);
  return { title, description };
}

export interface SettlementErrorText extends OperationError {
  code: string;
  title: string;
  description: string;
}

/** Hook form for dialogs and screens (`code` is `generic` for an unknown error): the `FormDialog` `error` prop takes it as is. */
export function useSettlementError() {
  const { t } = useTranslation();
  return (error: unknown): SettlementErrorText => {
    const { code, title, description } = copyOf(t, error);
    return { code, title, description };
  };
}
