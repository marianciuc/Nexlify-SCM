import type { TFunction } from 'i18next';
import { useTranslation } from 'react-i18next';

import { ksefInFlight } from '@/api/billing/direct-invoices';
import type { DirectInvoiceKind, FaKind, KsefStatus } from '@/api/billing/direct-invoices-types';
import type { StatusTone } from '@/components/status/status-meta';
import { apiErrorCopy, type ApiErrorCopy } from '@/lib/api-error-copy';

/** Tone of the KSeF badge: waiting = info, on its way = progress, done = success, refused = danger. */
export const KSEF_TONE: Record<KsefStatus, StatusTone> = {
  NOT_APPLICABLE: 'muted',
  PENDING: 'info',
  SENT: 'progress',
  ACCEPTED: 'success',
  REJECTED: 'danger',
};

export const invoiceKindLabel = (t: TFunction, kind: DirectInvoiceKind | string) => t(`trade.invoices.kind.${kind}`, { defaultValue: kind });

/** The more precise FA(3) kind when the server sent one (settlement, correction of an advance, ...). */
export const invoiceTypeLabel = (t: TFunction, kind: DirectInvoiceKind | string, faKind?: FaKind | string | null) =>
  faKind && kind !== 'PROFORMA' ? t(`trade.invoices.faKind.${faKind}`, { defaultValue: invoiceKindLabel(t, kind) }) : invoiceKindLabel(t, kind);

export const paymentMethodLabel = (t: TFunction, method: string) => t(`trade.invoices.paymentMethod.${method}`, { defaultValue: method });

/** The invoices of an order are polled while any of them is on its way to KSeF. */
export const anyInFlight = (invoices: Array<{ ksefStatus: string | null }>) => invoices.some(i => ksefInFlight(i.ksefStatus));

/**
 * Readable Polish text of a KSeF failure code (`KSEF_UNREACHABLE`, `KSEF_UNAUTHORIZED`, ...). An unknown code falls
 * back to the text KSeF / the server sent, then to the generic sentence — never to the raw code alone.
 */
export function ksefProblemText(t: TFunction, code: string | null | undefined, serverText?: string | null): string {
  if (code) {
    const key = `trade.invoices.ksefCodes.${code}`;
    const known = t(key, { defaultValue: '' });
    if (known) return known;
  }
  return serverText?.trim() || t('trade.invoices.ksefProblem.generic');
}

/** API error → `trade.invoices.errors.{CODE}` copy (invoice, KSeF and settings codes); unknown codes get the generic text. */
export function useInvoiceError() {
  const { t } = useTranslation();
  return (error: unknown): ApiErrorCopy =>
    apiErrorCopy(t, error, {
      scope: 'trade.invoices.errors',
      generic: {
        title: 'trade.invoices.errors.generic.title',
        description: 'trade.invoices.errors.generic.description',
        descriptionWithId: 'trade.invoices.errors.generic.descriptionWithId',
      },
      fallbackCode: 'generic',
    });
}
