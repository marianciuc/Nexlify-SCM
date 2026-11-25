import type { OrderPayment } from '@/api/billing/payments-types';
import { fromGrosze, sumMoney, toGrosze } from '@/api/catalog/offers-pricing';
import type { Dispute } from '@/api/disputes/types';
import { createFixtureCollection } from '@/api/fixture-store';

import type {
  BuyerCreditProfile,
  BuyerDashboardAnalytics,
  BuyerDispute,
  BuyerInvoice,
  BuyerInvoiceKind,
  BuyerInvoiceLine,
  BuyerInvoicePayment,
  BuyerInvoiceStatus,
  DashboardPeriod,
  DisputeMessage,
  InvoiceParty,
  PriceAgreement,
} from './buyer-docs-types';
import { BUYER_USER } from './purchase-fixtures';
import type { OrderInvoiceRef, PurchaseOrder } from './purchase-types';

// TODO(api): buyer invoice list/detail (billing), disputes (orders), price agreements (pricing) and buyer
// analytics are not exposed by the gateway in this shape yet. In fixture mode everything is derived from the
// purchase-order store, so checkout and RFQ-award orders appear on SCR-109 / SCR-122 automatically.

const HOUR = 3600 * 1000;
const DAY = 24 * HOUR;
const plus = (iso: string, ms: number) => new Date(Date.parse(iso) + ms).toISOString();

/** Transport invoices are issued by the platform operator (vault 11, PF-07). */
export const TRANSPORT_ISSUER: InvoiceParty = { name: 'Nexlify Logistics sp. z o.o.', nip: '5252812345', iban: 'PL61109010140000071219812874' };

const SELLER_IBAN: Record<string, string> = {
  'seller-chempol': 'PL27114020040000300201355387',
  'seller-pakserwis': 'PL83105010251000009030114472',
  'seller-folmax': 'PL10105000997603123456789123',
};

/** Deterministic short hash for demo identifiers (KSeF number, payment references). */
function hash(text: string, length = 6): string {
  let h = 2166136261;
  for (let i = 0; i < text.length; i++) h = Math.imul(h ^ text.charCodeAt(i), 16777619);
  return (h >>> 0).toString(16).toUpperCase().padStart(8, '0').slice(0, length);
}

const neg = (value: string) => fromGrosze(-toGrosze(value));
const yyyymmdd = (iso: string) => iso.slice(0, 10).replace(/-/g, '');

function invoiceStatus(ref: OrderInvoiceRef, dueAt: string | null, now = Date.now()): BuyerInvoiceStatus {
  if (ref.status === 'CANCELLED') return 'CANCELLED';
  const paid = toGrosze(ref.paid);
  if (paid >= toGrosze(ref.gross)) return 'PAID';
  if (dueAt && Date.parse(dueAt) < now) return 'OVERDUE';
  return paid > 0 ? 'PARTIALLY_PAID' : 'ISSUED';
}

const PAYABLE = new Set(['RESERVED', 'AWAITING_PAYMENT', 'PAYMENT_FAILED']);
export const isOrderPayable = (order: PurchaseOrder) => PAYABLE.has(order.status) && !order.riskReview;

function issuerOf(order: PurchaseOrder, kind: BuyerInvoiceKind): InvoiceParty {
  if (kind === 'TRANSPORT') return TRANSPORT_ISSUER;
  return { name: order.seller.name, nip: order.seller.nip, iban: SELLER_IBAN[order.seller.id] ?? 'PL02109024020000000201349787' };
}

function linesOf(order: PurchaseOrder, kind: 'GOODS' | 'TRANSPORT'): BuyerInvoiceLine[] {
  if (kind === 'TRANSPORT') {
    return [
      {
        name: `Usługa transportowa ${order.seller.city} → ${order.location.city.replace(/^\d{2}-\d{3}\s*/, '')}`,
        quantity: 1,
        unit: 'usł.',
        unitPrice: order.deliveryNet,
        vatRate: 23,
        net: order.deliveryNet,
      },
    ];
  }
  return order.lines.map((l) => ({ name: l.productName, quantity: l.quantity, unit: l.unit, unitPrice: l.unitPrice, vatRate: 23, net: l.lineNet }));
}

function paymentsOf(order: PurchaseOrder, ref: OrderInvoiceRef, orderPayments: OrderPayment[]): BuyerInvoicePayment[] {
  if (toGrosze(ref.paid) <= 0) return [];
  const latest = orderPayments.filter((p) => p.status === 'SUCCEEDED').sort((a, b) => (b.completedAt ?? '').localeCompare(a.completedAt ?? ''))[0];
  const partial = toGrosze(ref.paid) < toGrosze(ref.gross);
  const method = latest?.method ?? (partial ? 'transfer' : 'card');
  const at = latest?.completedAt ?? order.history.find((h) => h.status === 'PAID')?.at ?? plus(order.placedAt, partial ? 5 * DAY : 0.2 * HOUR);
  const reference = method === 'transfer' ? `MT940/${at.slice(0, 7).replace('-', '/')}/${at.slice(8, 10)}${hash(ref.number, 4)}` : `pi_3Q${hash(ref.number, 8)}`;
  return [{ id: `${ref.id}-pay`, at, method, reference, amount: ref.paid, status: 'BOOKED' }];
}

/** All buyer invoices (GOODS + TRANSPORT per order, FK corrections from resolved disputes), newest first. */
export function deriveInvoices(orders: PurchaseOrder[], payments: OrderPayment[], disputes: Dispute[], now = Date.now()): BuyerInvoice[] {
  const result: BuyerInvoice[] = [];
  for (const order of orders) {
    const orderPayments = payments.filter((p) => p.orderId === order.id);
    // Credit note FK/… issued by the moderator's decision (CREDIT / REFUND) in the shared dispute store.
    const d = disputes.find((x) => x.orderId === order.id || x.orderNumber === order.number);
    const r = d?.resolution;
    const correction =
      d && r?.creditNoteNumber && r.decision !== 'ACCEPT'
        ? { number: r.creditNoteNumber, gross: neg(r.amount), at: r.resolvedAt, disputeNumber: d.number, quantity: d.claimQuantity, lineName: d.invoice.line.name }
        : null;
    for (const ref of order.invoices) {
      const kind = ref.kind;
      const lines = linesOf(order, kind);
      const net = sumMoney(lines.map((l) => l.net));
      const dueAt = order.paymentDueAt;
      const corrections = kind === 'GOODS' && correction ? [{ number: correction.number, gross: correction.gross, at: correction.at, disputeNumber: correction.disputeNumber }] : [];
      result.push({
        id: ref.id,
        number: ref.number,
        kind,
        issuer: issuerOf(order, kind),
        orderId: order.id,
        orderNumber: order.number,
        sellerName: order.seller.name,
        issuedAt: order.placedAt,
        saleDate: order.placedAt,
        dueAt,
        lines,
        net,
        vat: fromGrosze(toGrosze(ref.gross) - toGrosze(net)),
        gross: ref.gross,
        paid: ref.paid,
        balance: ref.status === 'CANCELLED' ? '0.00' : fromGrosze(Math.max(0, toGrosze(ref.gross) - toGrosze(ref.paid))),
        status: invoiceStatus(ref, dueAt, now),
        payments: paymentsOf(order, ref, orderPayments),
        corrections,
        ksef: `${order.seller.nip}-${yyyymmdd(order.placedAt)}-${hash(ref.number)}${hash(ref.id + 'k', 2)}`,
        payable: isOrderPayable(order) && ref.status !== 'CANCELLED' && toGrosze(ref.paid) < toGrosze(ref.gross),
      });
      if (corrections.length && correction) {
        const line = order.lines.find((l) => l.offerId === order.dispute?.offerId) ?? order.lines.find((l) => l.productName === correction.lineName) ?? order.lines[0]!;
        const qty = correction.quantity;
        const cNet = neg(fromGrosze(Math.round((toGrosze(r!.amount) * 100) / 123)));
        result.push({
          id: correction.number,
          number: correction.number,
          kind: 'CORRECTION',
          issuer: issuerOf(order, 'GOODS'),
          orderId: order.id,
          orderNumber: order.number,
          sellerName: order.seller.name,
          issuedAt: correction.at,
          saleDate: order.placedAt,
          dueAt: null,
          lines: [{ name: correction.lineName !== '—' ? correction.lineName : line.productName, quantity: -qty, unit: line.unit, unitPrice: fromGrosze(Math.round(-toGrosze(cNet) / Math.max(1, qty))), vatRate: 23, net: cNet }],
          net: cNet,
          vat: fromGrosze(toGrosze(correction.gross) - toGrosze(cNet)),
          gross: correction.gross,
          paid: '0.00',
          balance: '0.00',
          status: 'CORRECTED',
          payments: [],
          corrections: [],
          correctsNumber: ref.number,
          ksef: `${order.seller.nip}-${yyyymmdd(correction.at)}-${hash(correction.number)}${hash(correction.number + 'k', 2)}`,
          payable: false,
        });
      }
    }
  }
  return result.sort((a, b) => b.issuedAt.localeCompare(a.issuedAt) || a.number.localeCompare(b.number));
}

/** `?scenario=` variants of SCR-110 (S1 partial, S2 overdue, S3 corrected, S4 cancelled). */
export function scenarioInvoice(invoice: BuyerInvoice, scenario: string | null, now = Date.now()): BuyerInvoice {
  if (invoice.kind === 'CORRECTION') return invoice;
  const partialPaid = invoice.status === 'PARTIALLY_PAID' || invoice.status === 'OVERDUE' ? invoice.paid : fromGrosze(Math.round(toGrosze(invoice.gross) * 0.4 / 100) * 100);
  const partial = (status: BuyerInvoiceStatus, dueAt = invoice.dueAt): BuyerInvoice => ({
    ...invoice,
    status,
    dueAt,
    paid: partialPaid,
    balance: fromGrosze(toGrosze(invoice.gross) - toGrosze(partialPaid)),
    payments: [
      {
        id: `${invoice.id}-transfer`,
        at: new Date(now - 4 * DAY).toISOString(),
        method: 'transfer',
        reference: `MT940/2026/11/22${hash(invoice.number, 4)}`,
        amount: partialPaid,
        status: 'BOOKED',
      },
    ],
  });
  switch (scenario) {
    case 'partial':
      return partial('PARTIALLY_PAID', new Date(now + 10 * DAY).toISOString());
    case 'overdue':
      return partial('OVERDUE', new Date(now - 10 * DAY).toISOString());
    case 'corrected':
      return {
        ...invoice,
        corrections: invoice.corrections.length
          ? invoice.corrections
          : [{ number: 'FK/2026/11/00004', gross: '-94.71', at: new Date(now - 4 * DAY).toISOString(), disputeNumber: 'SPR/2026/11/0007' }],
      };
    case 'cancelled':
      return { ...invoice, status: 'CANCELLED', balance: '0.00', payable: false };
    default:
      return invoice;
  }
}

// ---------- Disputes (shared store api/disputes + buyer comments) ----------

interface StoredMessage extends DisputeMessage {
  disputeNumber: string;
}

/** Comments the buyer adds on SCR-123 (SCR-123.01). Seller / moderator texts come from the shared dispute file. */
export const disputeMessagesFixtures = createFixtureCollection<StoredMessage>(() => []);

export function deriveDispute(d: Dispute, order: PurchaseOrder | null, comments: StoredMessage[]): BuyerDispute {
  const line = order?.lines.find((l) => l.offerId === order.dispute?.offerId) ?? order?.lines.find((l) => l.productName === d.invoice.line.name);
  const moderator = d.resolution?.resolvedBy ?? d.assignee ?? null;
  const sellerAt = new Date(Date.parse(d.openedAt) + 2.4 * HOUR).toISOString();
  const thread: DisputeMessage[] = [
    { id: `${d.number}-buyer`, author: order?.placedBy ?? BUYER_USER, role: 'buyer' as const, at: d.openedAt, text: d.buyerStatement },
    ...(d.sellerStatement ? [{ id: `${d.number}-seller`, author: d.seller.name, role: 'seller' as const, at: sellerAt, text: d.sellerStatement }] : []),
    ...(d.resolution?.justification
      ? [{ id: `${d.number}-moderator`, author: d.resolution.resolvedBy, role: 'moderator' as const, at: d.resolution.resolvedAt, text: d.resolution.justification }]
      : []),
    ...comments.filter((m) => m.disputeNumber === d.number).map((m) => ({ id: m.id, author: m.author, role: m.role, at: m.at, text: m.text })),
  ]
    .filter((m) => m.text)
    .sort((a, b) => a.at.localeCompare(b.at));
  const resolvedAt = d.resolution?.resolvedAt ?? null;
  const amount = d.resolution && d.resolution.decision !== 'ACCEPT' ? d.resolution.amount : null;
  return {
    id: d.id,
    number: d.number,
    status: d.status,
    reason: d.reason,
    orderId: order?.id ?? d.orderId,
    orderNumber: d.orderNumber,
    hasOrder: Boolean(order),
    sellerName: d.seller.name,
    productName: d.invoice.line.name !== '—' ? d.invoice.line.name : (line?.productName ?? '—'),
    quantity: d.claimQuantity,
    unit: line?.unit ?? 'szt.',
    claimGross: d.claimAmount,
    resolutionGross: amount,
    correctionNumber: d.resolution?.creditNoteNumber ?? null,
    openedAt: d.openedAt,
    updatedAt: [d.openedAt, resolvedAt ?? '', ...thread.map((m) => m.at)].sort().at(-1)!,
    resolvedAt,
    moderator,
    sellerStatement: d.sellerStatement ?? null,
    delivery: d.delivery ?? null,
    buyerPhotos: d.buyerPhotos,
    description: d.buyerStatement,
    messages: thread,
  };
}

/** `?scenario=` variants of SCR-123 (S1 open … S5 refund). */
export function scenarioDispute(dispute: BuyerDispute, scenario: string | null): BuyerDispute {
  const resolvedAt = dispute.resolvedAt ?? new Date(Date.parse(dispute.openedAt) + 21 * HOUR).toISOString();
  const moderator = dispute.moderator ?? 'Anna Zielińska';
  const open = { resolvedAt: null, resolutionGross: null, correctionNumber: null };
  switch (scenario) {
    case 'open':
      return { ...dispute, ...open, status: 'OPEN', moderator: null, sellerStatement: null, messages: dispute.messages.filter((m) => m.role === 'buyer') };
    case 'review':
      return { ...dispute, ...open, status: 'UNDER_REVIEW', moderator, messages: dispute.messages.filter((m) => m.role !== 'moderator') };
    case 'accepted':
      return { ...dispute, status: 'RESOLVED_ACCEPTED', resolvedAt, moderator, resolutionGross: null, correctionNumber: null };
    case 'credit':
      return { ...dispute, status: 'RESOLVED_CREDIT', resolvedAt, moderator, resolutionGross: dispute.claimGross, correctionNumber: dispute.correctionNumber ?? 'FK/2026/11/00004' };
    case 'refund':
      return { ...dispute, status: 'RESOLVED_REFUND', resolvedAt, moderator, resolutionGross: dispute.claimGross, correctionNumber: dispute.correctionNumber ?? 'FK/2026/11/00004' };
    default:
      return dispute;
  }
}

export function addDisputeMessage(disputeNumber: string, text: string): DisputeMessage {
  const message: StoredMessage = { id: `m-${Date.now()}`, disputeNumber, author: BUYER_USER, role: 'buyer', at: new Date().toISOString(), text };
  disputeMessagesFixtures.upsert(message, (m) => m.id);
  return { id: message.id, author: message.author, role: message.role, at: message.at, text: message.text };
}

// ---------- Price agreements (SCR-124) ----------

function seedAgreements(): PriceAgreement[] {
  const day = (offset: number) => {
    const d = new Date(Date.now() + offset * DAY);
    d.setHours(0, 0, 0, 0);
    return d.toISOString();
  };
  return [
    {
      id: 'UM/2026/0012',
      number: 'UM/2026/0012',
      sellerName: 'ChemPol S.A.',
      masterProductId: 'folia-stretch-23',
      productName: 'Folia stretch 23 µm, 500 mm, 2,4 kg',
      price: '16.50',
      catalogPrice: '17.20',
      minQuantity: 400,
      unit: 'szt.',
      validFrom: day(-24),
      validTo: day(126),
      status: 'ACTIVE',
      signedBy: 'Anna Kowalska · Marek Wiśniewski',
      terms: 'Cena stała netto, dostawa wg wyceny platformy, płatność w oknie 48 godz.',
    },
    {
      id: 'UM/2026/0013',
      number: 'UM/2026/0013',
      sellerName: 'ChemPol S.A.',
      masterProductId: 'srodek-chempol-pro-5l',
      productName: 'Środek czyszczący ChemPol Pro 5 l',
      price: '36.90',
      catalogPrice: '41.50',
      minQuantity: 120,
      unit: 'szt.',
      validFrom: day(-24),
      validTo: day(126),
      status: 'ACTIVE',
      signedBy: 'Anna Kowalska · Marek Wiśniewski',
      terms: 'Cena stała netto przy zamówieniu od 120 szt. w jednym koszyku.',
    },
    {
      id: 'UM/2026/0009',
      number: 'UM/2026/0009',
      sellerName: 'PakSerwis sp. z o.o.',
      masterProductId: 'karton-klapowy-600',
      productName: 'Karton klapowy 600×400×400 mm, 5W',
      price: '4.55',
      catalogPrice: '4.90',
      minQuantity: 500,
      unit: 'szt.',
      validFrom: day(-55),
      validTo: day(39),
      status: 'EXPIRING',
      signedBy: 'Anna Kowalska · Katarzyna Lis',
      terms: 'Cena stała netto, aneks do przedłużenia do końca okresu.',
    },
  ];
}

export const priceAgreementsFixtures = createFixtureCollection<PriceAgreement>(seedAgreements);

// ---------- Dashboard analytics (SCR-101) ----------

/** Solo delivery cost per seller (C_solo, DLG-102) — savings = Σ(C_solo − P_delivery). */
const SOLO_COST: Record<string, string> = { 'seller-chempol': '1412.00', 'seller-pakserwis': '842.00', 'seller-folmax': '520.00' };
const MONTH_VALUES = [54_000, 60_000, 63_000, 81_000, 72_000, 90_000];

const STATIC_ANALYTICS: Record<DashboardPeriod, Pick<BuyerDashboardAnalytics, 'savingsDeltaPct' | 'otifPct' | 'otifOnTime' | 'otifTotal' | 'leadTimeDays' | 'fastestSeller' | 'noDataSellers'>> = {
  '7': { savingsDeltaPct: null, otifPct: null, otifOnTime: 0, otifTotal: 0, leadTimeDays: null, fastestSeller: null, noDataSellers: ['PakSerwis'] },
  '30': { savingsDeltaPct: 18, otifPct: 96, otifOnTime: 24, otifTotal: 25, leadTimeDays: 2.4, fastestSeller: { name: 'ChemPol S.A.', days: 1.8 }, noDataSellers: ['PakSerwis'] },
  '90': { savingsDeltaPct: 9, otifPct: 94, otifOnTime: 71, otifTotal: 76, leadTimeDays: 2.6, fastestSeller: { name: 'ChemPol S.A.', days: 1.9 }, noDataSellers: [] },
};

const DELIVERED = new Set(['SHIPPED', 'DELIVERED', 'COMPLETED', 'DISPUTED']);

export function buildAnalytics(orders: PurchaseOrder[], period: DashboardPeriod, scenario: string | null, now = Date.now()): BuyerDashboardAnalytics {
  const from = now - Number(period) * DAY;
  const inPeriod = orders.filter((o) => Date.parse(o.placedAt) >= from);
  const empty = scenario === 'empty' || inPeriod.length === 0;
  const noData = scenario === 'noData';
  const savingsByOrder = inPeriod
    .filter((o) => DELIVERED.has(o.status))
    .map((o) => ({ orderId: o.id, orderNumber: o.number, sellerName: o.seller.name, savings: fromGrosze(Math.max(0, toGrosze(SOLO_COST[o.seller.id] ?? '0') - toGrosze(o.deliveryNet))) }));
  const months = MONTH_VALUES.map((value, i) => {
    const d = new Date(now);
    d.setDate(15);
    d.setMonth(d.getMonth() - (MONTH_VALUES.length - 1 - i));
    return { month: `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}`, value };
  });
  const stat = STATIC_ANALYTICS[period];
  return {
    period,
    empty,
    savings: noData || !savingsByOrder.length ? null : sumMoney(savingsByOrder.map((s) => s.savings)),
    savingsByOrder: noData ? [] : savingsByOrder,
    months,
    ...stat,
    ...(noData ? { savingsDeltaPct: null, otifPct: null, leadTimeDays: null, fastestSeller: null } : {}),
  };
}

export function creditProfile(scenario: string | null): BuyerCreditProfile {
  return scenario === 'tierD'
    ? { kybRisk: 'LOW', kybVerified: true, tier: 'D', paymentWindowHours: 24 }
    : { kybRisk: 'LOW', kybVerified: true, tier: 'A', paymentWindowHours: 48 };
}
