/**
 * KYB document files (users `KybDocumentsController`, vault 37 §7): the company admin downloads its own file
 * (`GET /api/v1/companies/me/verification/documents/{type}/file`), the verification officer a case document
 * (`GET /api/v1/verification/cases/{caseId}/documents/{documentId}`, logged per view). Live mode only: fixtures
 * carry no bytes.
 */
import { useQuery } from '@tanstack/react-query';
import * as React from 'react';

import { fixturesEnabled } from '@/api/fixtures-mode';
import { httpBlob, isApiError } from '@/api/http';

import type { CompanyDocumentType } from './types';

function save(blob: Blob, fileName: string) {
  const url = URL.createObjectURL(blob);
  const link = document.createElement('a');
  link.href = url;
  link.download = fileName;
  link.click();
  setTimeout(() => URL.revokeObjectURL(url), 10_000);
}

export function companyDocumentPath(type: CompanyDocumentType): string {
  return `/api/v1/companies/me/verification/documents/${encodeURIComponent(type)}/file`;
}

export function caseDocumentPath(caseId: string, documentId: string): string {
  return `/api/v1/verification/cases/${encodeURIComponent(caseId)}/documents/${encodeURIComponent(documentId)}`;
}

/** Saves the company's own stored document. */
export async function downloadCompanyDocument(type: CompanyDocumentType, fileName: string): Promise<void> {
  save(await httpBlob(companyDocumentPath(type)), fileName);
}

export interface DocumentFile {
  /** `blob:` URL of the file, `null` while loading, on error, when disabled or in fixture mode. */
  src: string | null;
  loading: boolean;
  error: { correlationId?: string | null } | null;
  download: (() => void) | undefined;
}

/** Officer preview of a case document (PDF / image in DLG-010). */
export function useCaseDocumentFile(caseId: string | undefined, documentId: string | undefined, fileName: string | undefined): DocumentFile {
  const enabled = Boolean(caseId && documentId) && !fixturesEnabled();
  const query = useQuery<Blob>({
    queryKey: ['platform', 'kyb-document', caseId, documentId],
    queryFn: () => httpBlob(caseDocumentPath(caseId!, documentId!)),
    enabled,
    staleTime: 60_000,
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
    download: blob ? () => save(blob, fileName || 'document') : undefined,
  };
}
