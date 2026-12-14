import type { MasterProduct } from '@/api/catalog/offers-types';
import { parseDecimalInput } from '@/api/rfq';

export type CsvRowStatus = 'MATCHED' | 'DESCRIPTIVE' | 'NO_QUANTITY' | 'NO_NAME';

export interface CsvImportRow {
  /** 1-based row number in the file (without the header). */
  row: number;
  name: string;
  quantity: number | null;
  /** Raw quantity cell when it is not a number ("?"). */
  rawQuantity: string;
  targetPrice: string | null;
  product: MasterProduct | null;
  status: CsvRowStatus;
}

export const CSV_TEMPLATE_HEADER = ['nazwa', 'ilosc', 'cena_docelowa_netto'] as const;
export const CSV_TEMPLATE_ROWS = [
  ['Folia stretch 23mic 500mm', 400, '16,90'],
  ['Tasma pakowa brazowa 48mm x 66m', 720, '2,40'],
  ['Narozniki 50x50', 3000, '0,40'],
] as const;

const normalize = (value: string) =>
  value
    .toLowerCase()
    .replace(/ł/g, 'l')
    .normalize('NFD')
    .replace(/[̀-ͯ]/g, '')
    .replace(/×/g, 'x');

const tokens = (value: string) => normalize(value).split(/[^a-z0-9]+/).filter((token) => token.length >= 2);

/** Share of the file's words found in the product name (digits+unit tokens such as `500mm` match without spaces). */
function similarity(name: string, product: MasterProduct): number {
  const words = tokens(name);
  if (!words.length) return 0;
  const productName = normalize(product.name);
  const productWords = new Set(tokens(product.name));
  const compact = productName.replace(/[^a-z0-9]+/g, '');
  const hits = words.filter((word) => productWords.has(word) || (/\d/.test(word) && compact.includes(word))).length;
  return hits / words.length;
}

/** Best catalog match for a free-text name, or null (→ descriptive line). */
export function matchCatalogProduct(name: string, products: ReadonlyArray<MasterProduct>): MasterProduct | null {
  let best: MasterProduct | null = null;
  let bestScore = 0;
  for (const product of products) {
    if (product.status === 'MERGED') continue;
    const score = similarity(name, product);
    if (score > bestScore) {
      best = product;
      bestScore = score;
    }
  }
  return bestScore >= 0.6 ? best : null;
}

/**
 * Parses the import file (`nazwa;ilosc;cena_docelowa_netto`, `;` or `,` separated, optional header and BOM)
 * and matches every row with the catalog. Rows without a quantity are errors and are skipped on import.
 */
export function parseRfqCsv(text: string, products: ReadonlyArray<MasterProduct>): CsvImportRow[] {
  const BOM = String.fromCharCode(0xfeff);
  const lines = (text.startsWith(BOM) ? text.slice(1) : text)
    .split(/\r?\n/)
    .map((line) => line.trim())
    .filter(Boolean);
  if (!lines.length) return [];
  const separator = lines[0]!.includes(';') ? ';' : ',';
  const cells = (line: string) => line.split(separator).map((cell) => cell.trim().replace(/^"|"$/g, ''));
  const hasHeader = /nazwa|name|produkt/i.test(cells(lines[0]!)[0] ?? '');
  return (hasHeader ? lines.slice(1) : lines).map((line, index) => {
    const [name = '', rawQuantity = '', rawPrice = ''] = cells(line);
    const quantityValue = Number(rawQuantity.replace(/\s+/g, ''));
    const quantity = rawQuantity && Number.isInteger(quantityValue) && quantityValue > 0 ? quantityValue : null;
    const product = name ? matchCatalogProduct(name, products) : null;
    const status: CsvRowStatus = !name ? 'NO_NAME' : quantity === null ? 'NO_QUANTITY' : product ? 'MATCHED' : 'DESCRIPTIVE';
    return { row: index + 1, name, quantity, rawQuantity, targetPrice: rawPrice ? parseDecimalInput(rawPrice) : null, product, status };
  });
}

export const importableRows = (rows: ReadonlyArray<CsvImportRow>) => rows.filter((row) => row.status === 'MATCHED' || row.status === 'DESCRIPTIVE');
