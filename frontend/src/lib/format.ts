/**
 * The single formatting module (vault note 85 §2). Every number, amount, date and identifier shown in
 * the UI goes through here — do not call `Intl.*` / `toLocaleString` in components.
 *
 * - Locale follows the active i18n language (`pl` → `pl-PL`, default); time zone is always Europe/Warsaw.
 * - Money arrives from the API as decimal strings and is never converted to a float: the string is passed
 *   straight to `Intl.NumberFormat#format`, which (ECMA-402, Intl.NumberFormat v3) formats a numeric string
 *   as an exact decimal. A `number` is accepted for legacy callers only.
 * - Missing values (`null`/`undefined`/invalid) render as `—`, never as `0`.
 */
import i18n from 'i18next';

export const EMPTY_VALUE = '—';
export const TIME_ZONE = 'Europe/Warsaw';

const NBSP = '\u00a0';
const MINUS = '−';

const INTL_LOCALES: Record<string, string> = {pl: 'pl-PL', en: 'en-GB', ru: 'ru-RU'};

export type FormatLanguage = 'pl' | 'en' | 'ru';

/** Active UI language reduced to one we format for (falls back to `pl`). */
export function currentLanguage(): FormatLanguage {
    const lng = (i18n.resolvedLanguage ?? i18n.language ?? 'pl').split('-')[0];
    return lng === 'en' || lng === 'ru' ? lng : 'pl';
}

/** BCP-47 locale for Intl, e.g. `pl-PL`. */
export function intlLocale(lng: FormatLanguage = currentLanguage()): string {
    return INTL_LOCALES[lng] ?? 'pl-PL';
}

interface LocaleOption {
    /** Override the active i18n language (mainly for tests and e-mails/PDF previews). */
    lng?: FormatLanguage;
}

// ---------------------------------------------------------------------------------------------- numbers

/** API decimal: `"1234.5"`, `"-0.10"`. Also tolerates a comma decimal separator. */
const DECIMAL_RE = /^[+-]?\d+(\.\d+)?$/;

export type DecimalInput = string | number | null | undefined;

/** Normalises an API decimal to a canonical string or `null` (no float math on strings). */
export function toDecimalString(value: DecimalInput): string | null {
    if (value === null || value === undefined) return null;
    if (typeof value === 'number') return Number.isFinite(value) ? String(value) : null;
    const s = value.trim().replace(/\s|\u00a0/g, '').replace(',', '.');
    return DECIMAL_RE.test(s) ? s : null;
}

/** `Intl.NumberFormat#format` accepts exact decimal strings at runtime; lib typings lag behind. */
function formatDecimal(nf: Intl.NumberFormat, decimal: string): string {
    return nf.format(decimal as unknown as number);
}

const nfCache = new Map<string, Intl.NumberFormat>();
function nf(locale: string, options: Intl.NumberFormatOptions): Intl.NumberFormat {
    const key = locale + JSON.stringify(options);
    let f = nfCache.get(key);
    if (!f) {
        f = new Intl.NumberFormat(locale, options);
        nfCache.set(key, f);
    }
    return f;
}

const withTrueMinus = (s: string) => s.replace(/^-|(?<=\s)-/, MINUS);

export interface MoneyOptions extends LocaleOption {
    currency?: string;
    /** Drop `,00` (unit prices in dense tables). */
    trimZeros?: boolean;
}

/** `"12345.67"` → `12 345,67 zł`; `"1234.56"` → `1234,56 zł` (pl-PL groups from 5 digits — by design). */
export function formatMoney(amount: DecimalInput, {currency = 'PLN', trimZeros = false, lng}: MoneyOptions = {}): string {
    const decimal = toDecimalString(amount);
    if (decimal === null) return EMPTY_VALUE;
    const isWhole = !decimal.includes('.') || /\.0+$/.test(decimal);
    // Always group thousands: the Figma screens show '2 885,12 zł' next to '12 400,00 zł'.
    const options = {style: 'currency', currency, useGrouping: 'always'} as unknown as Intl.NumberFormatOptions;
    if (trimZeros && isWhole) {
        options.minimumFractionDigits = 0;
        options.maximumFractionDigits = 0;
    }
    return withTrueMinus(formatDecimal(nf(intlLocale(lng), options), decimal));
}

/** Plain decimal with exactly 2 fraction digits, no currency: `"1234.5"` → `1234,50`. */
export function formatAmount(amount: DecimalInput, {lng}: LocaleOption = {}): string {
    const decimal = toDecimalString(amount);
    if (decimal === null) return EMPTY_VALUE;
    return withTrueMinus(
        formatDecimal(nf(intlLocale(lng), {minimumFractionDigits: 2, maximumFractionDigits: 2}), decimal)
    );
}

export type TaxBasis = 'net' | 'gross';

const TAX_LABELS: Record<FormatLanguage, Record<TaxBasis, string>> = {
    pl: {net: 'netto', gross: 'brutto'},
    en: {net: 'net', gross: 'gross'},
    ru: {net: 'нетто', gross: 'брутто'},
};

/** Net/gross label shown next to every amount. */
export function taxBasisLabel(basis: TaxBasis, {lng = currentLanguage()}: LocaleOption = {}): string {
    return TAX_LABELS[lng][basis];
}

/** `18,50 zł netto` / `22,76 zł brutto`. */
export function formatMoneyWithBasis(amount: DecimalInput, basis: TaxBasis, options: MoneyOptions = {}): string {
    const money = formatMoney(amount, options);
    return money === EMPTY_VALUE ? money : `${money}${NBSP}${taxBasisLabel(basis, options)}`;
}

/** `VAT 23 %: 4,26 zł`. `rate` in percent points (`23`). */
export function formatVat(rate: number, amount: DecimalInput, options: MoneyOptions = {}): string {
    const pct = nf(intlLocale(options.lng), {maximumFractionDigits: 1}).format(rate);
    return `VAT ${pct}${NBSP}%: ${formatMoney(amount, options)}`;
}

/** `17,20 zł / szt.` */
export function formatUnitPrice(amount: DecimalInput, unit = 'szt.', options: MoneyOptions = {}): string {
    const money = formatMoney(amount, options);
    return money === EMPTY_VALUE ? money : `${money} / ${unit}`;
}

/** Plain number with locale grouping: `1 240`, `12,4`. */
export function formatNumber(
    value: DecimalInput,
    {lng, maximumFractionDigits = 2, minimumFractionDigits = 0}: LocaleOption & {maximumFractionDigits?: number; minimumFractionDigits?: number} = {}
): string {
    const decimal = toDecimalString(value);
    if (decimal === null) return EMPTY_VALUE;
    return withTrueMinus(
        formatDecimal(
            nf(intlLocale(lng), {useGrouping: 'always', maximumFractionDigits, minimumFractionDigits} as unknown as Intl.NumberFormatOptions),
            decimal
        )
    );
}

/** `1 240 szt.`, `12,4 LDM`, `850 kg`. Quantities always group thousands (unlike money). */
export function formatQuantity(value: DecimalInput, unit = 'szt.', options: LocaleOption & {maximumFractionDigits?: number} = {}): string {
    const n = formatNumber(value, options);
    if (n === EMPTY_VALUE) return n;
    return unit ? `${n}${NBSP}${unit}` : n;
}

/** Percent from a fraction (`0.125` → `12,5%`), Intl style for tables. */
export function formatPercent(fraction: DecimalInput, {lng, maximumFractionDigits = 1}: LocaleOption & {maximumFractionDigits?: number} = {}): string {
    const decimal = toDecimalString(fraction);
    if (decimal === null) return EMPTY_VALUE;
    return withTrueMinus(formatDecimal(nf(intlLocale(lng), {style: 'percent', maximumFractionDigits}), decimal));
}

/** Signed deviation in percent points: `4.7` → `+4,7 %`, `-2.1` → `−2,1 %`, `0` → `0 %`. */
export function formatDelta(points: DecimalInput, {lng, maximumFractionDigits = 1}: LocaleOption & {maximumFractionDigits?: number} = {}): string {
    const decimal = toDecimalString(points);
    if (decimal === null) return EMPTY_VALUE;
    const s = formatDecimal(nf(intlLocale(lng), {signDisplay: 'exceptZero', maximumFractionDigits}), decimal);
    return `${withTrueMinus(s)}${NBSP}%`;
}

/**
 * KPI value: `null`/`undefined` → `—` (never `0`, vault 85: hint "Za mało danych").
 * Pass a formatter for money/percent KPIs: `formatKpi(v, formatMoney)`.
 */
export function formatKpi<T extends DecimalInput>(value: T, formatter: (v: NonNullable<T>) => string = v => formatNumber(v)): string {
    if (value === null || value === undefined || value === '') return EMPTY_VALUE;
    return formatter(value as NonNullable<T>);
}

/** Chart axis in thousands: `12,5 k` (`0` stays `0`). */
export const formatThousands = (value: number, options: LocaleOption = {}) =>
    value === 0 ? '0' : `${formatNumber(value / 1000, options)} k`;

/** Compact chart axis: `100 k` from 1 000 up, plain number below. */
export const formatCompactAxis = (value: number, options: LocaleOption = {}) =>
    Math.abs(value) >= 1000 ? `${formatNumber(Math.round(value / 1000), options)}\u00a0k` : formatNumber(value, options);

// ------------------------------------------------------------------------------------------------ dates

export type DateInput = Date | string | number | null | undefined;

function toDate(value: DateInput): Date | null {
    if (value === null || value === undefined || value === '') return null;
    const d = value instanceof Date ? value : new Date(value);
    return Number.isNaN(d.getTime()) ? null : d;
}

const DAY_MS = 86_400_000;

/** Whole days from now to `value` (ceil; negative = past; `0` for no date). */
export function daysUntil(value: DateInput, now: Date | number = Date.now()): number {
    const d = toDate(value);
    return d ? Math.ceil((d.getTime() - Number(now)) / DAY_MS) : 0;
}

/** Whole days from `value` to now (floor, ≥ 0; `0` for no date). */
export function daysSince(value: DateInput, now: Date | number = Date.now()): number {
    const d = toDate(value);
    return d ? Math.max(0, Math.floor((Number(now) - d.getTime()) / DAY_MS)) : 0;
}

/** `Date` → `YYYY-MM-DD` in local time (DatePicker values → API dates). */
export function toIsoDay(date: Date): string {
    return `${date.getFullYear()}-${String(date.getMonth() + 1).padStart(2, '0')}-${String(date.getDate()).padStart(2, '0')}`;
}

/** `YYYY-MM-DD` → `Date` at local noon (no time-zone drift around midnight). */
export const fromIsoDay = (day: string): Date => new Date(`${day.slice(0, 10)}T12:00:00`);

const dfCache = new Map<string, Intl.DateTimeFormat>();
function df(locale: string, options: Intl.DateTimeFormatOptions): Intl.DateTimeFormat {
    const key = locale + JSON.stringify(options);
    let f = dfCache.get(key);
    if (!f) {
        f = new Intl.DateTimeFormat(locale, {timeZone: TIME_ZONE, ...options});
        dfCache.set(key, f);
    }
    return f;
}

function formatWith(value: DateInput, options: Intl.DateTimeFormatOptions, lng?: FormatLanguage): string {
    const d = toDate(value);
    return d ? df(intlLocale(lng), options).format(d) : EMPTY_VALUE;
}

/** `15.11.2026` */
export const formatDate = (value: DateInput, {lng}: LocaleOption = {}) =>
    formatWith(value, {day: '2-digit', month: '2-digit', year: 'numeric'}, lng);

/** `16.11` (day + month, tables and chips). */
export const formatDayMonth = (value: DateInput, options: LocaleOption = {}) => {
    const text = formatDate(value, options);
    return text === EMPTY_VALUE ? text : text.slice(0, 5);
};

/** `pon., 16 lis 2026` */
export const formatWeekdayDate = (value: DateInput, {lng}: LocaleOption = {}) =>
    formatWith(value, {weekday: 'short', day: 'numeric', month: 'short', year: 'numeric'}, lng);

/** `14:00` (24 h) */
export const formatTime = (value: DateInput, {lng}: LocaleOption = {}) =>
    formatWith(value, {hour: '2-digit', minute: '2-digit', hourCycle: 'h23'}, lng);

/** `15.11.2026, 14:00` */
export function formatDateTime(value: DateInput, options: LocaleOption = {}): string {
    const d = toDate(value);
    return d ? `${formatDate(d, options)}, ${formatTime(d, options)}` : EMPTY_VALUE;
}

/** `2026-11` (or an ISO date) → mid-month Date (no time-zone edge at the month boundary). */
const monthDate = (id: string) => new Date(`${id.slice(0, 7)}-15T12:00:00Z`);

/** `2026-11` → `listopad 2026` (`Listopad 2026` with `capitalize`). */
export function formatMonth(id: string, {capitalize = false, lng}: LocaleOption & {capitalize?: boolean} = {}): string {
    const text = df(intlLocale(lng), {month: 'long', year: 'numeric'}).format(monthDate(id));
    return capitalize ? text.charAt(0).toUpperCase() + text.slice(1) : text;
}

/** `2026-11` → `listopad` (in sentences) or `lis` (`short`, chart axes). */
export function formatMonthName(id: string, style: 'long' | 'short' = 'long', {lng}: LocaleOption = {}): string {
    return df(intlLocale(lng), {month: style}).format(monthDate(id)).replace(/\.$/, '');
}

/** `2026-11` → `lis` (chart axis). */
export const formatMonthShort = (id: string, options: LocaleOption = {}) => formatMonthName(id, 'short', options);

/** Delivery window `16.11, 10:00–12:00` (en dash, no spaces). Different days: `16.11, 22:00 – 17.11, 06:00`. */
export function formatDeliveryWindow(start: DateInput, end: DateInput, {lng}: LocaleOption = {}): string {
    const s = toDate(start);
    const e = toDate(end);
    if (!s || !e) return EMPTY_VALUE;
    const dayMonth = (d: Date) => {
        const parts = df(intlLocale(lng), {day: '2-digit', month: '2-digit'}).formatToParts(d);
        const day = parts.find(p => p.type === 'day')?.value ?? '';
        const month = parts.find(p => p.type === 'month')?.value ?? '';
        return `${day}.${month}`;
    };
    const sd = dayMonth(s);
    const ed = dayMonth(e);
    if (sd === ed) return `${sd}, ${formatTime(s, {lng})}–${formatTime(e, {lng})}`;
    return `${sd}, ${formatTime(s, {lng})} – ${ed}, ${formatTime(e, {lng})}`;
}

const RELATIVE_STEPS: Array<[Intl.RelativeTimeFormatUnit, number]> = [
    ['second', 60],
    ['minute', 60],
    ['hour', 24],
    ['day', 7],
    ['week', 4.34524],
    ['month', 12],
    ['year', Number.POSITIVE_INFINITY],
];

/** `za 2 godz.`, `3 min temu`, `jutro`. */
export function formatRelative(value: DateInput, {lng, now = new Date()}: LocaleOption & {now?: Date} = {}): string {
    const d = toDate(value);
    if (!d) return EMPTY_VALUE;
    const rtf = new Intl.RelativeTimeFormat(lng ?? currentLanguage(), {numeric: 'auto', style: 'short'});
    let delta = (d.getTime() - now.getTime()) / 1000;
    for (const [unit, size] of RELATIVE_STEPS) {
        if (Math.abs(delta) < size) return rtf.format(Math.round(delta), unit);
        delta /= size;
    }
    return EMPTY_VALUE;
}

const COUNTDOWN: Record<FormatLanguage, {prefix: string; expired: string; days: (n: number) => string; hours: string}> = {
    pl: {prefix: 'Zostało', expired: 'Czas minął', days: n => (n === 1 ? 'dzień' : 'dni'), hours: 'godz.'},
    en: {prefix: 'Remaining', expired: 'Time is up', days: n => (n === 1 ? 'day' : 'days'), hours: 'h'},
    ru: {prefix: 'Осталось', expired: 'Время вышло', days: () => 'дн.', hours: 'ч'},
};

/**
 * Countdown to a deadline: `Zostało 03:12:45`; from 48 h up — `Zostało 2 dni 4 godz.`.
 * `remainingMs` = deadline − now. Pass `{prefix: false}` for the bare value.
 */
export function formatCountdown(remainingMs: number | null | undefined, {lng = currentLanguage(), prefix = true}: LocaleOption & {prefix?: boolean} = {}): string {
    if (remainingMs === null || remainingMs === undefined || Number.isNaN(remainingMs)) return EMPTY_VALUE;
    const t = COUNTDOWN[lng];
    if (remainingMs <= 0) return t.expired;
    const total = Math.floor(remainingMs / 1000);
    const days = Math.floor(total / 86400);
    const hours = Math.floor((total % 86400) / 3600);
    let value: string;
    if (total >= 48 * 3600) {
        value = `${days} ${t.days(days)}${hours ? ` ${hours} ${t.hours}` : ''}`;
    } else {
        const h = Math.floor(total / 3600);
        const m = Math.floor((total % 3600) / 60);
        const s = total % 60;
        value = [h, m, s].map(n => String(n).padStart(2, '0')).join(':');
    }
    return prefix ? `${t.prefix} ${value}` : value;
}

// ------------------------------------------------------------------------------------------ identifiers

/** NIP `8512345678` → `851-234-56-78` (render in `font-mono`). Non-10-digit input is returned trimmed. */
export function formatNip(value: string | null | undefined): string {
    if (!value) return EMPTY_VALUE;
    const digits = value.replace(/\D/g, '');
    if (digits.length !== 10) return value.trim();
    return `${digits.slice(0, 3)}-${digits.slice(3, 6)}-${digits.slice(6, 8)}-${digits.slice(8)}`;
}

/** IBAN in groups of 4: `PL61 1090 1014 0000 0712 1981 2874` (render in `font-mono`). */
export function formatIban(value: string | null | undefined): string {
    if (!value) return EMPTY_VALUE;
    const compact = value.replace(/\s+/g, '').toUpperCase();
    return compact.replace(/(.{4})(?=.)/g, '$1 ');
}

/** Postal code `70001` → `70-001`. */
export function formatPostalCode(value: string | null | undefined): string {
    if (!value) return EMPTY_VALUE;
    const digits = value.replace(/\D/g, '');
    return digits.length === 5 ? `${digits.slice(0, 2)}-${digits.slice(2)}` : value.trim();
}
