import { Ban, CircleAlert, Lock, Pencil } from 'lucide-react';
import { useTranslation } from 'react-i18next';

import { isApiError } from '@/api/http';
import { apiErrorParams } from '@/api/warehouse';
import type { StockDocFormType, StockDocStatus, StockDocument } from '@/api/warehouse/documents';
import type { DocumentType } from '@/components/money/DocumentNumber';
import { StatusChip, type StatusChipSize } from '@/components/status/StatusChip';
import { Alert, AlertDescription, AlertTitle } from '@/components/ui/alert';
import { intlLocale } from '@/lib/format';

export const DOCUMENTS_PATH = '/supplier/inventory/documents';
export const NEW_DOCUMENT_PATH = '/supplier/inventory/documents/new';
export const documentHref = (id: string) => `${DOCUMENTS_PATH}/${encodeURIComponent(id)}`;
export const batchHref = (batchNo: string) =>
  `/supplier/inventory/batches/${encodeURIComponent(batchNo)}`;

/** Where a row / related document opens: drafts continue in their form, the rest in SCR-310. */
export function documentTarget(doc: Pick<StockDocument, 'id' | 'type' | 'status'>) {
  const formType = (['PZ', 'RW', 'PW', 'MM', 'PZK'] as string[]).includes(doc.type)
    ? (doc.type as StockDocFormType)
    : null;
  return doc.status === 'DRAFT' && formType
    ? ({ to: NEW_DOCUMENT_PATH, search: { type: formType, draft: doc.id } } as const)
    : ({ to: '/supplier/inventory/documents/$docId', params: { docId: doc.id } } as const);
}

/** Figma StatusChip of a stock document: Szkic (pencil) / Zatwierdzony (lock) / Anulowany (storno). */
export function DocStatusChip({ status, size = 'sm' }: { status: StockDocStatus; size?: StatusChipSize }) {
  const { t } = useTranslation();
  const label = t(`warehouse.stockDocs.status.${status}`);
  if (status === 'POSTED') return <StatusChip tone='success' icon={Lock} label={label} size={size} />;
  if (status === 'CANCELLED') return <StatusChip tone='danger' icon={Ban} label={label} size={size} />;
  return <StatusChip tone='neutral' icon={Pencil} label={label} size={size} />;
}

/** `MM−` for the issuing side of a transfer (Figma SCR-306 „Typ”). */
export const typeLabel = (doc: Pick<StockDocument, 'type' | 'targetWarehouseCode'>) =>
  doc.type === 'MM' && doc.targetWarehouseCode ? 'MM−' : doc.type;

export const asDocumentType = (type: string): DocumentType => type as DocumentType;

/** `2026-11` → `listopad 2026`. */
export function formatMonth(yearMonth: string): string {
  return new Intl.DateTimeFormat(intlLocale(), { month: 'long', year: 'numeric', timeZone: 'UTC' }).format(
    new Date(`${yearMonth}-01T00:00:00Z`)
  );
}

const KNOWN = ['DOCUMENT_INVALID', 'COSTING_PERIOD_CLOSED', 'DOCUMENT_ALREADY_POSTED', 'BATCH_ALREADY_CONSUMED'];

export interface DocumentErrorText {
  code: string;
  title: string;
  description: string;
  /** 1-based row of the document the error points at. */
  row?: number;
}

/** API error → banner copy of the SCR-307 / SCR-308 X frames (falls back to the generic 5xx text). */
export function useDocumentError() {
  const { t } = useTranslation();
  return (error: unknown): DocumentErrorText | null => {
    if (!error) return null;
    if (!isApiError(error) || !KNOWN.includes(error.code)) {
      return {
        code: 'generic',
        title: t('warehouse.errors.generic.title'),
        description: t('warehouse.errors.generic.description'),
      };
    }
    const params = apiErrorParams(error);
    const row = params.row ? Number(params.row) : undefined;
    const month = params.period ? formatMonth(params.period) : '';
    const period = month.charAt(0).toUpperCase() + month.slice(1);
    const reason = params.reason ?? 'default';
    return {
      code: error.code,
      row,
      title: t(`warehouse.stockDocs.errors.${error.code}.title`),
      description:
        error.code === 'DOCUMENT_INVALID'
          ? t(`warehouse.stockDocs.errors.DOCUMENT_INVALID.${row ? 'row' : 'plain'}.${reason}`, { row })
          : t(`warehouse.stockDocs.errors.${error.code}.description`, { period, batch: params.batch ?? '' }),
    };
  };
}

/** Full-width danger banner under the page header (X states of 82). */
export function DocumentErrorBanner({ error }: { error: DocumentErrorText | null }) {
  if (!error) return null;
  return (
    <Alert tone='danger' layout='banner' data-error-code={error.code}>
      <CircleAlert aria-hidden />
      <AlertTitle>{error.title}</AlertTitle>
      <AlertDescription>{error.description}</AlertDescription>
    </Alert>
  );
}
