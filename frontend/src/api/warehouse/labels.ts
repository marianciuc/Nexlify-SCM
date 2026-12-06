import { useMutation } from '@tanstack/react-query';

import { fixturesEnabled } from '@/api/fixtures-mode';
import { ApiError, httpBlob } from '@/api/http';

// ================================================================ Etykiety kodów kreskowych (PDF)
// `POST /api/v1/inventory/labels/{products,locations,batches}` (LabelController, roles PRODUCT_READ).
// The answer is `application/pdf`; more than 2000 labels, an unknown id or a document that is not a posted PZ is
// 400 `VALIDATION_FAILED` / 404 with a ProblemDetail.

export type LabelFormat = 'A4_3X7' | 'SINGLE_60X40';
export const LABEL_FORMATS: LabelFormat[] = ['A4_3X7', 'SINGLE_60X40'];
/** The API refuses more labels than this in one request (400 VALIDATION_FAILED). */
export const MAX_LABELS = 2000;

/** LINE = one label per document line, UNIT = one per unit of the line quantity. */
export type LabelsPer = 'LINE' | 'UNIT';

export type LabelRequest =
  | { kind: 'products'; format: LabelFormat; items: Array<{ productId: string; copies: number }> }
  | { kind: 'productsOfDocument'; format: LabelFormat; documentId: string; per: LabelsPer }
  | { kind: 'locations'; format: LabelFormat; items: Array<{ locationId: string; copies: number }> }
  | { kind: 'batches'; format: LabelFormat; items: Array<{ batchId: string; copies: number }> };

const BASE = '/api/v1/inventory/labels';

/** Request path and JSON body of a label request, exactly as the Java records `LabelDtos` take them. */
export function labelRequestWire(request: LabelRequest): { path: string; body: Record<string, unknown> } {
  switch (request.kind) {
    case 'products':
      return { path: `${BASE}/products`, body: { format: request.format, items: request.items } };
    case 'productsOfDocument':
      return {
        path: `${BASE}/products`,
        body: { format: request.format, documentId: request.documentId, per: request.per },
      };
    case 'locations':
      return { path: `${BASE}/locations`, body: { format: request.format, items: request.items } };
    case 'batches':
      return { path: `${BASE}/batches`, body: { format: request.format, items: request.items } };
  }
}

/** Total number of labels a request asks for (by items); a by-document request is counted by the server. */
export function labelCount(request: LabelRequest): number | null {
  return request.kind === 'productsOfDocument'
    ? null
    : request.items.reduce((sum, item) => sum + item.copies, 0);
}

/** A minimal, valid one-page PDF served in fixture mode (no server renders labels there). */
function fixturePdf(): Blob {
  const objects = [
    '<< /Type /Catalog /Pages 2 0 R >>',
    '<< /Type /Pages /Kids [3 0 R] /Count 1 >>',
    '<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Contents 4 0 R /Resources << /Font << /F1 5 0 R >> >> >>',
    '<< /Length 44 >>\nstream\nBT /F1 18 Tf 72 760 Td (Etykiety - demo) Tj ET\nendstream',
    '<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>',
  ];
  let body = '%PDF-1.4\n';
  const offsets: number[] = [];
  objects.forEach((object, index) => {
    offsets.push(body.length);
    body += `${index + 1} 0 obj\n${object}\nendobj\n`;
  });
  const xref = body.length;
  body += `xref\n0 ${objects.length + 1}\n0000000000 65535 f \n`;
  body += offsets.map(offset => `${String(offset).padStart(10, '0')} 00000 n \n`).join('');
  body += `trailer\n<< /Size ${objects.length + 1} /Root 1 0 R >>\nstartxref\n${xref}\n%%EOF\n`;
  return new Blob([body], { type: 'application/pdf' });
}

/** Renders the labels and returns the PDF; the caller opens or downloads it. */
export function useLabelsMutation() {
  return useMutation({
    mutationFn: async (request: LabelRequest): Promise<Blob> => {
      const count = labelCount(request);
      if (count !== null && count > MAX_LABELS) {
        throw new ApiError({
          status: 400,
          code: 'VALIDATION_FAILED',
          detail: `At most ${MAX_LABELS} labels per request`,
        });
      }
      if (fixturesEnabled()) return fixturePdf();
      const { path, body } = labelRequestWire(request);
      return httpBlob(path, { method: 'POST', body, headers: { Accept: 'application/pdf' } });
    },
  });
}
