import { useTranslation } from 'react-i18next';

import { isApiError } from '@/api/http';
import { apiErrorParams } from '@/api/warehouse';
import type { StockDocFormType, StockDocument } from '@/api/warehouse/documents';
import { isPlanRestriction } from '@/components/domain/plan/plan-upgrade-store';
import type { DocumentType } from '@/components/money/DocumentNumber';
import { useCan } from '@/lib/access';
import { formatMonth } from '@/lib/format';

/** Types the server lets only supervisors / finance write (`StockDocumentService.APPROVE_TYPES`); the rest need an operator or supervisor. */
export const APPROVE_DOC_TYPES: readonly string[] = ['PZK', 'RW', 'PW'];

/**
 * Which document types the signed-in role may save or post (mirrors `Roles.STOCK_DOC_WRITE` / `STOCK_DOC_APPROVE`
 * and `StockDocumentService.requireRole`). COMPANY_ADMIN may read documents but write none.
 */
export function useDocTypeAccess(): (type: string) => boolean {
  const manage = useCan('warehouseDocs.manage');
  const approve = useCan('warehouseDocs.approve');
  return type => (APPROVE_DOC_TYPES.includes(type) ? approve : manage);
}

export const DOCUMENTS_PATH = '/supplier/inventory/documents';
export const NEW_DOCUMENT_PATH = '/supplier/inventory/documents/new';
export const documentHref = (id: string) => `${DOCUMENTS_PATH}/${encodeURIComponent(id)}`;

/** Where a row / related document opens: drafts continue in their form, the rest in SCR-310. */
export function documentTarget(doc: Pick<StockDocument, 'id' | 'type' | 'status'>) {
  const formType = (['PZ', 'WZ', 'RW', 'PW', 'MM', 'PZK'] as string[]).includes(doc.type)
    ? (doc.type as StockDocFormType)
    : null;
  return doc.status === 'DRAFT' && formType
    ? ({ to: NEW_DOCUMENT_PATH, search: { type: formType, draft: doc.id } } as const)
    : ({ to: '/supplier/inventory/documents/$docId', params: { docId: doc.id } } as const);
}

/** `MM−` for the issuing side of a transfer (Figma SCR-306 „Typ”). */
export const typeLabel = (doc: Pick<StockDocument, 'type' | 'targetWarehouseCode'>) =>
  doc.type === 'MM' && doc.targetWarehouseCode ? 'MM−' : doc.type;

export const asDocumentType = (type: string): DocumentType => type as DocumentType;

const KNOWN = ['DOCUMENT_INVALID', 'COSTING_PERIOD_CLOSED', 'DOCUMENT_ALREADY_POSTED', 'BATCH_ALREADY_CONSUMED'];

/**
 * Refusals of a document that belongs to a sales / purchase order (WS-2). The server's own message names the product
 * and the quantities (`SALES_ORDER_OVER_ISSUE`: "Product X: issued N would exceed ordered M"), so it is shown as is.
 */
const TRADE_KNOWN = [
  'SALES_ORDER_OVER_ISSUE',
  'TRADE_DOCUMENT_LINE_MISMATCH',
  'TRADE_DOCUMENT_PRODUCT_NOT_IN_ORDER',
  'COUNTERPARTY_NOT_FOUND',
  'COUNTERPARTY_ARCHIVED',
];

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
    if (!error || isPlanRestriction(error)) return null; // a plan 402 is answered by the global upgrade dialog
    if (isApiError(error) && TRADE_KNOWN.includes(error.code) && error.detail) {
      return {
        code: error.code,
        title: t(`trade.errors.${error.code}.title`, { defaultValue: t('trade.docErrors.title') }),
        description: error.detail,
      };
    }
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

