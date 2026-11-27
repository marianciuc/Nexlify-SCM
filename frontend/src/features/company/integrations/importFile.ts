/** True when the text is an EDIFACT interchange (service string advice UNA or interchange header UNB first). */
export const isEdifact = (text: string) => /^\uFEFF?\s*(UNA|UNB[^A-Za-z0-9])/.test(text);

/**
 * Rows the import job will have: CSV lines minus the header, or one per EDIFACT message (UNH…UNT = one order
 * draft, svc-integration note 24 §5.4). `null` when the count cannot be read from the text (JSON, XLSX).
 */
export function estimateImportRows(fileName: string, text: string): number | null {
  if (isEdifact(text)) return text.match(/(^|[^A-Za-z0-9])UNH[^A-Za-z0-9]/g)?.length ?? 0;
  if (/\.csv$/i.test(fileName)) return Math.max(0, text.split(/\r?\n/).filter((line) => line.trim()).length - 1);
  return null;
}
