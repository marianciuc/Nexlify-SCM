import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';

import { fixtureResponse } from '@/api/fixture-store';
import { fixturesEnabled } from '@/api/fixtures-mode';
import { http, httpBlob, isApiError, newIdempotencyKey } from '@/api/http';
import { queryKeys } from '@/api/query-keys';
import { useTenantId } from '@/api/tenant';

import { invalidateProductScreens } from './products';

// ================================================================ Import stanów otwarcia (SCR-322)
// `integration` service: `POST /api/v1/imports/opening-stock/{validate,apply}`, `GET .../template`,
// `GET /api/v1/imports[/{id}]` for the history (OpeningStockController, ImportController).
// Roles: COMPANY_ADMIN and WAREHOUSE_SUPERVISOR; the job LIST is COMPANY_ADMIN only, a supervisor reads one job by id.

/** Limits of the service (rows, characters per cell, megabytes of cell text). */
export const OPENING_MAX_ROWS = 5000;
export const OPENING_MAX_CELL = 1024;
/** `importing.max-bytes` of the integration service (10 MiB); a bigger file is answered 413 IMPORT_FILE_TOO_LARGE. */
export const OPENING_MAX_FILE_BYTES = 10 * 1024 * 1024;

/** The twelve columns of the file, in the order of the template. */
export const OPENING_COLUMNS = [
  'sku',
  'name',
  'gtin',
  'unit',
  'vat',
  'group',
  'warehouse',
  'location',
  'quantity',
  'unit_cost',
  'batch_no',
  'expiry',
] as const;

/** `OpeningStockDtos.FileInput`: CSV as `content` (text) or `contentBase64` (+ `encoding`), XLSX as `contentBase64`. */
export interface OpeningFileInput {
  fileName: string;
  content?: string;
  contentBase64?: string;
  encoding?: string;
  idempotencyKey?: string;
}

/** `OpeningStockDtos.Issue`: `rowNo` 0 = the file as a whole (plan limit, headers). */
export interface OpeningIssue {
  rowNo: number;
  column: string | null;
  code: string;
  message: string;
}

/** `OpeningStockDtos.Report`; `documentNumbers` are the PW created, one per warehouse. */
export interface OpeningReport {
  valid: boolean;
  productsToCreate: number;
  productsExisting: number;
  stockLines: number;
  documentNumbers: string[];
  issues: OpeningIssue[];
  /** The list of issues is cut at 500. */
  truncated: boolean;
}

/** `OpeningStockDtos.ApplyResult`; a file with issues answers 422 with the bare report instead. */
export interface OpeningApplyResult {
  jobId: string;
  fileName: string;
  status: string;
  createdAt: string;
  report: OpeningReport;
}

/** `ImportDtos.ImportJob` (the fields the history uses); `result` is the stored report of an OPENING_STOCK job. */
export interface OpeningJob {
  id: string;
  fileName: string;
  kind: string;
  createdAt: string;
  status: string;
  totalRows: number | null;
  created: number;
  updated: number;
  /** E-mail (else user id) of who applied the import; null for jobs from before it was recorded. */
  createdBy: string | null;
  result: OpeningReport | null;
}

const BASE = '/api/v1/imports';

// ---------------------------------------------------------------- file → request

const isXlsx = (name: string) => /\.xlsx$/i.test(name);

function toBase64(bytes: Uint8Array): string {
  let binary = '';
  const chunk = 0x8000;
  for (let i = 0; i < bytes.length; i += chunk) {
    binary += String.fromCharCode(...bytes.subarray(i, i + chunk));
  }
  return btoa(binary);
}

async function bytesOf(file: Blob): Promise<Uint8Array> {
  if (typeof file.arrayBuffer === 'function') return new Uint8Array(await file.arrayBuffer());
  return new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onload = () => resolve(new Uint8Array(reader.result as ArrayBuffer));
    reader.onerror = () => reject(reader.error);
    reader.readAsArrayBuffer(file);
  });
}

/**
 * `.xlsx` goes as `contentBase64`; `.csv` goes as text. A CSV that is not UTF-8 (a Polish Excel export is often
 * windows-1250) would turn into garbage as text, so it goes as base64 with its `encoding`.
 */
export async function openingFileInput(
  file: Pick<File, 'name'> & Blob
): Promise<Omit<OpeningFileInput, 'idempotencyKey'>> {
  const bytes = await bytesOf(file);
  if (isXlsx(file.name)) return { fileName: file.name, contentBase64: toBase64(bytes) };
  try {
    return { fileName: file.name, content: new TextDecoder('utf-8', { fatal: true }).decode(bytes) };
  } catch {
    return { fileName: file.name, contentBase64: toBase64(bytes), encoding: 'windows-1250' };
  }
}

/** A key the server accepts (`[A-Za-z0-9._:-]{1,128}`); a UUID is one. Only the fallback of `openingKeyOf`. */
export const newOpeningKey = () => `os-${newIdempotencyKey()}`;

/**
 * The idempotency key of a file's apply: `os-` + SHA-256 (hex) of its bytes, so the same file gives the same key after
 * a page reload and the server cannot post it twice. Without `crypto.subtle` (an insecure context) a random key is taken.
 */
export async function openingKeyOf(file: Blob): Promise<string> {
  const subtle = typeof crypto !== 'undefined' ? crypto.subtle : undefined;
  if (!subtle) return newOpeningKey();
  const digest = await subtle.digest('SHA-256', await bytesOf(file));
  return `os-${Array.from(new Uint8Array(digest), b => b.toString(16).padStart(2, '0')).join('')}`;
}

// ---------------------------------------------------------------- fixtures (demo mode)

function fixtureReport(input: OpeningFileInput): OpeningReport {
  const text = input.content ?? '';
  const lines = text.split(/\r?\n/).filter(line => line.trim() !== '');
  const rows = lines.slice(1);
  const issues: OpeningIssue[] = [];
  rows.forEach((line, index) => {
    const cells = line.split(';');
    const quantity = cells[8]?.trim() ?? '';
    if (quantity !== '' && !/^\d+$/.test(quantity)) {
      issues.push({
        rowNo: index + 2,
        column: 'quantity',
        code: 'INVALID_NUMBER',
        message: `„${quantity}” nie jest liczbą całkowitą. Wpisz liczbę bez separatorów, np. 1000.`,
      });
    }
  });
  return {
    valid: issues.length === 0,
    productsToCreate: rows.length,
    productsExisting: 0,
    stockLines: rows.length,
    documentNumbers: issues.length === 0 && rows.length > 0 ? ['PW/DEMO/2026/12/0001'] : [],
    issues,
    truncated: false,
  };
}

let fixtureJobs: OpeningJob[] = [];
export const resetOpeningFixtures = () => {
  fixtureJobs = [];
};

// ---------------------------------------------------------------- API

/**
 * 200 → the report; 422 carries the same report as its body (not a problem document), which `http` raises as an
 * ApiError whose `extra` holds the report fields.
 */
export function reportOfError(error: unknown): OpeningReport | null {
  if (!isApiError(error) || error.status !== 422) return null;
  const extra = error.extra as Partial<OpeningReport>;
  if (typeof extra.valid !== 'boolean' || !Array.isArray(extra.issues)) return null;
  return {
    valid: extra.valid,
    productsToCreate: extra.productsToCreate ?? 0,
    productsExisting: extra.productsExisting ?? 0,
    stockLines: extra.stockLines ?? 0,
    documentNumbers: extra.documentNumbers ?? [],
    issues: extra.issues,
    truncated: Boolean(extra.truncated),
  };
}

/** Dry run: nothing is stored. Issues are a normal answer, not an error. */
export function useValidateOpeningMutation() {
  return useMutation({
    mutationFn: async (input: OpeningFileInput): Promise<OpeningReport> => {
      if (fixturesEnabled()) return fixtureResponse(() => fixtureReport(input));
      try {
        return await http<OpeningReport>(`${BASE}/opening-stock/validate`, { method: 'POST', body: input });
      } catch (error) {
        const report = reportOfError(error);
        if (report) return report;
        throw error;
      }
    },
  });
}

export interface ApplyOpeningInput {
  file: OpeningFileInput;
  /** One key per selected file: keep it for retries of the same file, take a new one when the file changes. */
  idempotencyKey: string;
}

export type ApplyOpeningOutcome =
  | { applied: true; result: OpeningApplyResult }
  | { applied: false; report: OpeningReport };

const JOBS_KEY_PREFIX = 'nexlify.openingJobs.';

/** Ids of the imports this browser applied: a supervisor cannot list jobs, but can read one by id. */
export function rememberedJobIds(userId: string | undefined): string[] {
  try {
    const raw = window.localStorage.getItem(`${JOBS_KEY_PREFIX}${userId ?? ''}`);
    const parsed: unknown = raw ? JSON.parse(raw) : [];
    return Array.isArray(parsed) ? parsed.filter((id): id is string => typeof id === 'string') : [];
  } catch {
    return [];
  }
}

function rememberJobId(userId: string | undefined, id: string) {
  try {
    const next = [id, ...rememberedJobIds(userId).filter(known => known !== id)].slice(0, 50);
    window.localStorage.setItem(`${JOBS_KEY_PREFIX}${userId ?? ''}`, JSON.stringify(next));
  } catch {
    // storage unavailable: the history of a supervisor just stays empty
  }
}

/** Applies the file. A valid file posts products and one PW per warehouse (about 20 s for 5 000 rows). */
export function useApplyOpeningMutation(userId?: string) {
  const queryClient = useQueryClient();
  const tenant = useTenantId();
  return useMutation({
    mutationFn: async ({ file, idempotencyKey }: ApplyOpeningInput): Promise<ApplyOpeningOutcome> => {
      if (fixturesEnabled()) {
        return fixtureResponse(() => {
          const report = fixtureReport(file);
          if (!report.valid) return { applied: false, report };
          const job: OpeningJob = {
            id: String(fixtureJobs.length + 1),
            fileName: file.fileName,
            kind: 'OPENING_STOCK',
            createdAt: new Date().toISOString(),
            status: 'COMPLETED',
            totalRows: report.stockLines,
            created: report.productsToCreate,
            updated: report.productsExisting,
            createdBy: 'demo@nexlify.example',
            result: report,
          };
          fixtureJobs = [job, ...fixtureJobs];
          rememberJobId(userId, job.id);
          return {
            applied: true,
            result: { jobId: job.id, fileName: job.fileName, status: job.status, createdAt: job.createdAt, report },
          };
        });
      }
      try {
        const result = await http<OpeningApplyResult>(`${BASE}/opening-stock/apply`, {
          method: 'POST',
          body: { ...file, idempotencyKey },
          idempotencyKey,
        });
        rememberJobId(userId, result.jobId);
        return { applied: true, result };
      } catch (error) {
        const report = reportOfError(error);
        if (report) return { applied: false, report };
        throw error;
      }
    },
    // products, stock, batches and documents all changed
    onSettled: () =>
      Promise.all([
        queryClient.invalidateQueries({ queryKey: queryKeys.warehouse.openingStock(tenant) }),
        invalidateProductScreens(queryClient, tenant),
      ]),
  });
}

/** The error codes after which repeating the apply with the same key is the right move. */
export const isRetryableApply = (error: unknown) =>
  isApiError(error) && (error.status === 0 || error.status >= 500);

/** `COMPANY_ADMIN`: all jobs of the company, OPENING_STOCK ones only. */
export function useOpeningJobsQuery(enabled: boolean) {
  const tenant = useTenantId();
  return useQuery({
    enabled,
    queryKey: [...queryKeys.warehouse.openingStock(tenant), 'list'],
    queryFn: async (): Promise<OpeningJob[]> => {
      if (fixturesEnabled()) return fixtureResponse(() => fixtureJobs);
      const jobs = await http<OpeningJob[]>(BASE);
      return jobs.filter(job => job.kind === 'OPENING_STOCK');
    },
  });
}

/** `WAREHOUSE_SUPERVISOR`: the jobs this browser applied, read one by one (`GET /imports/{id}` allows OPENING_STOCK). */
export function useOpeningJobsByIdQuery(ids: string[], enabled: boolean) {
  const tenant = useTenantId();
  return useQuery({
    enabled: enabled && ids.length > 0,
    queryKey: [...queryKeys.warehouse.openingStock(tenant), 'by-id', ids],
    queryFn: async (): Promise<OpeningJob[]> => {
      if (fixturesEnabled()) return fixtureResponse(() => fixtureJobs.filter(job => ids.includes(job.id)));
      const settled = await Promise.allSettled(ids.map(id => http<OpeningJob>(`${BASE}/${encodeURIComponent(id)}`)));
      return settled.flatMap(r => (r.status === 'fulfilled' && r.value.kind === 'OPENING_STOCK' ? [r.value] : []));
    },
  });
}

/** `GET /imports/opening-stock/template?format=csv|xlsx`. */
export async function downloadOpeningTemplate(format: 'csv' | 'xlsx'): Promise<Blob> {
  if (fixturesEnabled()) {
    return new Blob([`${OPENING_COLUMNS.join(';')}\n`], { type: 'text/csv' });
  }
  return httpBlob(`${BASE}/opening-stock/template`, { query: { format } });
}
