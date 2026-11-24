/**
 * Exact decimal arithmetic for money strings (no float math, vault 85 §2). Only what `Money` needs:
 * VAT and gross from a net amount when the API did not send them.
 */
import {toDecimalString} from '@/lib/format';

const SCALE = 4; // internal precision; results are rounded half-up to 2 places

function toScaled(value: string): bigint {
    const negative = value.startsWith('-');
    const [int = '0', frac = ''] = value.replace(/^[+-]/, '').split('.');
    const scaled = BigInt(int + frac.padEnd(SCALE, '0').slice(0, SCALE));
    return negative ? -scaled : scaled;
}

function fromScaled(value: bigint, places = 2): string {
    const factor = 10n ** BigInt(SCALE - places);
    const negative = value < 0n;
    let abs = negative ? -value : value;
    abs = (abs + factor / 2n) / factor; // half-up
    const s = abs.toString().padStart(places + 1, '0');
    const out = `${s.slice(0, -places)}.${s.slice(-places)}`;
    return negative && abs !== 0n ? `-${out}` : out;
}

/** `vatOf("12480.00", 23)` → `"2870.40"`. Returns `null` for invalid input. */
export function vatOf(net: string | number, ratePercent: number): string | null {
    const decimal = toDecimalString(net);
    if (decimal === null) return null;
    const rate = toScaled(String(ratePercent));
    const product = (toScaled(decimal) * rate) / (100n * 10n ** BigInt(SCALE));
    return fromScaled(product);
}

/** `addDecimal("12480.00", "2870.40")` → `"15350.40"`. */
export function addDecimal(a: string | number, b: string | number): string | null {
    const da = toDecimalString(a);
    const db = toDecimalString(b);
    if (da === null || db === null) return null;
    return fromScaled(toScaled(da) + toScaled(db));
}
