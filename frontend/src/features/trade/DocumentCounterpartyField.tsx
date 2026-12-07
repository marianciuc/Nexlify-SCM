import { Link } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';

import type { CounterpartyView } from '@/api/trade';
import type { StockDocument } from '@/api/warehouse/documents';
import { Field } from '@/components/forms/FormField';

import { CounterpartyPicker } from './counterparties/CounterpartyPicker';
import { TRADE_PATHS } from './TradeAccess';

/** The sales / purchase order a stock document belongs to (a document created from an order). */
export interface DocumentOrderLink {
  kind: 'SALES' | 'PURCHASE';
  id: string;
  /** `ZS/2026/11/0003`. */
  number: string | null;
}

/** The order a loaded document belongs to (`StockDocumentView.salesOrderId` / `purchaseOrderId` + `tradeOrderNo`). */
export const orderLinkOf = (doc: Pick<StockDocument, 'salesOrderId' | 'purchaseOrderId' | 'tradeOrderNo'> | undefined): DocumentOrderLink | null =>
  doc?.salesOrderId
    ? { kind: 'SALES', id: doc.salesOrderId, number: doc.tradeOrderNo ?? null }
    : doc?.purchaseOrderId
      ? { kind: 'PURCHASE', id: doc.purchaseOrderId, number: doc.tradeOrderNo ?? null }
      : null;

export const orderHref = (link: DocumentOrderLink) =>
  link.kind === 'SALES' ? TRADE_PATHS.salesOrder(link.id) : TRADE_PATHS.purchaseOrder(link.id);

/** Link to the order of a document (detail screen, form header, movements). */
export function OrderLinkText({ link }: { link: DocumentOrderLink }) {
  const { t } = useTranslation();
  return (
    <Link
      to={orderHref(link)}
      className='type-mono text-primary hover:underline'
      aria-label={t('trade.docs.openOrder', { number: link.number ?? '' })}
    >
      {link.number ?? t('trade.docs.order')}
    </Link>
  );
}

/**
 * Counterparty of a PZ / WZ header. On a plain document it is optional and picked from the directory; on a document
 * created from an order the order fixes it (read-only, with a link to the order).
 */
export function DocumentCounterpartyField({
  counterpartyId,
  orderLink,
  onChange,
  disabled,
}: {
  counterpartyId: string | null | undefined;
  orderLink?: DocumentOrderLink | null;
  onChange: (counterparty: CounterpartyView | null) => void;
  /** The role may not write this document. */
  disabled?: boolean;
}) {
  const { t } = useTranslation();
  const linked = Boolean(orderLink);
  return (
    <Field
      label={t('trade.docs.counterparty')}
      hint={linked ? t('trade.docs.counterpartyFixed') : t('trade.docs.counterpartyOptional')}
    >
      <CounterpartyPicker
        value={counterpartyId}
        onChange={onChange}
        disabled={linked || disabled}
        aria-label={t('trade.docs.counterparty')}
      />
    </Field>
  );
}
