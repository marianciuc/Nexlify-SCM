/** Generated export file (integration `ExportController#file`, `GET /api/v1/exports/{id}/file`): CSV or XLSX. */
import { httpBlob } from '@/api/http';

import type { ExportJob } from './types';

export async function downloadExportFile(job: Pick<ExportJob, 'id' | 'fileName'>): Promise<void> {
  const blob = await httpBlob(`/api/v1/exports/${encodeURIComponent(job.id)}/file`);
  const url = URL.createObjectURL(blob);
  const link = document.createElement('a');
  link.href = url;
  link.download = job.fileName;
  link.click();
  setTimeout(() => URL.revokeObjectURL(url), 10_000);
}
