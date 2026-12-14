/**
 * Invoice PDF for DLG-010 (`GET /api/v1/billing/invoices/{invoiceId}/pdf`, billing `InvoiceController#pdf`). The
 * invoice reference is its number (`FV/2026/11/00127`, URL-encoded) or its UUID. Live mode only: fixtures have no
 * PDF, the dialog then shows its HTML preview.
 */
import { useQuery } from '@tanstack/react-query';
import * as React from 'react';

import { fixturesEnabled } from '@/api/fixtures-mode';
import { httpBlob, isApiError } from '@/api/http';

export interface InvoicePdf {
  /** `blob:` URL of the PDF, `null` while loading, on error or in fixture mode. */
  src: string | null;
  loading: boolean;
  error: { correlationId?: string | null } | null;
}

export function useInvoicePdf(invoiceRef: string | null | undefined): InvoicePdf {
  const enabled = Boolean(invoiceRef) && !fixturesEnabled();
  const query = useQuery<Blob>({
    queryKey: ['billing', 'invoice-pdf', invoiceRef],
    queryFn: () => httpBlob(`/api/v1/billing/invoices/${encodeURIComponent(invoiceRef!)}/pdf`, { headers: { Accept: 'application/pdf' } }),
    enabled,
    staleTime: 5 * 60_000,
    retry: false,
  });
  const blob = enabled ? query.data : undefined;
  const [src, setSrc] = React.useState<string | null>(null);
  React.useEffect(() => {
    if (!blob) {
      setSrc(null);
      return;
    }
    const url = URL.createObjectURL(blob);
    setSrc(url);
    return () => URL.revokeObjectURL(url);
  }, [blob]);
  return {
    src,
    loading: enabled && query.isPending,
    error: enabled && query.error ? { correlationId: isApiError(query.error) ? query.error.correlationId : null } : null,
  };
}

/** Fetches the invoice PDF and saves it (`FV-2026-11-00127.pdf`). */
export async function downloadInvoicePdf(invoiceRef: string): Promise<void> {
  const blob = await httpBlob(`/api/v1/billing/invoices/${encodeURIComponent(invoiceRef)}/pdf`, { headers: { Accept: 'application/pdf' } });
  const url = URL.createObjectURL(blob);
  const link = document.createElement('a');
  link.href = url;
  link.download = `${invoiceRef.replace(/\//g, '-')}.pdf`;
  link.click();
  setTimeout(() => URL.revokeObjectURL(url), 10_000);
}
