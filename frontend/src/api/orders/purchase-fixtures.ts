import { masterProductsFixtures } from '@/api/catalog/offers-fixtures';
import { fromGrosze, gross23, lineNet, sumMoney, toGrosze, unitPriceFor, vat23 } from '@/api/catalog/offers-pricing';
import type { ProductOffer } from '@/api/catalog/offers-types';
import { emitFixtureEvent, onFixtureEvents, type FixtureShipmentRef } from '@/api/fixture-bridge';
import { createFixtureCollection } from '@/api/fixture-store';
import type { OrderStatus } from '@/types/scm-domain';

import type {
  CheckoutQuote,
  DeliveryLocation,
  DeliveryWindow,
  OrderHistoryEntry,
  PurchaseLineInput,
  PurchaseOrder,
  PurchaseOrderLine,
  QuoteDetails,
  SellerDeliveryQuote,
  ShipmentTracking,
} from './purchase-types';

// TODO(api): checkout quote, place-orders and buyer order endpoints (orders + logistics services, notes 08/38)
// are not exposed by the gateway yet. Figma demo set: Hurtownia Bracia Nowak buys from ChemPol / PakSerwis.

export const BUYER_COMPANY = 'Hurtownia Bracia Nowak';
export const BUYER_USER = 'Anna Kowalska';

export const DELIVERY_LOCATIONS: DeliveryLocation[] = [
  { id: 'loc-main', name: 'Magazyn główny', address: 'ul. Szyszkowa 35', city: '02-285 Warszawa', hasGeo: true },
  { id: 'loc-lodz', name: 'Oddział Łódź', address: 'ul. Rokicińska 162', city: '92-412 Łódź', hasGeo: true },
];

const HOUR = 3600 * 1000;
const at = (daysFromNow: number, hour: number, minute = 0) => {
  const d = new Date();
  d.setDate(d.getDate() + daysFromNow);
  d.setHours(hour, minute, 0, 0);
  return d.toISOString();
};

// ---------- Delivery quotes (SCR-105, DLG-102) ----------

interface SellerQuoteProfile {
  price: string;
  vehicle: string;
  fallback: boolean;
  lead: number;
  details: Omit<QuoteDetails, 'handlingUnits' | 'vehicle'>;
}

const QUOTE_PROFILES: Record<string, SellerQuoteProfile> = {
  'seller-chempol': {
    price: '80.00',
    vehicle: 'Solo 12 t',
    fallback: false,
    lead: 2,
    details: {
      route: 'Szczecin → Warszawa · 566 km · 6 godz. 40 min',
      distanceSource: 'GraphHopper (macierz z 15.11, 11:28)',
      soloCost: '1412.00',
      soloSplit: '180,00 zł / 1 048,00 zł / 184,00 zł',
      share: '2 z 26 palet · ŝ = 0,92',
      coefficient: '1,12 × (1 − 0,95 × 0,92) = 0,141',
      savings: '1332.00',
      savingsPercent: 94,
    },
  },
  'seller-pakserwis': {
    price: '64.00',
    vehicle: 'Kurier paletowy',
    fallback: true,
    lead: 3,
    details: {
      route: 'Poznań → Warszawa · 310 km · 3 godz. 50 min',
      distanceSource: 'Linia prosta × 1,3 (szacunek)',
      soloCost: '842.00',
      soloSplit: '160,00 zł / 590,00 zł / 92,00 zł',
      share: '1 z 18 palet · ŝ = 0,88',
      coefficient: '1,12 × (1 − 0,95 × 0,88) = 0,184',
      savings: '778.00',
      savingsPercent: 92,
    },
  },
};

const DEFAULT_PROFILE: SellerQuoteProfile = {
  price: '72.00',
  vehicle: 'Solo 7,5 t',
  fallback: false,
  lead: 3,
  details: {
    route: 'Łódź → Warszawa · 135 km · 1 godz. 55 min',
    distanceSource: 'GraphHopper',
    soloCost: '520.00',
    soloSplit: '150,00 zł / 300,00 zł / 70,00 zł',
    share: '1 z 12 palet · ŝ = 0,85',
    coefficient: '1,12 × (1 − 0,95 × 0,85) = 0,216',
    savings: '448.00',
    savingsPercent: 86,
  },
};

/** DLG-103: fuel surcharge applied when a 30-minute quote expires (scenario `quoteChanged`). */
export const QUOTE_CHANGE_SURCHARGE = '16.00';

function offerById(id: string): ProductOffer | undefined {
  for (const product of masterProductsFixtures.all()) {
    const offer = product.offers.find((o) => o.id === id);
    if (offer) return offer;
  }
  return undefined;
}

function productName(masterProductId: string) {
  return masterProductsFixtures.find((p) => p.id === masterProductId);
}

function windowsFor(sellerId: string, lead: number): DeliveryWindow[] {
  const w = (dayOffset: number, from: number, to: number, risk: DeliveryWindow['risk'], available = true): DeliveryWindow => ({
    id: `${sellerId}-${dayOffset}-${from}`,
    start: at(dayOffset, from),
    end: at(dayOffset, to),
    risk,
    surcharge: '25.00',
    available,
  });
  if (sellerId === 'seller-pakserwis') return [w(lead, 8, 12, 'Good'), w(lead, 12, 16, 'Mid')];
  return [w(lead, 8, 12, 'Mid'), w(lead, 12, 16, 'Good'), w(lead + 1, 8, 12, 'Mid'), w(lead + 1, 12, 16, 'Good', false)];
}

interface SellerGroup {
  sellerId: string;
  sellerName: string;
  sellerCity: string;
  lines: Array<{ offer: ProductOffer; quantity: number }>;
}

function groupBySeller(lines: PurchaseLineInput[]): SellerGroup[] {
  const groups = new Map<string, SellerGroup>();
  for (const line of lines) {
    const offer = offerById(line.offerId);
    if (!offer) continue;
    const group = groups.get(offer.seller.id) ?? { sellerId: offer.seller.id, sellerName: offer.seller.name, sellerCity: offer.seller.city, lines: [] };
    group.lines.push({ offer, quantity: line.quantity });
    groups.set(offer.seller.id, group);
  }
  return [...groups.values()];
}

const pluralPallets = (n: number) => (n === 1 ? '1 paleta' : n < 5 ? `${n} palety` : `${n} palet`);

export function buildCheckoutQuote(lines: PurchaseLineInput[], { fallbackAll = false } = {}): CheckoutQuote {
  const quotes: SellerDeliveryQuote[] = groupBySeller(lines).map((group) => {
    const profile = QUOTE_PROFILES[group.sellerId] ?? DEFAULT_PROFILE;
    const weight = group.lines.reduce((s, l) => s + l.offer.weightKg * l.quantity, 0);
    const pallets = Math.max(1, Math.ceil(weight / 600));
    const windows = windowsFor(group.sellerId, profile.lead);
    const preferred = windows.find((w) => w.available && w.risk === 'Good') ?? windows.find((w) => w.available)!;
    const kg = `${Math.round(weight)} kg`;
    return {
      quoteId: `q-${group.sellerId}-${Date.now()}`,
      sellerId: group.sellerId,
      sellerName: group.sellerName,
      sellerCity: group.sellerCity,
      linesCount: group.lines.length,
      vehicle: `${profile.vehicle} · ${pluralPallets(pallets)}, ${kg}`,
      earliestDate: windows[0]!.start,
      windows,
      defaultWindowId: preferred.id,
      price: profile.price,
      fallback: fallbackAll || profile.fallback,
      validUntil: new Date(Date.now() + 30 * 60 * 1000).toISOString(),
      details: { ...profile.details, handlingUnits: `${pluralPallets(pallets)} EUR · ${kg}`, vehicle: profile.vehicle },
    };
  });
  const goodsNet = sumMoney(groupBySeller(lines).flatMap((g) => g.lines.map((l) => lineNet(unitPriceFor(l.offer, l.quantity), l.quantity))));
  const deliveryNet = sumMoney(quotes.map((q) => q.price));
  const totalNet = sumMoney([goodsNet, deliveryNet]);
  return { quotes, goodsNet, deliveryNet, totalNet, vat: vat23(totalNet), totalGross: gross23(totalNet) };
}

// ---------- Orders ----------

const SIGNATURE =
  'M10 82 C 22 40, 30 20, 40 50 S 52 92, 62 52 S 78 20, 88 46 S 104 76, 116 50 S 136 34, 150 52 S 172 66, 190 50 S 220 40, 250 44 S 290 38, 310 36';

function line(offerId: string, quantity: number): PurchaseOrderLine {
  const offer = offerById(offerId)!;
  const product = productName(offer.masterProductId)!;
  const unitPrice = unitPriceFor(offer, quantity);
  return {
    offerId,
    masterProductId: offer.masterProductId,
    productName: product.name,
    gtin: product.gtin,
    quantity,
    unit: offer.unit,
    unitPrice,
    priceSource: offer.tiers.length > 1 ? 'prog' : offer.priceSource,
    lineNet: lineNet(unitPrice, quantity),
  };
}

function totals(lines: PurchaseOrderLine[], deliveryNet: string) {
  const goodsNet = sumMoney(lines.map((l) => l.lineNet));
  const net = sumMoney([goodsNet, deliveryNet]);
  return { goodsNet, deliveryNet, vat: vat23(net), totalGross: gross23(net) };
}

let invoiceSeq = 127;
function invoicesFor(goodsNet: string, deliveryNet: string, paid: boolean): PurchaseOrder['invoices'] {
  const make = (kind: 'GOODS' | 'TRANSPORT', net: string) => {
    const number = `FV/2026/11/${String(invoiceSeq++).padStart(5, '0')}`;
    const gross = gross23(net);
    return { id: number, number, kind, gross, paid: paid ? gross : '0.00', status: paid ? ('PAID' as const) : ('ISSUED' as const) };
  };
  return [make('GOODS', goodsNet), make('TRANSPORT', deliveryNet)];
}

function seedOrder(
  number: string,
  status: OrderStatus,
  sellerKey: 'seller-chempol' | 'seller-pakserwis' | 'seller-folmax',
  lines: PurchaseOrderLine[],
  placedDaysAgo: number,
  extra: Partial<PurchaseOrder> = {}
): PurchaseOrder {
  const sellerOffer = masterProductsFixtures.all().flatMap((p) => p.offers).find((o) => o.seller.id === sellerKey)!;
  const deliveryNet = (QUOTE_PROFILES[sellerKey] ?? DEFAULT_PROFILE).price;
  const t = totals(lines, deliveryNet);
  const paid = !['SUBMITTED', 'RESERVED', 'AWAITING_PAYMENT', 'PAYMENT_FAILED', 'CANCELLED', 'CANCELLED_OUT_OF_STOCK'].includes(status);
  const placedAt = at(-placedDaysAgo, 11, 24);
  return {
    id: number,
    number,
    checkoutGroupId: `grp-${number}`,
    status,
    riskReview: false,
    seller: { id: sellerOffer.seller.id, name: sellerOffer.seller.name, city: sellerOffer.seller.city, nip: sellerOffer.seller.nip, score: sellerOffer.seller.score },
    placedAt,
    placedBy: BUYER_USER,
    location: DELIVERY_LOCATIONS[0]!,
    window: { start: at(-placedDaysAgo + 5, 12), end: at(-placedDaysAgo + 5, 16) },
    lines,
    ...t,
    paidGross: paid ? t.totalGross : '0.00',
    paymentDueAt: new Date(Date.parse(placedAt) + 48 * HOUR).toISOString(),
    invoices: invoicesFor(t.goodsNet, t.deliveryNet, paid),
    history: [],
    ...extra,
  };
}

function seedOrders(): PurchaseOrder[] {
  invoiceSeq = 101;
  const shipped = seedOrder('ZAM/2026/11/0135', 'SHIPPED', 'seller-chempol', [line('rekawice-nitrylowe-m--seller-chempol', 60)], 3);
  const delivered = seedOrder(
    'ZAM/2026/11/0139',
    'DELIVERED',
    'seller-chempol',
    [line('folia-stretch-23--seller-chempol', 400), line('srodek-chempol-pro-5l--seller-chempol', 120)],
    6
  );
  const completed = seedOrder('ZAM/2026/11/0128', 'COMPLETED', 'seller-pakserwis', [line('karton-klapowy-600--seller-pakserwis', 200)], 14);
  const orders = [delivered, shipped, completed].map((o) => withHistoryUpTo(o, o.status));
  orders.push(...historicOrders());
  invoiceSeq = 127;
  return orders;
}

/**
 * Older orders for SCR-107 / SCR-109 / SCR-122 (wave 3): ZAM/2026/11/0117 is the order of the buyer's resolved
 * dispute in the shared dispute store (api/disputes: SPR/2026/11/0004, credit note FK/2026/11/00003); plus an
 * overdue, partially paid order and a cancelled one. Numbers stay below 0142 (the Figma checkout order) and the
 * orders are placed ≥ 14 days ago so SCR-106 still opens the latest checkout.
 */
function historicOrders(): PurchaseOrder[] {
  const hoursAfter = (iso: string, hours: number) => new Date(Date.parse(iso) + hours * HOUR).toISOString();

  const corrected = withHistoryUpTo(seedOrder('ZAM/2026/11/0117', 'COMPLETED', 'seller-chempol', [line('rekawice-nitrylowe-m--seller-chempol', 30)], 14), 'COMPLETED');
  corrected.seller = { id: 'seller-elektrohurt', name: 'Elektro-Hurt Kraków', city: 'Kraków', nip: '6762451188', score: 81 };
  corrected.dispute = { number: 'SPR/2026/11/0004', status: 'RESOLVED_CREDIT', reason: 'other', offerId: 'rekawice-nitrylowe-m--seller-chempol', quantity: 30 };

  const overdue = seedOrder('ZAM/2026/11/0112', 'AWAITING_PAYMENT', 'seller-folmax', [line('paleta-eur-epal--seller-folmax', 30)], 16);
  const firstPart = '1000.00';
  overdue.paidGross = firstPart;
  overdue.invoices = overdue.invoices.map((inv) => (inv.kind === 'GOODS' ? { ...inv, paid: firstPart, status: 'PARTIALLY_PAID' as const } : inv));
  overdue.history = [
    { status: 'SUBMITTED', at: overdue.placedAt, note: BUYER_USER },
    { status: 'AWAITING_PAYMENT', at: hoursAfter(overdue.placedAt, 0.1), note: overdue.seller.name },
  ];

  const cancelled = seedOrder('ZAM/2026/10/0098', 'CANCELLED', 'seller-folmax', [line('folia-stretch-23--seller-folmax', 200)], 28, { cancelReason: 'betterOffer' });
  cancelled.invoices = cancelled.invoices.map((inv) => ({ ...inv, status: 'CANCELLED' as const }));
  cancelled.history = [
    { status: 'SUBMITTED', at: cancelled.placedAt, note: BUYER_USER },
    { status: 'CANCELLED', at: hoursAfter(cancelled.placedAt, 5), note: BUYER_USER },
  ];

  return [corrected, overdue, cancelled];
}

const PATH: OrderStatus[] = ['SUBMITTED', 'PAID', 'IN_PROCESSING', 'SHIPPED', 'DELIVERED', 'COMPLETED'];

/** Fills history / shipment / PoD consistently for a status reached on the happy path. */
export function withHistoryUpTo(order: PurchaseOrder, status: OrderStatus): PurchaseOrder {
  const reached = PATH.slice(0, PATH.indexOf(status) + 1);
  const placed = Date.parse(order.placedAt);
  const notes: Record<string, [number, string]> = {
    SUBMITTED: [0, order.placedBy],
    PAID: [0.2 * HOUR, 'karta (Stripe)'],
    IN_PROCESSING: [21 * HOUR, order.seller.name],
    SHIPPED: [4 * 24 * HOUR - 3 * HOUR, 'kurs TR-0412'],
    DELIVERED: [4 * 24 * HOUR + 1.3 * HOUR, 'podpis i 2 zdjęcia'],
    COMPLETED: [5 * 24 * HOUR, order.placedBy],
  };
  const history: OrderHistoryEntry[] = reached.map((s) => ({
    status: s,
    at: order.history.find((h) => h.status === s)?.at ?? new Date(placed + notes[s]![0]).toISOString(),
    note: order.history.find((h) => h.status === s)?.note ?? notes[s]![1],
  }));
  const next: PurchaseOrder = { ...order, status, history };
  if (reached.includes('SHIPPED')) {
    next.shipment = { number: 'DST/2026/11/0087', trip: 'TR-0412', driver: 'Tomasz Mazur', ...order.shipment };
  }
  if (reached.includes('DELIVERED')) {
    const deliveredAt = history.find((h) => h.status === 'DELIVERED')!.at;
    next.shipment = { ...next.shipment!, deliveredAt, receivedBy: 'J. Nowak (podpis, 2 zdjęcia)' };
    next.pod = order.pod ?? {
      receivedBy: 'Jan Nowak',
      signatureName: 'Jan Malinowski',
      signaturePath: SIGNATURE,
      at: deliveredAt,
      gps: '52.2013, 20.9214 · 18 m od adresu',
      seal: 'PL-2026-118842 · nienaruszona',
      handlingUnits: '2 palety · SSCC …42110, …42127',
      photos: 2,
      shortage: order.lines.some((l) => l.masterProductId === 'srodek-chempol-pro-5l')
        ? 'Paleta 2: Środek czyszczący ChemPol Pro 5 l — 2 szt., uszkodzone opakowanie (zdjęcie 2).'
        : undefined,
    };
  }
  return next;
}

export const purchaseOrdersFixtures = createFixtureCollection<PurchaseOrder>(seedOrders);

export function nextOrderNumber(): string {
  const max = purchaseOrdersFixtures.all().reduce((m, o) => Math.max(m, Number(o.number.slice(-4))), 141);
  return `ZAM/2026/11/${String(max + 1).padStart(4, '0')}`;
}

export interface PlaceGroupInput {
  sellerId: string;
  lines: PurchaseLineInput[];
  window: { start: string; end: string };
  deliveryNet: string;
}

export function createOrders(groupId: string, location: DeliveryLocation, groups: PlaceGroupInput[]): PurchaseOrder[] {
  const now = new Date().toISOString();
  return groups.map((group) => {
    const lines = group.lines.map((l) => line(l.offerId, l.quantity));
    const seller = offerById(group.lines[0]!.offerId)!.seller;
    const t = totals(lines, group.deliveryNet);
    const order: PurchaseOrder = {
      id: nextOrderNumber(),
      number: nextOrderNumber(),
      checkoutGroupId: groupId,
      status: 'SUBMITTED',
      riskReview: false,
      seller: { id: seller.id, name: seller.name, city: seller.city, nip: seller.nip, score: seller.score },
      placedAt: now,
      placedBy: BUYER_USER,
      location,
      window: group.window,
      lines,
      ...t,
      paidGross: '0.00',
      paymentDueAt: new Date(Date.now() + 48 * HOUR).toISOString(),
      invoices: invoicesFor(t.goodsNet, t.deliveryNet, false),
      history: [{ status: 'SUBMITTED', at: now, note: BUYER_USER }],
    };
    purchaseOrdersFixtures.upsert(order, (o) => o.id);
    emitFixtureEvent({ type: 'order.placed', orderNumber: order.number, sellerId: order.seller.id });
    return order;
  });
}

export interface AwardOrderGroupInput {
  seller: PurchaseOrder['seller'];
  /** Lines with the awarded bid prices (`priceSource: 'przetarg'`). */
  lines: PurchaseOrderLine[];
  window: { start: string; end: string };
  deliveryNet: string;
  riskReview?: boolean;
}

/** Orders created by an RFQ award (SCR-120 → SCR-121): bid prices instead of catalog prices. */
export function createAwardOrders(groupId: string, location: DeliveryLocation, groups: AwardOrderGroupInput[]): PurchaseOrder[] {
  const now = new Date().toISOString();
  return groups.map((group) => {
    const t = totals(group.lines, group.deliveryNet);
    const number = nextOrderNumber();
    const order: PurchaseOrder = {
      id: number,
      number,
      checkoutGroupId: groupId,
      status: 'SUBMITTED',
      riskReview: Boolean(group.riskReview),
      seller: group.seller,
      placedAt: now,
      placedBy: BUYER_USER,
      location,
      window: group.window,
      lines: group.lines,
      ...t,
      paidGross: '0.00',
      paymentDueAt: new Date(Date.now() + 48 * HOUR).toISOString(),
      invoices: invoicesFor(t.goodsNet, t.deliveryNet, false),
      history: [{ status: 'SUBMITTED', at: now, note: BUYER_USER }],
    };
    purchaseOrdersFixtures.upsert(order, (o) => o.id);
    emitFixtureEvent({ type: 'order.placed', orderNumber: order.number, sellerId: order.seller.id });
    return order;
  });
}

/** Simulated reservation event: SUBMITTED → RESERVED shortly after checkout (SCR-106 "live"). */
export function reserveSubmitted(groupId: string, afterMs = 1500): void {
  setTimeout(() => {
    // update() patches every match.
    purchaseOrdersFixtures.update(
      // Orders held for risk review (PF-09) stay SUBMITTED until FIN/MOD decides (SCR-606).
      (o) => o.checkoutGroupId === groupId && o.status === 'SUBMITTED' && !o.riskReview,
      (o) => ({ ...o, status: 'RESERVED' })
    );
  }, afterMs);
}

export function balanceOf(order: PurchaseOrder): string {
  return fromGrosze(Math.max(0, toGrosze(order.totalGross) - toGrosze(order.paidGross)));
}

/** Records a payment on the order and its invoices (GOODS first, then TRANSPORT). */
export function applyPayment(orderId: string, amount: string): PurchaseOrder | undefined {
  const before = purchaseOrdersFixtures.find((o) => o.id === orderId);
  const updated = purchaseOrdersFixtures.update(
    (o) => o.id === orderId,
    (o) => {
      let rest = toGrosze(amount);
      const invoices = o.invoices.map((inv) => {
        const open = toGrosze(inv.gross) - toGrosze(inv.paid);
        const pay = Math.min(open, rest);
        rest -= pay;
        const paid = toGrosze(inv.paid) + pay;
        return { ...inv, paid: fromGrosze(paid), status: paid >= toGrosze(inv.gross) ? ('PAID' as const) : paid > 0 ? ('PARTIALLY_PAID' as const) : inv.status };
      });
      const paidGross = fromGrosze(toGrosze(o.paidGross) + toGrosze(amount));
      const fully = toGrosze(paidGross) >= toGrosze(o.totalGross);
      const now = new Date().toISOString();
      return {
        ...o,
        invoices,
        paidGross,
        paymentFailure: undefined,
        status: fully ? 'PAID' : o.status === 'PAYMENT_FAILED' ? 'AWAITING_PAYMENT' : o.status,
        history: fully ? [...o.history, { status: 'PAID' as OrderStatus, at: now, note: 'karta (Stripe)' }] : o.history,
      };
    }
  );
  if (updated?.status === 'PAID' && before?.status !== 'PAID') emitOrderPaid(updated);
  return updated;
}

/** OrderPaid hand-off: the seller's warehouse gets the order lines to pick (SCR-316). */
function emitOrderPaid(order: PurchaseOrder): void {
  emitFixtureEvent({
    type: 'order.paid',
    orderNumber: order.number,
    sellerId: order.seller.id,
    sellerName: order.seller.name,
    buyerName: BUYER_COMPANY,
    deliveryCity: order.location.city.replace(/^\d{2}-\d{3}\s+/, ''),
    window: order.window,
    lines: order.lines.map((l) => ({
      offerId: l.offerId,
      masterProductId: l.masterProductId,
      productName: l.productName,
      quantity: l.quantity,
      unit: l.unit,
      weightKg: offerById(l.offerId)?.weightKg ?? 1,
    })),
  });
}

export function failPayment(orderId: string, reason: string): void {
  purchaseOrdersFixtures.update((o) => o.id === orderId, (o) => ({ ...o, status: 'PAYMENT_FAILED', paymentFailure: reason }));
}

/** Demo-only progression of seller / logistics events (PAID → IN_PROCESSING → SHIPPED → DELIVERED). */
export const DEMO_NEXT_STATUS: Partial<Record<OrderStatus, OrderStatus>> = {
  PAID: 'IN_PROCESSING',
  IN_PROCESSING: 'SHIPPED',
  SHIPPED: 'DELIVERED',
};

export function advanceOrder(orderId: string): PurchaseOrder | undefined {
  return purchaseOrdersFixtures.update(
    (o) => o.id === orderId,
    (o) => {
      const next = DEMO_NEXT_STATUS[o.status];
      if (!next) return o;
      const now = new Date().toISOString();
      const note = next === 'IN_PROCESSING' ? o.seller.name : next === 'SHIPPED' ? 'kurs TR-0412' : 'podpis i 2 zdjęcia';
      return withHistoryUpTo({ ...o, history: [...o.history, { status: next, at: now, note }] }, next);
    }
  );
}

// ---------- Hand-offs from the warehouse, the planner and the driver (api/fixture-bridge) ----------

/**
 * Moves an order forward on the happy path to `target`, recording every skipped step at `now` (an order picked up
 * before its picking was reported still passes IN_PROCESSING). Orders already at or past `target` are untouched.
 */
function progressOrder(orderNumber: string, target: OrderStatus, note: (status: OrderStatus, order: PurchaseOrder) => string, patch: (o: PurchaseOrder) => PurchaseOrder = (o) => o): void {
  const targetIndex = PATH.indexOf(target);
  purchaseOrdersFixtures.update(
    (o) => o.number === orderNumber && PATH.indexOf(o.status) >= PATH.indexOf('PAID') && PATH.indexOf(o.status) < targetIndex,
    (o) => {
      const now = new Date().toISOString();
      const steps = PATH.slice(PATH.indexOf(o.status) + 1, targetIndex + 1);
      const history = [...o.history, ...steps.map((status) => ({ status, at: now, note: note(status, o) }))];
      return withHistoryUpTo(patch({ ...o, history }), target);
    }
  );
}

const shipmentOf = (refs: FixtureShipmentRef[], orderNumber: string) => refs.find((r) => r.orderNumber === orderNumber)?.shipmentNumber;

onFixtureEvents({
  // Picking started / DLG-314 ready for planning: PAID → IN_PROCESSING.
  'fulfilment.started': (e) => progressOrder(e.orderNumber, 'IN_PROCESSING', (_, o) => o.seller.name),
  'shipment.ready': (e) => progressOrder(e.orderNumber, 'IN_PROCESSING', (_, o) => o.seller.name),
  // SCR-502 pickup finished: → SHIPPED with the real shipment and trip.
  'stop.pickedUp': (e) =>
    e.shipments.forEach((ref) =>
      progressOrder(
        ref.orderNumber,
        'SHIPPED',
        (status, o) => (status === 'SHIPPED' ? `kurs ${e.tripId}` : o.seller.name),
        (o) => ({ ...o, shipment: { ...o.shipment, number: ref.shipmentNumber, trip: e.tripId, driver: e.driver } })
      )
    ),
  // SCR-505 PoD confirmed: → DELIVERED with the signer and photos from the driver.
  'stop.delivered': (e) =>
    e.shipments.forEach((ref) => {
      const at = new Date().toISOString();
      progressOrder(
        ref.orderNumber,
        'DELIVERED',
        (status, o) => (status === 'DELIVERED' ? `podpis, zdjęcia: ${e.photos}` : status === 'SHIPPED' ? `kurs ${e.tripId}` : o.seller.name),
        (o) => ({
          ...o,
          shipment: {
            ...o.shipment,
            number: o.shipment?.number ?? shipmentOf(e.shipments, o.number) ?? ref.shipmentNumber,
            trip: o.shipment?.trip ?? e.tripId,
            driver: o.shipment?.driver ?? 'Tomasz Mazur',
            deliveredAt: at,
            receivedBy: `${e.signerName} (podpis, zdjęcia: ${e.photos})`,
          },
          pod: {
            receivedBy: e.signerName,
            signatureName: e.signerName,
            signaturePath: SIGNATURE,
            at,
            gps: '52.2013, 20.9214 · 18 m od adresu',
            seal: e.seal ? `${e.seal} · nienaruszona` : '—',
            handlingUnits: e.handlingUnits,
            photos: e.photos,
          },
        })
      );
    }),
});

// ---------- Tracking (DRW-101) ----------

export function trackingFor(order: PurchaseOrder): ShipmentTracking {
  const base = Date.parse(order.window.start);
  const hhmm = (offsetMin: number) => new Date(base + offsetMin * 60 * 1000).toISOString();
  return {
    shipmentNumber: order.shipment?.number ?? 'DST/2026/11/0087',
    tripNumber: order.shipment?.trip ?? 'TR-0412',
    vehicle: 'ZS 4521K',
    eta: hhmm(220),
    window: { start: order.window.start, end: order.window.end },
    delay: {
      newStart: hhmm(220),
      newEnd: hhmm(250),
      originalStart: hhmm(180),
      originalEnd: hhmm(210),
      reason: 'S8',
    },
    tilesUnavailable: false,
    path: [
      { lat: 53.4285, lng: 14.5528 },
      { lat: 52.9, lng: 16.2 },
      { lat: 51.7592, lng: 19.456 },
      { lat: 52.05, lng: 20.3 },
      { lat: 52.2013, lng: 20.9214 },
    ],
    vehiclePosition: { lat: 52.05, lng: 20.3 },
    stops: [
      { id: 's1', name: `${order.seller.name} · SZC1`, kind: 'pickup', time: hhmm(-60), delayMinutes: null, done: true, lat: 53.4285, lng: 14.5528 },
      { id: 's2', name: 'Delikatesy Centrum · Łódź', kind: 'stop', time: hhmm(130), delayMinutes: null, done: true, lat: 51.7592, lng: 19.456 },
      { id: 's3', name: `${BUYER_COMPANY} · Warszawa`, kind: 'destination', time: hhmm(232), delayMinutes: 22, done: false, lat: 52.2013, lng: 20.9214 },
    ],
  };
}
