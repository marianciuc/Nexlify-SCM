/**
 * Arithmetic of a line-level correction for the dialog's preview (billing `CorrectionMath`, plan decision 5 as
 * amended). DISPLAY ONLY: the server result is authoritative. Exact integer arithmetic (BigInt), never `Number`:
 * quantities in 1/1000, unit prices in 1/10000, money in grosze.
 *
 * After-net of a line: quantity 0 → 0; unchanged price → `beforeNet × qtyAfter / qtyBefore` HALF_EVEN (0 when the
 * quantity before is 0); a changed price → `qtyAfter × priceAfter` HALF_EVEN. A change of the VAT code alone keeps the
 * net. VAT per code = HALF_UP percent of the sum of nets of ALL the invoice's lines at that code; the VAT difference
 * is that VAT after minus before.
 */
import type { DirectInvoiceView, LineView } from '@/api/billing/direct-invoices-types';
import { fromGrosze, toGrosze } from '@/api/billing/invoice-money';

export const VAT_CODES = ['23', '8', '5', '0', 'ZW', 'NP'] as const;
const VAT_PERCENT: Record<string, bigint> = { '23': 23n, '8': 8n, '5': 5n };

/** The patterns the server validates request decimals with (`RequestDecimals`). */
export const QUANTITY_PATTERN = /^\d{1,11}(\.\d{1,3})?$/;
export const PRICE_PATTERN = /^\d{1,11}(\.\d{1,4})?$/;

/** A line of the invoice in its current state (`before*`, after earlier corrections) and the typed state after. */
export interface CorrectionRowState {
  /** The id of the line of the invoice being corrected. */
  id: string;
  beforeQuantity: string;
  beforeUnitPriceNet: string;
  beforeVatCode: string;
  beforeNet: string;
  /** Needed for an advance only: its VAT is taken out of the gross, so it is not a percent of the net. */
  beforeVat?: string;
  quantity: string;
  unitPriceNet: string;
  vatCode: string;
}

export interface RateDelta {
  vatCode: string;
  net: string;
  vat: string;
  gross: string;
}

export interface CorrectionPreview {
  perRate: RateDelta[];
  net: string;
  vat: string;
  gross: string;
}

/** `12,5` / `12.5` → `12.5`; a decimal string is only ever compared and parsed after this. */
export const normalizeDecimal = (value: string): string => value.trim().replace(',', '.');

function scaled(value: string, scale: number): bigint | null {
  const m = /^(\d+)(?:\.(\d+))?$/.exec(normalizeDecimal(value));
  if (!m) return null;
  const fraction = m[2] ?? '';
  if (fraction.length > scale) return null;
  return BigInt(m[1]!) * 10n ** BigInt(scale) + BigInt(fraction.padEnd(scale, '0') || '0');
}

const quantityOf = (value: string) => scaled(value, 3);
const priceOf = (value: string) => scaled(value, 4);

/** `n / d` rounded HALF_EVEN, for `n >= 0`, `d > 0`. */
function divHalfEven(n: bigint, d: bigint): bigint {
  const q = n / d;
  const twice = (n % d) * 2n;
  if (twice > d) return q + 1n;
  if (twice < d) return q;
  return q % 2n === 0n ? q : q + 1n;
}

/** `n / d` rounded HALF_UP (away from zero), `d > 0`. */
function divHalfUp(n: bigint, d: bigint): bigint {
  const negative = n < 0n;
  const abs = negative ? -n : n;
  const q = (abs + d / 2n) / d;
  return negative ? -q : q;
}

/** VAT of a sum of nets at a code, in grosze: HALF_UP percent for 23, 8, 5; none for the rest. */
export function vatOf(netGrosze: bigint, vatCode: string): bigint {
  const rate = VAT_PERCENT[vatCode];
  return rate === undefined ? 0n : divHalfUp(netGrosze * rate, 100n);
}

interface Resolved {
  row: CorrectionRowState;
  beforeNet: bigint;
  afterNet: bigint;
  /** False for a row with no (valid) change; the server drops such rows from the correction. */
  changed: boolean;
}

function resolve(row: CorrectionRowState): Resolved {
  const beforeNet = toGrosze(row.beforeNet) ?? 0n;
  const qBefore = quantityOf(row.beforeQuantity);
  const qAfter = quantityOf(row.quantity);
  const pBefore = priceOf(row.beforeUnitPriceNet);
  const pAfter = priceOf(row.unitPriceNet);
  if (qBefore === null || qAfter === null || pBefore === null || pAfter === null) {
    return { row, beforeNet, afterNet: beforeNet, changed: false }; // a half-typed value changes nothing yet
  }
  let afterNet: bigint;
  if (qAfter === 0n) afterNet = 0n;
  else if (pAfter === pBefore) afterNet = qBefore === 0n ? 0n : divHalfEven(beforeNet * qAfter, qBefore);
  else afterNet = divHalfEven(qAfter * pAfter, 100_000n);
  // a zeroed line has no value to correct: a new price or code on it moves nothing
  const changed =
    qBefore === 0n && qAfter === 0n && beforeNet === afterNet
      ? false
      : qBefore !== qAfter || pBefore !== pAfter || row.beforeVatCode !== row.vatCode || beforeNet !== afterNet;
  return { row, beforeNet, afterNet, changed };
}

/** The net a line has after the correction, in the decimal form of the invoice (`'30.00'`). */
export const afterNetOf = (row: CorrectionRowState): string => fromGrosze(resolve(row).afterNet);

/** Whether the typed state differs from the current one. */
export const rowChanged = (row: CorrectionRowState): boolean => resolve(row).changed;

const orderOf = (code: string) => {
  const i = (VAT_CODES as readonly string[]).indexOf(code);
  return i < 0 ? VAT_CODES.length : i;
};

/**
 * What the correction changes per VAT code, from ALL the invoice's lines (`lines`), changed or not. For an advance
 * (`advance: true`) each changed line is its own part: VAT after = percent of the new net, VAT before = the stored one.
 */
export function previewCorrection(lines: CorrectionRowState[], options: { advance?: boolean } = {}): CorrectionPreview {
  const resolved = lines.map(resolve);
  const changed = resolved.filter(r => r.changed);
  const codes = [...new Set(changed.flatMap(r => [r.row.beforeVatCode, r.row.vatCode]))].sort((a, b) => orderOf(a) - orderOf(b));

  const perRate: RateDelta[] = codes.map(code => {
    let net: bigint;
    let vat: bigint;
    if (options.advance) {
      net = 0n;
      vat = 0n;
      for (const r of changed.filter(c => c.row.vatCode === code)) {
        if (r.afterNet === r.beforeNet) continue;
        net += r.afterNet - r.beforeNet;
        vat += vatOf(r.afterNet, code) - (toGrosze(r.row.beforeVat) ?? 0n);
      }
    } else {
      let before = 0n;
      let after = 0n;
      for (const r of resolved) {
        if (r.row.beforeVatCode === code) before += r.beforeNet;
        if ((r.changed ? r.row.vatCode : r.row.beforeVatCode) === code) after += r.changed ? r.afterNet : r.beforeNet;
      }
      net = after - before;
      vat = vatOf(after, code) - vatOf(before, code);
    }
    return { vatCode: code, net: fromGrosze(net), vat: fromGrosze(vat), gross: fromGrosze(net + vat) };
  });
  const sum = (key: 'net' | 'vat' | 'gross') => fromGrosze(perRate.reduce((s, r) => s + (toGrosze(r[key]) ?? 0n), 0n));
  return { perRate, net: sum('net'), vat: sum('vat'), gross: sum('gross') };
}

// ------------------------------------------------------------------ the current state of an invoice's lines

/** A line of the invoice in its state after the live corrections issued so far. */
export interface CurrentLine {
  id: string;
  name: string;
  sku: string | null;
  unit: string;
  quantity: string;
  unitPriceNet: string;
  vatCode: string;
  net: string;
  vat: string;
}

/**
 * The view carries no link from a correction row to the line it corrects, so rows are matched by what stays the same
 * through corrections: the sales-order line (a part of an advance: its VAT code, which an advance correction cannot
 * change). Lines that share a key cannot be told apart and keep the state they have in the invoice.
 */
function lineKey(invoice: Pick<DirectInvoiceView, 'kind'>, line: LineView): string {
  if (invoice.kind === 'ADVANCE') return `vat:${line.vatCode}`;
  return line.salesOrderLineId ? `sol:${line.salesOrderLineId}` : `line:${line.sku ?? ''}|${line.name}`;
}

/**
 * Current state of `invoice.lines`: each line replaced by its row of the latest live (not cancelled) correction in
 * number order. `corrections` are the full views of `invoice.corrections`.
 */
export function currentLines(
  invoice: Pick<DirectInvoiceView, 'kind' | 'lines'>,
  corrections: Array<Pick<DirectInvoiceView, 'number' | 'status' | 'lines'>>
): CurrentLine[] {
  const keys = invoice.lines.map(l => lineKey(invoice, l));
  const unique = (key: string) => keys.filter(k => k === key).length === 1;
  const state = new Map<string, LineView>();
  invoice.lines.forEach((l, i) => state.set(keys[i]!, l));
  const live = corrections.filter(c => c.status !== 'CANCELLED').sort((a, b) => (a.number < b.number ? -1 : a.number > b.number ? 1 : 0));
  for (const c of live) {
    for (const row of c.lines) {
      const key = lineKey(invoice, row);
      if (state.has(key) && unique(key)) state.set(key, row);
    }
  }
  return invoice.lines.map((l, i) => {
    const now = unique(keys[i]!) ? (state.get(keys[i]!) ?? l) : l;
    return {
      id: l.id,
      name: l.name,
      sku: l.sku,
      unit: l.unit,
      quantity: now.quantity,
      unitPriceNet: now.unitPriceNet,
      vatCode: now.vatCode,
      net: now.net,
      vat: now.vat,
    };
  });
}

/** A dialog row from a current line; the typed state starts as the current one. */
export function rowOf(line: CurrentLine, typed: Partial<Pick<CorrectionRowState, 'quantity' | 'unitPriceNet' | 'vatCode'>> = {}): CorrectionRowState {
  return {
    id: line.id,
    beforeQuantity: line.quantity,
    beforeUnitPriceNet: line.unitPriceNet,
    beforeVatCode: line.vatCode,
    beforeNet: line.net,
    beforeVat: line.vat,
    quantity: typed.quantity ?? line.quantity,
    unitPriceNet: typed.unitPriceNet ?? line.unitPriceNet,
    vatCode: typed.vatCode ?? line.vatCode,
  };
}

/** Errors of the typed values of a row, as i18n keys under `trade.invoices.correction.errors`; empty when valid. */
export function rowErrors(row: CorrectionRowState): { quantity?: string; price?: string } {
  const out: { quantity?: string; price?: string } = {};
  const quantity = normalizeDecimal(row.quantity);
  if (!QUANTITY_PATTERN.test(quantity)) out.quantity = 'quantityInvalid';
  else if ((quantityOf(quantity) ?? 0n) > (quantityOf(row.beforeQuantity) ?? 0n)) out.quantity = 'quantityAboveCurrent';
  if (!PRICE_PATTERN.test(normalizeDecimal(row.unitPriceNet))) out.price = 'priceInvalid';
  return out;
}

/**
 * The fields of a row the request names: only what differs from the current state, numerically (`5.0` is `5`),
 * decimals as typed with a comma turned into a dot.
 */
export function fieldChanges(row: CorrectionRowState): { quantity?: string; unitPriceNet?: string; vatCode?: string } {
  const out: { quantity?: string; unitPriceNet?: string; vatCode?: string } = {};
  if (quantityOf(row.quantity) !== quantityOf(row.beforeQuantity)) out.quantity = normalizeDecimal(row.quantity);
  if (priceOf(row.unitPriceNet) !== priceOf(row.beforeUnitPriceNet)) out.unitPriceNet = normalizeDecimal(row.unitPriceNet);
  if (row.vatCode !== row.beforeVatCode) out.vatCode = row.vatCode;
  return out;
}
