/**
 * Client-side CSV export ("Eksportuj CSV" on list screens): `;` separator and a UTF-8 BOM so Excel (pl-PL)
 * opens Polish characters and decimal commas correctly.
 */
export type CsvCell = string | number | null | undefined;

const escapeCell = (value: CsvCell): string => {
  const text = value === null || value === undefined ? '' : String(value);
  return /[";\n\r]/.test(text) ? `"${text.replace(/"/g, '""')}"` : text;
};

export function toCsv(header: ReadonlyArray<string>, rows: ReadonlyArray<ReadonlyArray<CsvCell>>): string {
  return [header, ...rows].map((row) => row.map(escapeCell).join(';')).join('\r\n');
}

export function downloadCsv(fileName: string, header: ReadonlyArray<string>, rows: ReadonlyArray<ReadonlyArray<CsvCell>>): void {
  const blob = new Blob(['﻿', toCsv(header, rows)], { type: 'text/csv;charset=utf-8' });
  const url = URL.createObjectURL(blob);
  const link = document.createElement('a');
  link.href = url;
  link.download = fileName;
  document.body.appendChild(link);
  link.click();
  link.remove();
  URL.revokeObjectURL(url);
}
