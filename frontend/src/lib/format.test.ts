import {describe, expect, it} from 'vitest';

import {
    EMPTY_VALUE,
    formatAmount,
    formatCountdown,
    formatDate,
    formatDateTime,
    formatDelta,
    formatDeliveryWindow,
    formatIban,
    formatKpi,
    formatMoney,
    formatMoneyWithBasis,
    formatNip,
    formatPercent,
    formatPostalCode,
    formatQuantity,
    formatRelative,
    formatTime,
    formatUnitPrice,
    formatVat,
    formatWeekdayDate,
    intlLocale,
} from './format';

// Intl uses NBSP (U+00A0) as group separator / before units; normalise for readable assertions.
const n = (s: string) => s.replace(/[\u00a0\u202f]/g, ' ');

// 2026-11-16 10:00 Europe/Warsaw (CET, UTC+1)
const MORNING = '2026-11-16T09:00:00Z';
const NOON = '2026-11-16T11:00:00Z';

describe('locale', () => {
    it('defaults to pl-PL when i18n is not initialised', () => {
        expect(intlLocale()).toBe('pl-PL');
    });
});

describe('money', () => {
    it('formats decimal strings without float math', () => {
        expect(n(formatMoney('12345.67'))).toBe('12 345,67 zł');
        expect(n(formatMoney('1234.56'))).toBe('1 234,56 zł');
        expect(n(formatMoney('0.1'))).toBe('0,10 zł');
        // beyond Number.MAX_SAFE_INTEGER — stays exact because the string is formatted as a decimal
        expect(n(formatMoney('12345678901234567.89'))).toBe('12 345 678 901 234 567,89 zł');
    });

    it('uses a true minus sign and accepts numbers for legacy callers', () => {
        expect(n(formatMoney('-12.5'))).toBe('−12,50 zł');
        expect(n(formatMoney(18.5))).toBe('18,50 zł');
    });

    it('returns an em dash for missing or invalid input', () => {
        expect(formatMoney(null)).toBe(EMPTY_VALUE);
        expect(formatMoney(undefined)).toBe(EMPTY_VALUE);
        expect(formatMoney('abc')).toBe(EMPTY_VALUE);
    });

    it('formats net/gross, VAT and unit price labels', () => {
        expect(n(formatMoneyWithBasis('18.50', 'net'))).toBe('18,50 zł netto');
        expect(n(formatMoneyWithBasis('22.76', 'gross'))).toBe('22,76 zł brutto');
        expect(n(formatMoneyWithBasis('22.76', 'gross', {lng: 'en'}))).toMatch(/gross$/);
        expect(n(formatVat(23, '4.26'))).toBe('VAT 23 %: 4,26 zł');
        expect(n(formatUnitPrice('17.20'))).toBe('17,20 zł / szt.');
        expect(n(formatAmount('1234.5'))).toBe('1234,50');
    });

    it('can trim whole-number zeros', () => {
        expect(n(formatMoney('17.00', {trimZeros: true}))).toBe('17 zł');
        expect(n(formatMoney('17.20', {trimZeros: true}))).toBe('17,20 zł');
    });
});

describe('numbers', () => {
    it('formats quantities with grouping and unit', () => {
        expect(n(formatQuantity(1240))).toBe('1 240 szt.');
        expect(n(formatQuantity('12.4', 'LDM'))).toBe('12,4 LDM');
        expect(n(formatQuantity(850, 'kg'))).toBe('850 kg');
    });

    it('formats deltas with sign except zero', () => {
        expect(n(formatDelta(4.7))).toBe('+4,7 %');
        expect(n(formatDelta(-2.1))).toBe('−2,1 %');
        expect(n(formatDelta(0))).toBe('0 %');
    });

    it('formats percent from fractions', () => {
        expect(n(formatPercent(0.125))).toBe('12,5%');
    });

    it('renders null KPIs as an em dash, never 0', () => {
        expect(formatKpi(null)).toBe('—');
        expect(formatKpi(undefined)).toBe('—');
        expect(formatKpi(0)).toBe('0');
        expect(n(formatKpi('1520.00', v => formatMoney(v)))).toBe('1 520,00 zł');
    });
});

describe('dates (Europe/Warsaw)', () => {
    it('formats date, weekday date, time and datetime', () => {
        expect(formatDate('2026-11-15T13:00:00Z')).toBe('15.11.2026');
        expect(formatWeekdayDate(MORNING)).toBe('pon., 16 lis 2026');
        expect(formatTime('2026-11-15T13:00:00Z')).toBe('14:00');
        expect(formatDateTime('2026-11-15T13:00:00Z')).toBe('15.11.2026, 14:00');
    });

    it('applies the Warsaw zone across midnight UTC', () => {
        expect(formatDate('2026-11-15T23:30:00Z')).toBe('16.11.2026');
    });

    it('formats a delivery window with an en dash', () => {
        expect(formatDeliveryWindow(MORNING, NOON)).toBe('16.11, 10:00–12:00');
    });

    it('formats relative time', () => {
        const now = new Date(MORNING);
        expect(n(formatRelative(new Date(now.getTime() + 2 * 3600_000), {now}))).toBe('za 2 godz.');
        expect(n(formatRelative(new Date(now.getTime() - 3 * 60_000), {now}))).toBe('3 min temu');
        expect(formatRelative(new Date(now.getTime() + 24 * 3600_000), {now})).toBe('jutro');
    });

    it('formats countdowns', () => {
        expect(formatCountdown((3 * 3600 + 12 * 60 + 45) * 1000)).toBe('Zostało 03:12:45');
        expect(formatCountdown((2 * 86400 + 4 * 3600) * 1000)).toBe('Zostało 2 dni 4 godz.');
        expect(formatCountdown(0)).toBe('Czas minął');
        expect(formatCountdown(5000, {prefix: false})).toBe('00:00:05');
    });

    it('returns an em dash for invalid dates', () => {
        expect(formatDate(null)).toBe('—');
        expect(formatDate('not a date')).toBe('—');
    });
});

describe('identifiers', () => {
    it('formats NIP', () => {
        expect(formatNip('8512345678')).toBe('851-234-56-78');
        expect(formatNip('851-234-56-78')).toBe('851-234-56-78');
        expect(formatNip('123')).toBe('123');
    });

    it('formats IBAN in groups of four', () => {
        expect(formatIban('PL61109010140000071219812874')).toBe('PL61 1090 1014 0000 0712 1981 2874');
        expect(formatIban('pl61 1090 10140000071219812874')).toBe('PL61 1090 1014 0000 0712 1981 2874');
    });

    it('formats postal codes', () => {
        expect(formatPostalCode('70001')).toBe('70-001');
    });
});
