import type { SalesOrder } from '@/api/trade';

import { type CourierDraft, normalisePostCode, splitStreet } from './courier-form';

/** What the order knows about who gets the goods and where: the delivery point when there is one, else the customer's address. */
export function prefillFromSalesOrder(
  order: Pick<SalesOrder, 'id' | 'number' | 'customerRef' | 'counterpartyName' | 'delivery'>,
  counterparty?: { email: string | null; phone: string | null; street: string | null; postalCode: string | null; city: string | null } | null
): Partial<CourierDraft> {
  const delivery = order.delivery;
  const own = delivery?.mode === 'OWN_FLEET' && Boolean(delivery.street);
  const street = splitStreet(own ? delivery?.street : counterparty?.street);
  return {
    sourceType: 'SALES_ORDER',
    salesOrderId: order.id,
    sourceNumber: order.number ?? '',
    companyName: order.counterpartyName,
    email: counterparty?.email ?? '',
    phone: counterparty?.phone ?? '',
    street: street.street,
    buildingNumber: street.buildingNumber,
    city: (own ? delivery?.city : counterparty?.city) ?? '',
    postCode: normalisePostCode(own ? delivery?.postalCode : counterparty?.postalCode),
    reference: (order.number ?? order.customerRef ?? '').slice(0, 100),
  };
}
