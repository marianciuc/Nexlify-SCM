const NIP_WEIGHTS = [6, 5, 7, 2, 3, 4, 5, 6, 7];

/** Digits only ("779-243-34-21" → "7792433421"); a leading "PL" is dropped. */
export function normalizeNip(value: string): string {
  return value.replace(/^\s*PL/i, '').replace(/\D/g, '');
}

/** Polish NIP: 10 digits, the last one is the mod-11 checksum of the first nine (85 §5 TAX_ID_INVALID). */
export function isValidNip(value: string): boolean {
  const nip = normalizeNip(value);
  if (!/^\d{10}$/.test(nip)) return false;
  const sum = NIP_WEIGHTS.reduce((acc, weight, i) => acc + weight * Number(nip[i]), 0) % 11;
  return sum !== 10 && sum === Number(nip[9]);
}
