/** Polish IBAN helpers for SCR-802 / DLG-801 (format hint "Format poprawny · mBank S.A."). */

export const normalizeIban = (value: string): string => value.replace(/\s+/g, '').toUpperCase();

/** `PL` + 26 digits with a valid ISO 13616 mod-97 checksum. */
export function isValidPlIban(value: string): boolean {
  const iban = normalizeIban(value);
  if (!/^PL\d{26}$/.test(iban)) return false;
  // Move "PL" + check digits to the end, letters → numbers (P = 25, L = 21).
  const rearranged = `${iban.slice(4)}2521${iban.slice(2, 4)}`;
  let remainder = 0;
  for (const digit of rearranged) remainder = (remainder * 10 + Number(digit)) % 97;
  return remainder === 1;
}

/** Bank by the first 4 digits of the sort code (numer rozliczeniowy). */
const BANKS: Record<string, string> = {
  '1010': 'Narodowy Bank Polski',
  '1020': 'PKO Bank Polski',
  '1050': 'ING Bank Śląski',
  '1090': 'Santander Bank Polska',
  '1140': 'mBank S.A.',
  '1160': 'Bank Millennium',
  '1240': 'Bank Pekao S.A.',
  '1600': 'BNP Paribas Bank Polska',
  '2490': 'Alior Bank',
};

export function bankNameFromIban(value: string): string | null {
  const iban = normalizeIban(value);
  return BANKS[iban.slice(4, 8)] ?? null;
}
