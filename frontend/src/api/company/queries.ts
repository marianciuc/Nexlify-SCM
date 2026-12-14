import { useMutation, useQuery, useQueryClient, type QueryClient } from '@tanstack/react-query';

import { accountKeys } from '@/api/account/queries';
import { fixtureScenario, isScenario } from '@/api/fixture-scenario';
import { fixtureId, fixtureResponse } from '@/api/fixture-store';
import { fixturesEnabled } from '@/api/fixtures-mode';
import { ApiError, http } from '@/api/http';
import { driversFixtures } from '@/api/logistics/ops-fixtures';
import useAuthStore from '@/service/auth/auth-store';

import {
  BANK_CHECK_MS,
  PLAN_CATALOG_FIXTURE,
  addressesFixtures,
  advanceImportJob,
  applySubscription,
  readPlanUsage,
  readSubscription,
  connectionsFixtures,
  deliveriesFixtures,
  demoIssues,
  employeesFixtures,
  exportsFixtures,
  geocodeFixture,
  importJobsFixtures,
  mappingFixtures,
  profileFixtures,
  readProfile,
  readVerification,
  storeDocument,
  submitVerification,
  webhooksFixtures,
  type StoredImportJob,
} from './fixtures';
import { isValidPlIban, normalizeIban } from './iban';
import type {
  ChangeBankAccountInput,
  ChangeSubscriptionInput,
  CompanyAddress,
  CompanyProfile,
  CompanyRole,
  CompanyVerification,
  SubmitVerificationInput,
  CreateConnectionInput,
  CreateExportInput,
  CreatedConnection,
  Employee,
  ExportJob,
  FieldMapping,
  ImportJob,
  IntegrationConnection,
  RotateKeyInput,
  IntegrationsSummary,
  InviteEmployeeInput,
  PlanCatalog,
  PlanFeatureCode,
  PlanUsage,
  Subscription,
  SaveAddressInput,
  SaveWebhookInput,
  StartImportInput,
  UpdateCompanyProfileInput,
  UploadCompanyDocumentInput,
  Webhook,
  WebhookDelivery,
  WebhookEvent,
  WebhookTestResult,
} from './types';

// TODO(api): svc-users `/api/v1/companies/me*`, `/api/v1/companies/me/users*`, `/locations*` (vault 37, 82 §2.9)
// and svc-integrations `/api/v1/integrations/*`, `/imports/*`, `/webhooks/*`, `/exports/*` (vault 40-Flows/44)
// are documented but not implemented yet — in fixture mode the hooks read and write the in-memory store;
// otherwise they call the documented paths.

export const companyKeys = {
  all: ['company'] as const,
  profile: () => ['company', 'profile'] as const,
  verification: () => ['company', 'verification'] as const,
  employees: () => ['company', 'employees'] as const,
  addresses: () => ['company', 'addresses'] as const,
  connections: () => ['company', 'connections'] as const,
  connection: (id: string) => ['company', 'connections', id] as const,
  summary: () => ['company', 'integrations-summary'] as const,
  imports: (connectionId?: string) => ['company', 'imports', connectionId ?? 'all'] as const,
  importJob: (id: string) => ['company', 'import-job', id] as const,
  mapping: (connectionId: string) => ['company', 'mapping', connectionId] as const,
  webhooks: () => ['company', 'webhooks'] as const,
  deliveries: (webhookId: string) => ['company', 'deliveries', webhookId] as const,
  exports: () => ['company', 'exports'] as const,
  subscription: () => ['company', 'subscription'] as const,
  plans: () => ['plans'] as const,
  planUsage: () => ['company', 'plan-usage'] as const,
};

const apiError = (status: number, code: string, detail = code) =>
  new ApiError({ status, code, detail, correlationId: status >= 500 ? 'c7f2-91ab' : undefined });

/** `?scenario=error` → every list of the workspace fails (X states); `?scenario=empty` → no rows (E states). */
function listScenario<T>(rows: T[]): T[] {
  if (isScenario('error')) throw apiError(500, 'INTERNAL_ERROR');
  return isScenario('empty') ? [] : rows;
}

/** 4xx answers are final (global rule); scenario errors in fixture mode must show at once. */
const queryRetry = (count: number, error: unknown) =>
  !fixturesEnabled() && !(error instanceof ApiError && error.status < 500) && count < 2;

function useInvalidateCompany() {
  const queryClient = useQueryClient();
  return () => queryClient.invalidateQueries({ queryKey: companyKeys.all });
}

// --------------------------------------------------------------------------------------------- profile

export function useCompanyProfileQuery() {
  return useQuery<CompanyProfile>({
    queryKey: companyKeys.profile(),
    queryFn: () => (fixturesEnabled() ? fixtureResponse(readProfile) : http<CompanyProfile>('/api/v1/companies/me/profile')),
    retry: queryRetry,
    // The white-list check of a new IBAN resolves in the background.
    refetchInterval: (query) => (query.state.data?.bank.whitelist === 'CHECKING' ? 3000 : false),
  });
}

/** SCR-802.01 "Zapisz" (422 BILLING_PROFILE_INCOMPLETE, IBAN_INVALID). */
export function useUpdateCompanyProfileMutation() {
  const invalidate = useInvalidateCompany();
  return useMutation({
    mutationFn: (input: UpdateCompanyProfileInput) => {
      if (!fixturesEnabled()) return http<CompanyProfile>('/api/v1/companies/me/profile', { method: 'PUT', body: input });
      return fixtureResponse(() => {
        if (isScenario('ibanInvalid')) throw apiError(422, 'IBAN_INVALID');
        if (isScenario('billingIncomplete') || !input.invoiceEmail.trim() || !input.address.trim() || !input.name.trim()) {
          throw apiError(422, 'BILLING_PROFILE_INCOMPLETE');
        }
        profileFixtures.update(
          () => true,
          (p) => ({ ...p, ...input })
        );
        return readProfile();
      });
    },
    onSuccess: invalidate,
  });
}

/** DLG-801 "Zapisz rachunek": the new IBAN is checked on the VAT white list; sales are paused until then. */
export function useChangeBankAccountMutation() {
  const invalidate = useInvalidateCompany();
  return useMutation({
    mutationFn: (input: ChangeBankAccountInput) => {
      if (!fixturesEnabled()) return http<CompanyProfile>('/api/v1/companies/me/bank-account', { method: 'PUT', body: input });
      return fixtureResponse(() => {
        if (!isValidPlIban(input.iban)) throw apiError(422, 'IBAN_INVALID');
        profileFixtures.update(
          () => true,
          (p) => ({
            ...p,
            bank: { iban: normalizeIban(input.iban), bankName: input.bankName.trim(), whitelist: 'CHECKING' },
            bankCheckUntil: Date.now() + BANK_CHECK_MS,
          })
        );
        return readProfile();
      });
    },
    onSuccess: invalidate,
  });
}

// ---------------------------------------------------------------------------------------- verification

/** Everything that shows the company status: own screens, the shell banner, the operator's queue. */
function invalidateVerification(queryClient: QueryClient) {
  return Promise.all([
    queryClient.invalidateQueries({ queryKey: companyKeys.all }),
    queryClient.invalidateQueries({ queryKey: ['account', 'company-status'] }),
    queryClient.invalidateQueries({ queryKey: ['platform'] }),
  ]);
}

export function useCompanyVerificationQuery() {
  const queryClient = useQueryClient();
  const companyId = useAuthStore((state) => state.userData?.companyId);
  return useQuery<CompanyVerification>({
    queryKey: companyKeys.verification(),
    queryFn: async () => {
      const data = fixturesEnabled()
        ? await fixtureResponse(readVerification)
        : await http<CompanyVerification>('/api/v1/companies/me/verification');
      // The banner under the topbar caches the status for minutes: refresh it when the operator's decision
      // (or a demo scenario) changed the status behind its back.
      const banner = queryClient.getQueryData<{ status?: string }>(accountKeys.companyStatus(companyId));
      if (banner && banner.status !== data.status) void queryClient.invalidateQueries({ queryKey: ['account', 'company-status'] });
      return data;
    },
    retry: queryRetry,
    // Decisions are made in another workspace — always re-read when the screen opens.
    staleTime: 0,
  });
}

/** DLG-802 "Prześlij". */
export function useUploadCompanyDocumentMutation() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (input: UploadCompanyDocumentInput) => {
      if (!fixturesEnabled()) {
        // users stores the bytes (bytea + sha256); the type is checked by file signature (415 DOCUMENT_TYPE_NOT_ALLOWED).
        const form = new FormData();
        form.append('type', input.type);
        form.append('file', input.file, input.file.name);
        return http<CompanyVerification>('/api/v1/companies/me/verification/documents', { method: 'POST', body: form });
      }
      return fixtureResponse(() => {
        storeDocument({ type: input.type, status: 'UPLOADED', fileName: input.file.name, sizeBytes: input.file.size, addedAt: new Date().toISOString() });
        return readVerification();
      }, 600);
    },
    onSuccess: () => invalidateVerification(queryClient),
  });
}

/** DLG-803 "Wyślij" → company PENDING + KYB case for the verification officer (event KybSubmitted). */
export function useSubmitVerificationMutation() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (input: SubmitVerificationInput | void) => {
      const capabilities = input?.capabilities;
      if (!fixturesEnabled()) {
        return http<CompanyVerification>('/api/v1/companies/me/verification/submit', {
          method: 'POST',
          ...(capabilities ? { body: { capabilities } } : {}),
        });
      }
      return fixtureResponse(() => {
        const current = readVerification();
        if (current.status === 'BLOCKED') throw apiError(409, 'COMPANY_BLOCKED');
        const missing = current.documents.some((d) => d.type !== 'BANK_CONFIRMATION' && (d.status === 'MISSING' || d.status === 'REJECTED'));
        if (missing) throw apiError(422, 'KYB_DOCUMENTS_MISSING');
        return submitVerification(capabilities);
      });
    },
    onSuccess: () => invalidateVerification(queryClient),
  });
}

// ------------------------------------------------------------------------------------------- employees

export function useEmployeesQuery() {
  return useQuery<Employee[]>({
    queryKey: companyKeys.employees(),
    queryFn: () =>
      fixturesEnabled() ? fixtureResponse(() => listScenario(employeesFixtures.all())) : http<Employee[]>('/api/v1/companies/me/users'),
    retry: queryRetry,
  });
}

const isAdmin = (e: Employee) => e.status === 'ACTIVE' && e.roles.includes('COMPANY_ADMIN');
/** LAST_ADMIN guard: the company must keep one active COMPANY_ADMIN (82 SCR-804). */
function isLastAdmin(employee: Employee): boolean {
  return isAdmin(employee) && employeesFixtures.all().filter(isAdmin).length === 1;
}

/** DLG-804 "Wyślij zaproszenie" (422 ROLE_NOT_ALLOWED_FOR_COMPANY, 409 EMAIL_TAKEN). */
export function useInviteEmployeeMutation() {
  const invalidate = useInvalidateCompany();
  return useMutation({
    mutationFn: (input: InviteEmployeeInput) => {
      if (!fixturesEnabled()) return http<Employee>('/api/v1/companies/me/users/invitations', { method: 'POST', body: input });
      return fixtureResponse(() => {
        const email = input.email.trim().toLowerCase();
        if (input.roles.includes('SALES') && !readProfile().capabilities.includes('SELL')) throw apiError(422, 'ROLE_NOT_ALLOWED_FOR_COMPANY');
        if (employeesFixtures.find((e) => e.email.toLowerCase() === email && e.status !== 'DEACTIVATED')) throw apiError(409, 'EMAIL_TAKEN');
        const employee: Employee = {
          id: fixtureId('emp'),
          name: input.name.trim() || email,
          email,
          roles: input.roles,
          status: 'INVITED',
          form: 'm',
          inviteExpiresInHours: 72,
          warehouseId: input.warehouseId ?? null,
          activeSessions: 0,
          openCarts: 0,
        };
        // The logistic service learns of a FLEET_DRIVER account from the user event: the profile shows up a moment later.
        if (input.roles.includes('FLEET_DRIVER')) {
          window.setTimeout(() => {
            if (driversFixtures.find((d) => d.email.toLowerCase() === email)) return;
            driversFixtures.set([
              ...driversFixtures.all(),
              {
                id: `drv-${email.split('@')[0]!.replace(/[^a-z0-9]/g, '')}`,
                name: input.name.trim() || email,
                phone: input.phone?.trim() ?? '',
                email,
                depot: null,
                status: 'INVITED',
                nextTripId: null,
                categories: [],
              },
            ]);
          }, 1_500);
        }
        // New invitations are listed after the existing team.
        employeesFixtures.set([...employeesFixtures.all().filter((e) => e.email.toLowerCase() !== email), employee]);
        return employee;
      });
    },
    onSuccess: invalidate,
  });
}

/** DLG-805 "Zapisz role" (409 LAST_ADMIN). */
export function useUpdateEmployeeRolesMutation() {
  const invalidate = useInvalidateCompany();
  return useMutation({
    mutationFn: ({ employeeId, roles }: { employeeId: string; roles: CompanyRole[] }) => {
      if (!fixturesEnabled()) {
        return http<Employee>(`/api/v1/companies/me/users/${encodeURIComponent(employeeId)}/roles`, { method: 'PUT', body: { roles } });
      }
      return fixtureResponse(() => {
        const current = employeesFixtures.find((e) => e.id === employeeId);
        if (!current) throw apiError(404, 'NOT_FOUND');
        if (isLastAdmin(current) && !roles.includes('COMPANY_ADMIN')) throw apiError(409, 'LAST_ADMIN');
        if (roles.includes('SALES') && !readProfile().capabilities.includes('SELL')) throw apiError(422, 'ROLE_NOT_ALLOWED_FOR_COMPANY');
        return employeesFixtures.update(
          (e) => e.id === employeeId,
          (e) => ({ ...e, roles })
        )!;
      });
    },
    onSuccess: invalidate,
  });
}

/** DLG-806 "Dezaktywuj" (409 LAST_ADMIN) and the reverse "Przywróć konto". */
export function useSetEmployeeActiveMutation() {
  const invalidate = useInvalidateCompany();
  return useMutation({
    mutationFn: ({ employeeId, active }: { employeeId: string; active: boolean }) => {
      if (!fixturesEnabled()) {
        return http<Employee>(`/api/v1/companies/me/users/${encodeURIComponent(employeeId)}/${active ? 'activate' : 'deactivate'}`, { method: 'POST' });
      }
      return fixtureResponse(() => {
        const current = employeesFixtures.find((e) => e.id === employeeId);
        if (!current) throw apiError(404, 'NOT_FOUND');
        if (!active && isLastAdmin(current)) throw apiError(409, 'LAST_ADMIN');
        return employeesFixtures.update(
          (e) => e.id === employeeId,
          (e) => ({ ...e, status: active ? 'ACTIVE' : 'DEACTIVATED', inviteExpiresInHours: null, activeSessions: 0 })
        )!;
      });
    },
    onSuccess: invalidate,
  });
}

// ------------------------------------------------------------------------------------------- locations

export function useCompanyAddressesQuery() {
  return useQuery<CompanyAddress[]>({
    queryKey: companyKeys.addresses(),
    queryFn: () =>
      fixturesEnabled() ? fixtureResponse(() => listScenario(addressesFixtures.all())) : http<CompanyAddress[]>('/api/v1/companies/me/locations'),
    retry: queryRetry,
  });
}

/** Geocoding of the typed address ("pinezka"). TODO(api): GET /api/v1/geo/geocode. */
export function useGeocodeAddressMutation() {
  return useMutation({
    mutationFn: ({ city, street }: { city: string; street: string }) => {
      if (!fixturesEnabled()) return http<{ lat: number; lng: number } | null>('/api/v1/geo/geocode', { query: { city, street } });
      return fixtureResponse(() => geocodeFixture(city, street));
    },
  });
}

/** DLG-807 "Zapisz adres" (422 GEO_MISSING). */
export function useSaveAddressMutation() {
  const invalidate = useInvalidateCompany();
  return useMutation({
    mutationFn: (input: SaveAddressInput) => {
      if (!fixturesEnabled()) {
        return input.id
          ? http<CompanyAddress>(`/api/v1/companies/me/locations/${encodeURIComponent(input.id)}`, { method: 'PUT', body: input })
          : http<CompanyAddress>('/api/v1/companies/me/locations', { method: 'POST', body: input });
      }
      return fixtureResponse(() => {
        if (!input.geo) throw apiError(422, 'GEO_MISSING');
        const { id, ...rest } = input;
        if (id) {
          return addressesFixtures.update(
            (a) => a.id === id,
            (a) => ({ ...a, ...rest })
          )!;
        }
        const created: CompanyAddress = { ...rest, id: fixtureId('adr'), kind: addressesFixtures.all().length === 0 ? 'DEFAULT' : 'DELIVERY' };
        addressesFixtures.set([...addressesFixtures.all(), created]);
        return created;
      });
    },
    onSuccess: invalidate,
  });
}

export function useSetDefaultAddressMutation() {
  const invalidate = useInvalidateCompany();
  return useMutation({
    mutationFn: (addressId: string) => {
      if (!fixturesEnabled()) return http<CompanyAddress>(`/api/v1/companies/me/locations/${encodeURIComponent(addressId)}/default`, { method: 'POST' });
      return fixtureResponse(() => {
        addressesFixtures.set(addressesFixtures.all().map((a) => ({ ...a, kind: a.id === addressId ? 'DEFAULT' : 'DELIVERY' })));
        return addressesFixtures.find((a) => a.id === addressId)!;
      });
    },
    onSuccess: invalidate,
  });
}

// ---------------------------------------------------------------------------------------- integrations

export function useConnectionsQuery() {
  return useQuery<IntegrationConnection[]>({
    queryKey: companyKeys.connections(),
    queryFn: () =>
      fixturesEnabled()
        ? fixtureResponse(() => listScenario(connectionsFixtures.all()))
        : http<IntegrationConnection[]>('/api/v1/integrations/connections'),
    retry: queryRetry,
  });
}

export function useConnectionQuery(connectionId: string) {
  return useQuery<IntegrationConnection>({
    queryKey: companyKeys.connection(connectionId),
    queryFn: () =>
      fixturesEnabled()
        ? fixtureResponse(() => {
            if (isScenario('error')) throw apiError(500, 'INTERNAL_ERROR');
            const found = connectionsFixtures.find((c) => c.id === connectionId);
            if (!found) throw apiError(404, 'NOT_FOUND');
            return found;
          })
        : http<IntegrationConnection>(`/api/v1/integrations/connections/${encodeURIComponent(connectionId)}`),
    retry: queryRetry,
  });
}

export function useIntegrationsSummaryQuery() {
  return useQuery<IntegrationsSummary>({
    queryKey: companyKeys.summary(),
    queryFn: () =>
      fixturesEnabled()
        ? fixtureResponse(() => {
            const active = connectionsFixtures.all().filter((c) => c.status === 'ACTIVE');
            const lastUsedAt = active.map((c) => c.lastUsedAt).filter(Boolean).sort().pop() ?? null;
            return { activeKeys: active.length, lastUsedAt, webhooks: webhooksFixtures.all().length, deliveredPct: 99.2 };
          })
        : http<IntegrationsSummary>('/api/v1/integrations/summary'),
    retry: queryRetry,
  });
}

const randomToken = (length: number) =>
  Array.from({ length }, () => 'ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789'[Math.floor(Math.random() * 56)]).join('');

/** DLG-808 "Utwórz" → integration client (role INTEGRATION_CLIENT) + API key shown once in DLG-809. */
export function useCreateConnectionMutation() {
  const invalidate = useInvalidateCompany();
  const author = useAuthStore((state) => [state.userData?.firstName, state.userData?.lastName].filter(Boolean).join(' '));
  return useMutation({
    mutationFn: (input: CreateConnectionInput) => {
      if (!fixturesEnabled()) return http<CreatedConnection>('/api/v1/integrations/connections', { method: 'POST', body: input });
      return fixtureResponse((): CreatedConnection => {
        const secret = `nx_live_${randomToken(32)}`;
        const connection: IntegrationConnection = {
          id: fixtureId('con'),
          name: input.name.trim(),
          type: input.type,
          scopes: input.scopes,
          keyMask: `nx_live_…${secret.slice(-4)}`,
          lastUsedAt: null,
          status: 'ACTIVE',
          createdAt: new Date().toISOString(),
          createdBy: author || 'Anna Kowalska',
          rateLimitPerMinute: 600,
          rotatedAt: null,
        };
        connectionsFixtures.upsert(connection, (c) => c.id);
        return { connection, secret };
      });
    },
    onSuccess: invalidate,
  });
}

/** SCR-807.04 "Unieważnij klucz" (DLG-011): the connection stops accepting requests at once. */
export function useRevokeConnectionKeyMutation() {
  const invalidate = useInvalidateCompany();
  return useMutation({
    mutationFn: (connectionId: string) => {
      if (!fixturesEnabled()) {
        return http<IntegrationConnection>(`/api/v1/integrations/connections/${encodeURIComponent(connectionId)}/revoke`, { method: 'POST' });
      }
      return fixtureResponse(
        () =>
          connectionsFixtures.update(
            (c) => c.id === connectionId,
            (c) => ({ ...c, status: 'REVOKED' })
          )!
      );
    },
    onSuccess: invalidate,
  });
}

/** WS-0b "Wygeneruj nowy klucz": a new secret for the same connection, shown once; the old key can overlap for a while. */
export function useRotateConnectionKeyMutation() {
  const invalidate = useInvalidateCompany();
  return useMutation({
    mutationFn: ({ connectionId, graceMinutes }: { connectionId: string } & RotateKeyInput) => {
      if (!fixturesEnabled()) {
        return http<CreatedConnection>(`/api/v1/integrations/connections/${encodeURIComponent(connectionId)}/rotate`, {
          method: 'POST',
          body: { graceMinutes },
        });
      }
      return fixtureResponse((): CreatedConnection => {
        const secret = `nx_live_${randomToken(32)}`;
        const connection = connectionsFixtures.update(
          (c) => c.id === connectionId,
          (c) => ({ ...c, keyMask: `nx_live_…${secret.slice(-4)}`, rotatedAt: new Date().toISOString() })
        )!;
        return { connection, secret };
      });
    },
    onSuccess: invalidate,
  });
}

function publicJob(stored: StoredImportJob): ImportJob {
  const job = { ...stored };
  delete job.outcome;
  delete job.startedAtMs;
  return job;
}

export function useImportJobsQuery(connectionId?: string) {
  return useQuery<ImportJob[]>({
    queryKey: companyKeys.imports(connectionId),
    queryFn: () =>
      fixturesEnabled()
        ? fixtureResponse(() =>
            listScenario(
              importJobsFixtures
                .all()
                .filter((j) => !connectionId || j.connectionId === connectionId)
                .map(advanceImportJob)
                .map(publicJob)
            )
          )
        : http<ImportJob[]>('/api/v1/imports', { query: connectionId ? { connectionId } : undefined }),
    retry: queryRetry,
  });
}

const RUNNING = new Set<ImportJob['status']>(['RECEIVED', 'VALIDATING', 'APPLYING']);
export const isImportRunning = (job: Pick<ImportJob, 'status'> | undefined) => Boolean(job && RUNNING.has(job.status));

/** SCR-809 state frames: `?scenario=running | done | rejected | failed` (L1 / — / X1 / X2). */
function importScenario(job: ImportJob): ImportJob {
  switch (fixtureScenario()) {
    case 'running':
      return { ...job, status: 'VALIDATING', progress: 62, created: 0, updated: 0, skipped: 0, errorCount: 0, issues: [] };
    case 'done':
      return { ...job, status: 'COMPLETED', created: 3, updated: job.totalRows ? job.totalRows - 3 : 0, errorCount: 0, issues: [] };
    case 'rejected':
      return {
        ...job,
        status: 'REJECTED',
        created: 0,
        updated: 0,
        skipped: 0,
        errorCount: 0,
        issues: [],
        failureMessage: 'Plik nie pasuje do mapowania kolumn.',
      };
    case 'failed':
      return { ...job, status: 'FAILED', created: 0, updated: 0, skipped: 0, errorCount: 0, issues: [], failureMessage: null, correlationId: 'c7f2-91ab' };
    default:
      return job;
  }
}

export function useImportJobQuery(jobId: string) {
  return useQuery<ImportJob>({
    queryKey: companyKeys.importJob(jobId),
    queryFn: () =>
      fixturesEnabled()
        ? fixtureResponse(() => {
            if (isScenario('error')) throw apiError(500, 'INTERNAL_ERROR');
            const found = importJobsFixtures.find((j) => j.id === jobId);
            if (!found) throw apiError(404, 'NOT_FOUND');
            return importScenario(publicJob(advanceImportJob(found)));
          })
        : http<ImportJob>(`/api/v1/imports/${encodeURIComponent(jobId)}`),
    retry: queryRetry,
    staleTime: 0,
    // VALIDATING / APPLYING: poll until the job settles (the scenario frame stays put).
    refetchInterval: (query) => (isImportRunning(query.state.data) && !isScenario('running') ? 700 : false),
  });
}

/** DLG-810 "Importuj": idempotent — the same Idempotency-Key returns the existing job (no duplicates). */
export function useStartImportMutation() {
  const invalidate = useInvalidateCompany();
  return useMutation({
    mutationFn: (input: StartImportInput) => {
      if (!fixturesEnabled()) {
        // The file travels as `content` (UTF-8 text) or `contentBase64` + `encoding` (svc-integration parses it).
        return http<ImportJob>('/api/v1/imports', { method: 'POST', body: input, idempotencyKey: input.idempotencyKey });
      }
      return fixtureResponse(() => {
        const same = importJobsFixtures.find((j) => j.idempotencyKey === input.idempotencyKey);
        if (same) return publicJob(advanceImportJob(same));
        const connection = connectionsFixtures.find((c) => c.id === input.connectionId);
        if (!connection) throw apiError(404, 'NOT_FOUND');
        if (connection.status !== 'ACTIVE') throw apiError(409, 'CONNECTION_REVOKED');
        const totalRows = input.rows ?? Math.max(12, Math.round(input.sizeBytes / 330));
        const rejected = /odrzuc|reject|bad/i.test(input.fileName);
        const clean = /ok|popraw|fixed/i.test(input.fileName);
        const errorCount = rejected || clean ? 0 : Math.min(14, Math.max(1, Math.round(totalRows / 90)));
        const nextId = String(Math.max(...importJobsFixtures.all().map((j) => Number(j.id) || 0)) + 1);
        const job: StoredImportJob = {
          id: nextId,
          connectionId: connection.id,
          connectionName: connection.name,
          fileName: input.fileName,
          kind: input.kind,
          createdAt: new Date().toISOString(),
          status: 'VALIDATING',
          totalRows,
          created: 0,
          updated: 0,
          skipped: 0,
          errorCount: 0,
          progress: 0,
          dryRun: input.dryRun,
          idempotencyKey: input.idempotencyKey,
          issues: [],
          startedAtMs: Date.now(),
          outcome: rejected
            ? { status: 'REJECTED', created: 0, updated: 0, skipped: 0, errorCount: 0, issues: [], failureMessage: 'Plik nie pasuje do mapowania kolumn.' }
            : {
                status: errorCount ? 'COMPLETED_WITH_ERRORS' : 'COMPLETED',
                // Dry-run validates only: nothing is written.
                created: input.dryRun ? 0 : Math.min(3, totalRows - errorCount),
                updated: input.dryRun ? 0 : Math.max(0, totalRows - errorCount - 3),
                skipped: input.dryRun ? totalRows - errorCount : 0,
                errorCount,
                issues: demoIssues(errorCount),
              },
        };
        importJobsFixtures.upsert(job, (j) => j.id);
        connectionsFixtures.update(
          (c) => c.id === connection.id,
          (c) => ({ ...c, lastUsedAt: job.createdAt })
        );
        return publicJob(job);
      });
    },
    onSuccess: invalidate,
  });
}

export function useFieldMappingQuery(connectionId: string) {
  return useQuery<FieldMapping>({
    queryKey: companyKeys.mapping(connectionId),
    queryFn: () =>
      fixturesEnabled()
        ? fixtureResponse(() => {
            if (isScenario('error')) throw apiError(500, 'INTERNAL_ERROR');
            const found = mappingFixtures.find((m) => m.connectionId === connectionId) ?? mappingFixtures.all()[0];
            if (!found || !connectionsFixtures.find((c) => c.id === connectionId)) throw apiError(404, 'NOT_FOUND');
            return { ...found, connectionId };
          })
        : http<FieldMapping>(`/api/v1/integrations/connections/${encodeURIComponent(connectionId)}/mapping`),
    retry: queryRetry,
  });
}

/** SCR-808.01 "Zapisz mapowanie". */
export function useSaveFieldMappingMutation() {
  const invalidate = useInvalidateCompany();
  return useMutation({
    mutationFn: (mapping: FieldMapping) => {
      if (!fixturesEnabled()) {
        return http<FieldMapping>(`/api/v1/integrations/connections/${encodeURIComponent(mapping.connectionId)}/mapping`, { method: 'PUT', body: mapping });
      }
      return fixtureResponse(() => mappingFixtures.upsert({ ...mapping, savedAt: new Date().toISOString() }, (m) => m.connectionId));
    },
    onSuccess: invalidate,
  });
}

// --------------------------------------------------------------------------------------------- webhooks

export function useWebhooksQuery() {
  return useQuery<Webhook[]>({
    queryKey: companyKeys.webhooks(),
    queryFn: () => (fixturesEnabled() ? fixtureResponse(() => listScenario(webhooksFixtures.all())) : http<Webhook[]>('/api/v1/webhooks')),
    retry: queryRetry,
  });
}

/** `webhookId` = `all` → deliveries of every subscription (header "Log dostaw"). */
export function useWebhookDeliveriesQuery(webhookId: string) {
  return useQuery<WebhookDelivery[]>({
    queryKey: companyKeys.deliveries(webhookId),
    queryFn: () =>
      fixturesEnabled()
        ? fixtureResponse(() =>
            listScenario(
              deliveriesFixtures
                .all()
                .filter((d) => webhookId === 'all' || d.webhookId === webhookId)
                .sort((a, b) => b.at.localeCompare(a.at))
            )
          )
        : http<WebhookDelivery[]>('/api/v1/webhooks/deliveries', { query: webhookId === 'all' ? undefined : { webhookId } }),
    retry: queryRetry,
  });
}

/** 422 WEBHOOK_URL_FORBIDDEN: https only, no private / loopback targets (SSRF guard, vault 44). */
export function isForbiddenWebhookUrl(raw: string): boolean {
  let url: URL;
  try {
    url = new URL(raw.trim());
  } catch {
    return true;
  }
  if (url.protocol !== 'https:') return true;
  const host = url.hostname.toLowerCase();
  return (
    host === 'localhost' ||
    host.endsWith('.local') ||
    host.endsWith('.internal') ||
    /^(127\.|10\.|192\.168\.|169\.254\.|172\.(1[6-9]|2\d|3[01])\.|0\.)/.test(host) ||
    host === '[::1]'
  );
}

/** DLG-812 "Zapisz" (422 WEBHOOK_URL_FORBIDDEN). */
export function useSaveWebhookMutation() {
  const invalidate = useInvalidateCompany();
  return useMutation({
    mutationFn: (input: SaveWebhookInput) => {
      if (!fixturesEnabled()) {
        return input.id
          ? http<Webhook>(`/api/v1/webhooks/${encodeURIComponent(input.id)}`, { method: 'PUT', body: input })
          : http<Webhook>('/api/v1/webhooks', { method: 'POST', body: input });
      }
      return fixtureResponse(() => {
        if (isForbiddenWebhookUrl(input.url)) throw apiError(422, 'WEBHOOK_URL_FORBIDDEN');
        const url = input.url.trim();
        if (input.id) {
          return webhooksFixtures.update(
            (w) => w.id === input.id,
            (w) => ({ ...w, url, events: input.events })
          )!;
        }
        const created: Webhook = {
          id: fixtureId('wh'),
          name: new URL(url).hostname,
          url,
          events: input.events,
          status: 'ACTIVE',
          lastDeliveryAt: null,
          lastCode: null,
          secretMask: `whsec_••••••••••••••••••••${randomToken(4).toLowerCase()}`,
        };
        webhooksFixtures.set([...webhooksFixtures.all(), created]);
        return created;
      });
    },
    onSuccess: invalidate,
  });
}

/** DLG-813 "Wyślij test": a signed test event; 5xx answers go to the retry schedule. */
export function useTestWebhookMutation() {
  const invalidate = useInvalidateCompany();
  return useMutation({
    mutationFn: ({ webhookId, event }: { webhookId: string; event: WebhookEvent }) => {
      if (!fixturesEnabled()) {
        return http<WebhookTestResult>(`/api/v1/webhooks/${encodeURIComponent(webhookId)}/test`, { method: 'POST', body: { event } });
      }
      return fixtureResponse((): WebhookTestResult => {
        const webhook = webhooksFixtures.find((w) => w.id === webhookId);
        if (!webhook) throw apiError(404, 'NOT_FOUND');
        const failing = isScenario('testFail') || webhook.status === 'RETRYING';
        const result: WebhookTestResult = failing
          ? { ok: false, code: 503, durationMs: 10_000, body: '{ "error": "upstream unavailable" }' }
          : { ok: true, code: 200, durationMs: 142, body: '{ "received": true, "id": "evt_test_7Hq2" }' };
        const at = new Date().toISOString();
        deliveriesFixtures.upsert(
          {
            id: fixtureId('dlv'),
            webhookId,
            at,
            event,
            url: webhook.url,
            code: result.code,
            attempt: 1,
            maxAttempts: 8,
            durationMs: result.ok ? result.durationMs : null,
            status: result.ok ? 'DELIVERED' : 'RETRYING',
            nextAttemptAt: result.ok ? null : new Date(Date.now() + 60_000).toISOString(),
          },
          (d) => d.id
        );
        webhooksFixtures.update(
          (w) => w.id === webhookId,
          (w) => ({ ...w, lastDeliveryAt: at, lastCode: result.code })
        );
        return result;
      }, 700);
    },
    onSuccess: invalidate,
  });
}

/** DLG-814 "Wygeneruj nowy" (DLG-011): the old secret keeps working for 24 h. Returns the new secret once. */
export function useRotateWebhookSecretMutation() {
  const invalidate = useInvalidateCompany();
  return useMutation({
    mutationFn: (webhookId: string) => {
      if (!fixturesEnabled()) {
        return http<{ secret: string }>(`/api/v1/webhooks/${encodeURIComponent(webhookId)}/secret/rotate`, { method: 'POST' });
      }
      return fixtureResponse(() => {
        const secret = `whsec_${randomToken(28)}`;
        webhooksFixtures.update(
          (w) => w.id === webhookId,
          (w) => ({ ...w, secretMask: `whsec_••••••••••••••••••••${secret.slice(-4)}` })
        );
        return { secret };
      });
    },
    onSuccess: invalidate,
  });
}

/** SCR-811.01 "Wyślij ponownie": a manual re-delivery outside the backoff schedule. */
export function useResendDeliveryMutation() {
  const invalidate = useInvalidateCompany();
  return useMutation({
    mutationFn: (deliveryId: string) => {
      if (!fixturesEnabled()) {
        return http<WebhookDelivery>(`/api/v1/webhooks/deliveries/${encodeURIComponent(deliveryId)}/resend`, { method: 'POST' });
      }
      return fixtureResponse(() => {
        const source = deliveriesFixtures.find((d) => d.id === deliveryId);
        if (!source) throw apiError(404, 'NOT_FOUND');
        const at = new Date().toISOString();
        const resent: WebhookDelivery = {
          ...source,
          id: fixtureId('dlv'),
          at,
          code: 200,
          attempt: source.status === 'DELIVERED' ? 1 : source.attempt + 1,
          durationMs: 164,
          status: 'DELIVERED',
          nextAttemptAt: null,
        };
        deliveriesFixtures.upsert(resent, (d) => d.id);
        // The pending retry of the same event is settled by the successful manual delivery.
        deliveriesFixtures.update(
          (d) => d.id === deliveryId && d.status === 'RETRYING',
          (d) => ({ ...d, status: 'FAILED', nextAttemptAt: null })
        );
        const stillRetrying = deliveriesFixtures.all().some((d) => d.webhookId === source.webhookId && d.status === 'RETRYING');
        webhooksFixtures.update(
          (w) => w.id === source.webhookId,
          (w) => ({ ...w, status: stillRetrying ? w.status : 'ACTIVE', lastDeliveryAt: at, lastCode: 200 })
        );
        return resent;
      });
    },
    onSuccess: invalidate,
  });
}

// ---------------------------------------------------------------------------------------------- exports

export function useExportsQuery() {
  return useQuery<ExportJob[]>({
    queryKey: companyKeys.exports(),
    queryFn: () => (fixturesEnabled() ? fixtureResponse(() => listScenario(exportsFixtures.all())) : http<ExportJob[]>('/api/v1/exports')),
    retry: queryRetry,
  });
}

const EXPORT_FILE: Record<CreateExportInput['kind'], string> = { INVOICES: 'faktury', ORDERS: 'zamowienia', STOCK: 'stany' };

/** SCR-812.01 "Utwórz eksport". */
export function useCreateExportMutation() {
  const invalidate = useInvalidateCompany();
  return useMutation({
    mutationFn: (input: CreateExportInput) => {
      if (!fixturesEnabled()) return http<ExportJob>('/api/v1/exports', { method: 'POST', body: input });
      return fixtureResponse(() => {
        const [year, month] = input.period.split('-');
        const job: ExportJob = {
          id: fixtureId('exp'),
          fileName: `${EXPORT_FILE[input.kind]}_${input.period}.${input.format.toLowerCase()}`,
          kind: input.kind,
          period: `${month}.${year}`,
          createdAt: new Date().toISOString(),
          sizeKb: input.kind === 'ORDERS' ? 198 : input.kind === 'INVOICES' ? 91 : 41,
          status: 'READY',
        };
        exportsFixtures.upsert(job, (e) => e.id);
        return job;
      }, 600);
    },
    onSuccess: invalidate,
  });
}

// ------------------------------------------------------------------------------------ plan and modules (WS-0)

export function useSubscription() {
  return useQuery<Subscription>({
    queryKey: companyKeys.subscription(),
    queryFn: () =>
      fixturesEnabled() ? fixtureResponse(readSubscription) : http<Subscription>('/api/v1/companies/me/subscription'),
    retry: queryRetry,
  });
}

/** MARKET module of the company; `true` while unknown (the standard marketplace copy stays the default). */
export function useMarketEnabled(): boolean {
  const { data } = useSubscription();
  return data ? data.modules.includes('MARKET') : true;
}

/** TRANSPORT module of the company (partner fleet, WS-6); `true` while unknown. */
export function useTransportEnabled(): boolean {
  const { data } = useSubscription();
  return data ? data.modules.includes('TRANSPORT') : true;
}

/** COURIERS module of the company (courier delivery, WS-7); `true` while unknown. */
export function useCouriersEnabled(): boolean {
  const { data } = useSubscription();
  return Array.isArray(data?.modules) ? data.modules.includes('COURIERS') : true;
}

/** A plan feature of the company; `true` while the subscription is loading (like `useMarketEnabled`). */
export function useHasFeature(code: PlanFeatureCode): boolean {
  const { data } = useSubscription();
  return data ? data.features.includes(code) : true;
}

/** Public plan catalogue: prices and limits come from here, never from the UI. */
export function usePlanCatalog() {
  return useQuery<PlanCatalog>({
    queryKey: companyKeys.plans(),
    queryFn: () =>
      fixturesEnabled() ? fixtureResponse(PLAN_CATALOG_FIXTURE) : http<PlanCatalog>('/api/v1/plans', { auth: false }),
    retry: queryRetry,
    staleTime: 60 * 60 * 1000,
  });
}

/** Warehouses and documents of the month (svc-inventory); a 403 is possible for roles outside the warehouse read set. */
export function usePlanUsage() {
  return useQuery<PlanUsage>({
    queryKey: companyKeys.planUsage(),
    queryFn: () =>
      fixturesEnabled() ? fixtureResponse(readPlanUsage) : http<PlanUsage>('/api/v1/inventory/plan-usage'),
    retry: queryRetry,
  });
}

/** SCR-813 plan / module change (COMPANY_ADMIN). 409 PLAN_DOWNGRADE_BLOCKED, 409 MODULE_NOT_AVAILABLE. */
export function useChangeSubscription() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (input: ChangeSubscriptionInput) =>
      fixturesEnabled()
        ? fixtureResponse(() => applySubscription(input))
        : http<Subscription>('/api/v1/companies/me/subscription', { method: 'PUT', body: input }),
    onSuccess: async () => {
      // The JWT capabilities (BUY/SELL) depend on MARKET: re-read everything that shows the company.
      await queryClient.invalidateQueries({ queryKey: companyKeys.subscription() });
      await queryClient.invalidateQueries({ queryKey: companyKeys.planUsage() });
    },
  });
}
