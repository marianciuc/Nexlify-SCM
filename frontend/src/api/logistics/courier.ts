/**
 * Courier delivery (WS-7): `/api/v1/logistics/courier/**` of the logistic service. Seller endpoints act for the
 * company of the token (a foreign id is 404); `GET /orders/{orderId}` also serves the buyer of the order.
 * Money and weights are JSON numbers, as on the wire (BigDecimal).
 */
import { useMutation, useQuery, useQueryClient, type QueryClient } from '@tanstack/react-query';

import { createFixtureCollection, fixtureResponse } from '@/api/fixture-store';
import { fixturesEnabled } from '@/api/fixtures-mode';
import { ApiError, http, httpDownload, saveBlob } from '@/api/http';
import { useTenantId } from '@/api/tenant';

export type CourierStatus =
  | 'CREATED'
  | 'LABEL_READY'
  | 'IN_TRANSIT'
  | 'OUT_FOR_DELIVERY'
  | 'READY_FOR_PICKUP'
  | 'DELIVERED'
  | 'RETURNED'
  | 'CANCELLED'
  | 'FAILED';

export const COURIER_STATUSES: CourierStatus[] = [
  'CREATED',
  'LABEL_READY',
  'IN_TRANSIT',
  'OUT_FOR_DELIVERY',
  'READY_FOR_PICKUP',
  'DELIVERED',
  'RETURNED',
  'CANCELLED',
  'FAILED',
];

/** `CourierStatus.terminal()` of the backend: nothing changes any more. */
export const COURIER_TERMINAL: ReadonlySet<CourierStatus> = new Set(['DELIVERED', 'RETURNED', 'CANCELLED', 'FAILED']);
export const isCourierTerminal = (status: CourierStatus) => COURIER_TERMINAL.has(status);

/** Statuses the test carrier can be moved to (`SimulateRequest`). */
export type SimulatedStatus = Extract<CourierStatus, 'IN_TRANSIT' | 'OUT_FOR_DELIVERY' | 'READY_FOR_PICKUP' | 'DELIVERED' | 'RETURNED'>;
export const SIMULATED_STATUSES: SimulatedStatus[] = ['IN_TRANSIT', 'OUT_FOR_DELIVERY', 'READY_FOR_PICKUP', 'DELIVERED', 'RETURNED'];

export type CourierServiceType = 'LOCKER' | 'COURIER';
export type CourierSourceType = 'ORDER' | 'SALES_ORDER' | 'MANUAL';
export type ParcelSize = 'A' | 'B' | 'C';
export type CourierProvider = 'FAKE' | 'INPOST';

/** `CourierDtos.ConfigView`. */
export interface CourierConfig {
  provider: CourierProvider;
  live: boolean;
  simulation: boolean;
  pricePerLabel: number;
  currency: string;
  services: CourierServiceType[];
  parcelSizes: ParcelSize[];
}

/** `CourierDtos.TimelineView`. */
export interface CourierTimelineEntry {
  at: string;
  status: CourierStatus;
  providerStatus: string | null;
  note: string | null;
}

/** `CourierDtos.CourierView` (seller). The list has `timeline: null`. */
export interface CourierView {
  id: string;
  number: string;
  sourceType: CourierSourceType;
  sourceId: string | null;
  sourceNumber: string | null;
  orderId: string | null;
  shipmentId: string | null;
  provider: CourierProvider;
  service: CourierServiceType;
  parcelSize: ParcelSize;
  weightKg: number;
  receiverName: string;
  receiverCompany: string | null;
  receiverEmail: string;
  receiverPhone: string;
  lockerCode: string | null;
  address: string | null;
  reference: string | null;
  comments: string | null;
  status: CourierStatus;
  providerStatus: string | null;
  trackingNumber: string | null;
  trackingUrl: string | null;
  errorCode: string | null;
  labelAvailable: boolean;
  labelIssuedAt: string | null;
  deliveredAt: string | null;
  createdAt: string;
  updatedAt: string;
  timeline: CourierTimelineEntry[] | null;
}

/** `CourierDtos.OrderParcelView`: what the buyer sees (no receiver data, no label). */
export interface OrderParcelView {
  id: string;
  number: string;
  service: CourierServiceType;
  status: CourierStatus;
  trackingNumber: string | null;
  trackingUrl: string | null;
  deliveredAt: string | null;
  updatedAt: string;
  timeline: CourierTimelineEntry[];
}

/** `CourierService.Usage`. */
export interface CourierUsage {
  month: string;
  labels: number;
  amount: number;
  currency: string;
}

/** `CourierDtos.ReceiverInput`. */
export interface CourierReceiverInput {
  companyName?: string;
  firstName: string;
  lastName: string;
  email: string;
  phone: string;
}

/** `CourierDtos.AddressInput`. */
export interface CourierAddressInput {
  street: string;
  buildingNumber: string;
  city: string;
  postCode: string;
}

/** `CourierDtos.CreateRequest`: `shipmentId` for ORDER, `salesOrderId` (+ `sourceNumber`) for SALES_ORDER. */
export interface CourierCreateInput {
  sourceType: CourierSourceType;
  shipmentId?: string;
  salesOrderId?: string;
  sourceNumber?: string;
  service: CourierServiceType;
  parcelSize: ParcelSize;
  /** 100…25 000, a whole number. */
  weightGrams: number;
  receiver: CourierReceiverInput;
  lockerCode?: string;
  address?: CourierAddressInput;
  reference?: string;
  comments?: string;
}

export interface CourierListQuery {
  status?: CourierStatus | '';
  salesOrderId?: string;
  orderId?: string;
  limit?: number;
}

/** Parcel sizes of the carrier (cm), for the hint next to the choice. */
export const PARCEL_DIMENSIONS_CM: Record<ParcelSize, string> = {
  A: '8 × 38 × 64',
  B: '19 × 38 × 64',
  C: '41 × 38 × 64',
};
export const WEIGHT_GRAMS = { min: 100, max: 25_000 } as const;

const BASE = '/api/v1/logistics/courier';

export const courierKeys = {
  all: (tenant: string | undefined) => ['courier', tenant] as const,
  config: (tenant: string | undefined) => ['courier', tenant, 'config'] as const,
  list: (tenant: string | undefined, query: CourierListQuery) => ['courier', tenant, 'list', query] as const,
  detail: (tenant: string | undefined, id: string) => ['courier', tenant, 'detail', id] as const,
  order: (tenant: string | undefined, orderId: string) => ['courier', tenant, 'order', orderId] as const,
  usage: (tenant: string | undefined, month: string) => ['courier', tenant, 'usage', month] as const,
};

// ------------------------------------------------------------------------------------------------ fixtures

const FIXTURE_CONFIG: CourierConfig = {
  provider: 'FAKE',
  live: false,
  simulation: true,
  pricePerLabel: 8.9,
  currency: 'PLN',
  services: ['LOCKER', 'COURIER'],
  parcelSizes: ['A', 'B', 'C'],
};

const at = (iso: string): string => iso;

/** Seed of the fixture mode: one parcel on its way and one delivered. */
function seedParcels(): CourierView[] {
  const base = {
    sourceType: 'MANUAL' as const,
    sourceId: null,
    sourceNumber: null,
    orderId: null,
    shipmentId: null,
    provider: 'FAKE' as const,
    receiverCompany: null,
    comments: null,
    providerStatus: null,
    errorCode: null,
    trackingUrl: null,
    labelAvailable: true,
  };
  return [
    {
      ...base,
      id: 'cr-fixture-2',
      number: 'KUR/2026/12/0002',
      service: 'LOCKER',
      parcelSize: 'B',
      weightKg: 1.5,
      receiverName: 'Anna Nowak',
      receiverEmail: 'anna.nowak@example.pl',
      receiverPhone: '600100200',
      lockerCode: 'KRA010',
      address: null,
      reference: 'FV/2026/12/0042',
      status: 'IN_TRANSIT',
      trackingNumber: 'FAKE0000000002',
      labelIssuedAt: at('2026-12-10T09:05:00Z'),
      deliveredAt: null,
      createdAt: at('2026-12-10T09:00:00Z'),
      updatedAt: at('2026-12-10T12:30:00Z'),
      timeline: [
        { at: at('2026-12-10T09:00:00Z'), status: 'CREATED', providerStatus: null, note: null },
        { at: at('2026-12-10T09:05:00Z'), status: 'LABEL_READY', providerStatus: null, note: null },
        { at: at('2026-12-10T12:30:00Z'), status: 'IN_TRANSIT', providerStatus: null, note: null },
      ],
    },
    {
      ...base,
      id: 'cr-fixture-1',
      number: 'KUR/2026/12/0001',
      service: 'COURIER',
      parcelSize: 'C',
      weightKg: 12,
      receiverName: 'Jan Kowalski',
      receiverEmail: 'jan.kowalski@example.pl',
      receiverPhone: '500200300',
      lockerCode: null,
      address: 'ul. Floriańska 18, 31-019 Kraków',
      reference: null,
      status: 'DELIVERED',
      trackingNumber: 'FAKE0000000001',
      labelIssuedAt: at('2026-12-08T08:05:00Z'),
      deliveredAt: at('2026-12-09T14:10:00Z'),
      createdAt: at('2026-12-08T08:00:00Z'),
      updatedAt: at('2026-12-09T14:10:00Z'),
      timeline: [
        { at: at('2026-12-08T08:00:00Z'), status: 'CREATED', providerStatus: null, note: null },
        { at: at('2026-12-08T08:05:00Z'), status: 'LABEL_READY', providerStatus: null, note: null },
        { at: at('2026-12-09T08:00:00Z'), status: 'IN_TRANSIT', providerStatus: null, note: null },
        { at: at('2026-12-09T14:10:00Z'), status: 'DELIVERED', providerStatus: null, note: null },
      ],
    },
  ];
}

export const courierFixtures = createFixtureCollection<CourierView>(seedParcels);

/** Config of the fixture mode (the test carrier, simulation on). */
export const COURIER_FIXTURE_CONFIG = FIXTURE_CONFIG;

function addressLine(a: CourierAddressInput): string {
  return `${a.street} ${a.buildingNumber}, ${a.postCode} ${a.city}`;
}

function fixtureCreate(input: CourierCreateInput): CourierView {
  const now = new Date().toISOString();
  const n = courierFixtures.all().length + 1;
  const created: CourierView = {
    id: `cr-fixture-${n}-${Date.now().toString(36)}`,
    number: `KUR/2026/12/${String(n).padStart(4, '0')}`,
    sourceType: input.sourceType,
    sourceId: input.salesOrderId ?? null,
    sourceNumber: input.sourceNumber ?? null,
    orderId: null,
    shipmentId: input.shipmentId ?? null,
    provider: 'FAKE',
    service: input.service,
    parcelSize: input.parcelSize,
    weightKg: input.weightGrams / 1000,
    receiverName: `${input.receiver.firstName} ${input.receiver.lastName}`,
    receiverCompany: input.receiver.companyName ?? null,
    receiverEmail: input.receiver.email,
    receiverPhone: input.receiver.phone.replace(/\D/g, '').slice(-9),
    lockerCode: input.lockerCode ?? null,
    address: input.address ? addressLine(input.address) : null,
    reference: input.reference ?? null,
    comments: input.comments ?? null,
    status: 'LABEL_READY',
    providerStatus: null,
    trackingNumber: `FAKE${String(10_000_000_000 + n)}`,
    trackingUrl: null,
    errorCode: null,
    labelAvailable: true,
    labelIssuedAt: now,
    deliveredAt: null,
    createdAt: now,
    updatedAt: now,
    timeline: [
      { at: now, status: 'CREATED', providerStatus: null, note: null },
      { at: now, status: 'LABEL_READY', providerStatus: null, note: null },
    ],
  };
  return courierFixtures.upsert(created, p => p.id);
}

function fixtureMove(id: string, status: CourierStatus): CourierView {
  const now = new Date().toISOString();
  const moved = courierFixtures.update(
    p => p.id === id,
    p => ({
      ...p,
      status,
      updatedAt: now,
      deliveredAt: status === 'DELIVERED' ? now : p.deliveredAt,
      labelAvailable: status !== 'CANCELLED' && status !== 'FAILED' && status !== 'CREATED',
      timeline: [...(p.timeline ?? []), { at: now, status, providerStatus: null, note: null }],
    })
  );
  if (!moved) throw new ApiError({ status: 404, code: 'NOT_FOUND', detail: 'Parcel not found' });
  return moved;
}

const withoutTimeline = (p: CourierView): CourierView => ({ ...p, timeline: null });

// ------------------------------------------------------------------------------------------------ queries

export function useCourierConfigQuery(enabled = true) {
  const tenant = useTenantId();
  return useQuery<CourierConfig>({
    queryKey: courierKeys.config(tenant),
    enabled,
    staleTime: 5 * 60 * 1000,
    queryFn: () => (!fixturesEnabled() ? http<CourierConfig>(`${BASE}/config`) : fixtureResponse(() => FIXTURE_CONFIG)),
  });
}

function listPath(query: CourierListQuery): string {
  const params = new URLSearchParams();
  if (query.status) params.set('status', query.status);
  if (query.salesOrderId) params.set('salesOrderId', query.salesOrderId);
  if (query.orderId) params.set('orderId', query.orderId);
  if (query.limit) params.set('limit', String(query.limit));
  const qs = params.toString();
  return `${BASE}/shipments${qs ? `?${qs}` : ''}`;
}

export function useCourierListQuery(query: CourierListQuery = {}, enabled = true) {
  const tenant = useTenantId();
  return useQuery<CourierView[]>({
    queryKey: courierKeys.list(tenant, query),
    enabled,
    queryFn: () =>
      !fixturesEnabled()
        ? http<CourierView[]>(listPath(query))
        : fixtureResponse(() =>
            courierFixtures
              .all()
              .filter(p => (!query.status || p.status === query.status) && (!query.salesOrderId || p.sourceId === query.salesOrderId))
              .map(withoutTimeline)
          ),
  });
}

/** Refresh interval of a parcel that is still on its way (the carrier moves it by itself). */
export const COURIER_POLL_MS = 5000;

export function useCourierQuery(id: string | undefined) {
  const tenant = useTenantId();
  return useQuery<CourierView>({
    queryKey: courierKeys.detail(tenant, id ?? ''),
    enabled: Boolean(id),
    queryFn: () =>
      !fixturesEnabled()
        ? http<CourierView>(`${BASE}/shipments/${encodeURIComponent(id ?? '')}`)
        : fixtureResponse(() => {
            const found = courierFixtures.find(p => p.id === id);
            if (!found) throw new ApiError({ status: 404, code: 'NOT_FOUND', detail: 'Parcel not found' });
            return found;
          }),
    // polls while the parcel can still change (CREATED -> LABEL_READY happens asynchronously)
    refetchInterval: query => (query.state.data && isCourierTerminal(query.state.data.status) ? false : COURIER_POLL_MS),
  });
}

/** Parcels of an order for its seller or buyer; empty = no parcel (the panel stays hidden). */
export function useOrderParcelsQuery(orderId: string | undefined, enabled = true) {
  const tenant = useTenantId();
  return useQuery<OrderParcelView[]>({
    queryKey: courierKeys.order(tenant, orderId ?? ''),
    enabled: Boolean(orderId) && enabled,
    queryFn: () =>
      !fixturesEnabled()
        ? http<OrderParcelView[]>(`${BASE}/orders/${encodeURIComponent(orderId ?? '')}`)
        : fixtureResponse<OrderParcelView[]>(() => []),
    refetchInterval: query => (query.state.data?.some(p => !isCourierTerminal(p.status)) ? COURIER_POLL_MS * 3 : false),
  });
}

export function useCourierUsageQuery(month?: string, enabled = true) {
  const tenant = useTenantId();
  return useQuery<CourierUsage>({
    queryKey: courierKeys.usage(tenant, month ?? 'current'),
    enabled,
    queryFn: () =>
      !fixturesEnabled()
        ? http<CourierUsage>(`${BASE}/usage${month ? `?month=${encodeURIComponent(month)}` : ''}`)
        : fixtureResponse(() => ({
            month: month ?? new Date().toISOString().slice(0, 7),
            labels: courierFixtures.all().filter(p => p.labelAvailable).length,
            amount: courierFixtures.all().filter(p => p.labelAvailable).length * FIXTURE_CONFIG.pricePerLabel,
            currency: 'PLN',
          })),
  });
}

// ------------------------------------------------------------------------------------------------ mutations

function refreshAfter(queryClient: QueryClient, tenant: string | undefined, parcel?: CourierView) {
  if (parcel) queryClient.setQueryData(courierKeys.detail(tenant, parcel.id), parcel);
  void queryClient.invalidateQueries({ queryKey: courierKeys.all(tenant) });
}

export function useCreateCourierMutation() {
  const tenant = useTenantId();
  const queryClient = useQueryClient();
  return useMutation<CourierView, Error, CourierCreateInput>({
    mutationFn: input =>
      !fixturesEnabled()
        ? http<CourierView>(`${BASE}/shipments`, { method: 'POST', body: input })
        : fixtureResponse(() => fixtureCreate(input)),
    onSuccess: parcel => {
      refreshAfter(queryClient, tenant, parcel);
      // a parcel made from a pool shipment takes it out of the pool (PLANNED)
      void queryClient.invalidateQueries({ queryKey: ['logisticsOps', tenant] });
    },
  });
}

function useParcelAction(verb: 'refresh' | 'cancel', fixture: (id: string) => CourierView) {
  const tenant = useTenantId();
  const queryClient = useQueryClient();
  return useMutation<CourierView, Error, string>({
    mutationFn: id =>
      !fixturesEnabled()
        ? http<CourierView>(`${BASE}/shipments/${encodeURIComponent(id)}/${verb}`, { method: 'POST' })
        : fixtureResponse(() => fixture(id)),
    onSuccess: parcel => refreshAfter(queryClient, tenant, parcel),
  });
}

export const useRefreshCourierMutation = () =>
  useParcelAction('refresh', id => {
    const found = courierFixtures.find(p => p.id === id);
    if (!found) throw new ApiError({ status: 404, code: 'NOT_FOUND', detail: 'Parcel not found' });
    return found;
  });

export const useCancelCourierMutation = () => useParcelAction('cancel', id => fixtureMove(id, 'CANCELLED'));

export function useSimulateCourierMutation() {
  const tenant = useTenantId();
  const queryClient = useQueryClient();
  return useMutation<CourierView, Error, { id: string; status: SimulatedStatus }>({
    mutationFn: ({ id, status }) =>
      !fixturesEnabled()
        ? http<CourierView>(`${BASE}/shipments/${encodeURIComponent(id)}/simulate`, { method: 'POST', body: { status } })
        : fixtureResponse(() => fixtureMove(id, status)),
    onSuccess: parcel => refreshAfter(queryClient, tenant, parcel),
  });
}

/** Statuses the simulation panel offers next (forward only; the server owns the rule and answers 409 otherwise). */
export function nextSimulatedStatuses(status: CourierStatus): SimulatedStatus[] {
  switch (status) {
    case 'LABEL_READY':
      return ['IN_TRANSIT'];
    case 'IN_TRANSIT':
      return ['OUT_FOR_DELIVERY', 'READY_FOR_PICKUP', 'DELIVERED', 'RETURNED'];
    case 'OUT_FOR_DELIVERY':
      return ['DELIVERED', 'RETURNED'];
    case 'READY_FOR_PICKUP':
      return ['DELIVERED', 'RETURNED'];
    default:
      return [];
  }
}

/**
 * The label PDF (`GET …/label?format=pdf`) needs the bearer token, so it is fetched as a blob and saved from memory.
 * The first download of a label is billed (usage); the server answers 409 COURIER_LABEL_NOT_READY before it exists.
 */
export async function downloadCourierLabel(id: string): Promise<{ blob: Blob; fileName: string }> {
  if (fixturesEnabled()) {
    const blob = new Blob(['%PDF-1.4\n% fixture label\n%%EOF'], { type: 'application/pdf' });
    return { blob, fileName: `${id}.pdf` };
  }
  const { blob, fileName } = await httpDownload(`${BASE}/shipments/${encodeURIComponent(id)}/label?format=pdf`);
  return { blob, fileName: fileName ?? `etykieta-${id}.pdf` };
}

export function useDownloadCourierLabelMutation() {
  const tenant = useTenantId();
  const queryClient = useQueryClient();
  return useMutation<{ blob: Blob; fileName: string }, Error, string>({
    mutationFn: downloadCourierLabel,
    onSuccess: ({ blob, fileName }) => {
      saveBlob(blob, fileName);
      void queryClient.invalidateQueries({ queryKey: [...courierKeys.all(tenant), 'usage'] });
    },
  });
}
