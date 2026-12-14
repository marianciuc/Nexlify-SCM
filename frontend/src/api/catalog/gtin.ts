/** GTIN-8/12/13/14 check digit (GS1 mod 10). Spaces are ignored. */
export function isValidGtin(raw: string): boolean {
  const code = raw.replace(/\s+/g, '');
  if (!/^(\d{8}|\d{12}|\d{13}|\d{14})$/.test(code)) return false;
  const digits = code.split('').map(Number);
  const check = digits.pop()!;
  // Weights 3,1,3,… counted from the digit next to the check digit.
  const sum = digits.reverse().reduce((acc, digit, i) => acc + digit * (i % 2 === 0 ? 3 : 1), 0);
  return (10 - (sum % 10)) % 10 === check;
}

export const normalizeGtin = (raw: string) => raw.replace(/\s+/g, '');
