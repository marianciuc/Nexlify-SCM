import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';

import { fixtureScenario } from '@/api/fixture-scenario';
import { createFixtureCollection, fixtureResponse } from '@/api/fixture-store';
import { fixturesEnabled } from '@/api/fixtures-mode';
import { ApiError, http } from '@/api/http';
import { queryKeys } from '@/api/query-keys';
import { useTenantId } from '@/api/tenant';
import type { StatusCode } from '@/components/status/status-meta';

import { batchFixtures } from './batches';
import { stockFixtures } from './fixtures';

// ================================================================ SCR-313 / SCR-314 / DLG-310 (PF-11)
// TODO(api): transfer endpoints (30-Services 39) do not exist yet; fixture mode serves the Figma demo data.

/** Transfer machine — 9 states (81 §3 `transfer`). */
export type WarehouseTransferStatus = StatusCode<'transfer'>;

export interface WarehouseTransfer {
  /** Route param of SCR-314 = transfer number (`MM/2026/11/0019`). */
  id: string;
  number: string;
  from: string;
  to: string;
  productName: string;
  quantity: number;
  /** Set on receipt; lower than `quantity` → RECEIVED_WITH_DISCREPANCY. */
  receivedQuantity?: number;
  discrepancyNote?: string;
  status: WarehouseTransferStatus;
  /** Transfer price max(150; ΔC × 1,1) — decimal string (💰). */
  price: string;
  /** Unit cost at the source / after adding the transfer price — decimal strings (💰). */
  unitCostBefore: string;
  unitCostAfter: string;
  /** Latest date the goods are needed (ISO date). */
  neededBy?: string;
  createdAt: string;
  createdBy: string;
  /** Trip the transfer was inserted into (return leg). */
  tripNo?: string;
  /** Short leg description in the list (`droga do Warszawy`, `powrót`). */
  tripNote?: string;
  runNo?: string;
  driverName?: string;
  vehicle?: { plate: string; type: 'VAN' | 'TRUCK' | 'SEMI' };
  scheduledAt?: string;
  issuedAt?: string;
  departedAt?: string;
  /** Planned arrival at the destination warehouse. */
  eta?: string;
  receivedAt?: string;
  /** MM− at the source / MM+ at the destination (SCR-310 route params). */
  mmOut?: string;
  mmIn?: string;
  failReason?: string;
}

const at = (date: string, time: string) => `${date}T${time}:00+01:00`;

const INITIAL: WarehouseTransfer[] = [
  {
    id: 'MM/2026/11/0019',
    number: 'MM/2026/11/0019',
    from: 'SZC1',
    to: 'WAW1',
    productName: 'Środek czyszczący ChemPol Pro 5 l',
    quantity: 120,
    status: 'IN_TRANSIT',
    price: '150.00',
    unitCostBefore: '38.50',
    unitCostAfter: '39.75',
    createdAt: at('2026-11-22', '09:10'),
    createdBy: 'Marek Wiśniewski',
    tripNo: 'TR-0412',
    tripNote: 'droga do Warszawy',
    runNo: '1190',
    driverName: 'Tomasz Mazur',
    vehicle: { plate: 'ZS 4521K', type: 'SEMI' },
    scheduledAt: at('2026-11-22', '15:00'),
    issuedAt: at('2026-11-23', '07:20'),
    departedAt: at('2026-11-23', '07:45'),
    eta: at('2026-11-23', '13:30'),
    mmOut: 'MM/SZC1/2026/11/0019',
  },
  {
    id: 'MM/2026/11/0018',
    number: 'MM/2026/11/0018',
    from: 'WAW1',
    to: 'SZC1',
    productName: 'Karton klapowy 600×400×400 mm, 5-warstwowy',
    quantity: 400,
    receivedQuantity: 400,
    status: 'RECEIVED',
    price: '150.00',
    unitCostBefore: '6.30',
    unitCostAfter: '6.68',
    createdAt: at('2026-11-19', '10:30'),
    createdBy: 'Marek Wiśniewski',
    tripNo: 'TR-0409',
    tripNote: 'powrót',
    runNo: '1184',
    driverName: 'Jan Kowalczyk',
    vehicle: { plate: 'WA 7714M', type: 'TRUCK' },
    scheduledAt: at('2026-11-19', '15:00'),
    issuedAt: at('2026-11-20', '11:05'),
    departedAt: at('2026-11-20', '11:30'),
    eta: at('2026-11-20', '18:00'),
    receivedAt: at('2026-11-20', '18:20'),
    mmOut: 'MM/WAW1/2026/11/0018',
    mmIn: 'MM/SZC1/2026/11/0018',
  },
  {
    id: 'MM/2026/11/0017',
    number: 'MM/2026/11/0017',
    from: 'SZC1',
    to: 'WAW1',
    productName: 'Folia stretch 23 µm, 500 mm, 2,4 kg',
    quantity: 240,
    status: 'PROPOSED',
    price: '218.90',
    unitCostBefore: '12.90',
    unitCostAfter: '13.81',
    neededBy: '2026-11-27',
    createdAt: at('2026-11-21', '12:15'),
    createdBy: 'Marek Wiśniewski',
  },
];

export const transferFixtures = createFixtureCollection<WarehouseTransfer>(() => INITIAL);

const money = (value: number) => (Math.round(value * 100) / 100).toFixed(2);

/**
 * Fixture estimate of the transfer price: max(150 zł; ΔC × 1,1), where ΔC is the marginal cost of
 * inserting the goods into a platform trip (30-Services 39). ΔC grows linearly with the quantity here.
 */
export function estimateTransferPrice(quantity: number): { deltaCost: string; price: string; byDelta: boolean } {
  const deltaCost = Math.round(((quantity * 199) / 240) * 100) / 100;
  const byDelta = deltaCost * 1.1 > 150;
  return { deltaCost: money(deltaCost), price: money(Math.max(150, deltaCost * 1.1)), byDelta };
}

/** Next `MM/{YYYY}/{MM}/{seq}` number (shown in DLG-311 before the transfer exists). */
export function nextTransferNumber(now = new Date()): string {
  const seq = transferFixtures.all().reduce((max, t) => Math.max(max, Number(t.number.split('/').pop())), 0) + 1;
  const [year, month] = now.toISOString().slice(0, 7).split('-');
  return `MM/${year}/${month}/${String(seq).padStart(4, '0')}`;
}

export interface CreateTransferInput {
  from: string;
  to: string;
  productName: string;
  quantity: number;
  /** ISO date. */
  neededBy: string;
  /** Agreed price (rebalancing proposal); defaults to the estimate. */
  price?: string;
}

/** Synchronous store write shared by DLG-310 and DLG-311 (rebalancing proposal → PROPOSED transfer). */
export function createTransferFixture(input: CreateTransferInput, createdBy = 'Marek Wiśniewski'): WarehouseTransfer {
  const number = nextTransferNumber();
  const price = input.price ?? estimateTransferPrice(input.quantity).price;
  const source = batchFixtures.find(b => b.productName === input.productName && b.warehouseCode === input.from && b.onHand > 0);
  const before = Number(source?.unitCost ?? 0);
  return transferFixtures.upsert(
    {
      id: number,
      number,
      from: input.from,
      to: input.to,
      productName: input.productName,
      quantity: input.quantity,
      status: 'PROPOSED',
      price,
      unitCostBefore: money(before),
      unitCostAfter: money(before + Number(price) / input.quantity),
      neededBy: input.neededBy,
      createdAt: new Date().toISOString(),
      createdBy,
    },
    t => t.id
  );
}

const notFound = () => new ApiError({ status: 404, code: 'NOT_FOUND', detail: 'Transfer not found' });

/** `?scenario=` frames of SCR-314: S2 `discrepancy`, S3 `failed` (S1 IN_TRANSIT is the seeded MM/2026/11/0019). */
function withScenario(transfer: WarehouseTransfer): WarehouseTransfer {
  const scenario = fixtureScenario();
  if (scenario === 'discrepancy' && transfer.status === 'IN_TRANSIT') {
    return {
      ...transfer,
      status: 'RECEIVED_WITH_DISCREPANCY',
      receivedQuantity: transfer.quantity - 4,
      receivedAt: transfer.eta,
      mmIn: `MM/${transfer.to}/${transfer.number.slice(3)}`,
    };
  }
  if (scenario === 'failed' && transfer.status === 'IN_TRANSIT') {
    return { ...transfer, status: 'FAILED', failReason: 'TRIP_CANCELLED' };
  }
  return transfer;
}

export function useWarehouseTransfersQuery() {
  const tenant = useTenantId();
  return useQuery({
    queryKey: [...queryKeys.warehouse.transferOrders(tenant), fixtureScenario()],
    queryFn: async (): Promise<WarehouseTransfer[]> => {
      if (!fixturesEnabled()) return http<WarehouseTransfer[]>('/api/v1/inventory/transfers'); // TODO(api)
      return fixtureResponse(() => (fixtureScenario() === 'empty' ? [] : transferFixtures.all()));
    },
  });
}

/** One transfer; `null` when the number is unknown (not-found frame). */
export function useWarehouseTransferQuery(id: string) {
  const tenant = useTenantId();
  return useQuery({
    queryKey: [...queryKeys.warehouse.transferOrders(tenant), 'detail', id, fixtureScenario()],
    queryFn: async (): Promise<WarehouseTransfer | null> => {
      if (!fixturesEnabled()) {
        return http<WarehouseTransfer>(`/api/v1/inventory/transfers/${encodeURIComponent(id)}`); // TODO(api)
      }
      return fixtureResponse(() => {
        const found = transferFixtures.find(t => t.id === id);
        return found ? withScenario(found) : null;
      });
    },
  });
}

function useTransferInvalidation() {
  const queryClient = useQueryClient();
  const tenant = useTenantId();
  return () =>
    Promise.all([
      queryClient.invalidateQueries({ queryKey: queryKeys.warehouse.transferOrders(tenant) }),
      queryClient.invalidateQueries({ queryKey: queryKeys.warehouse.stock(tenant) }),
    ]);
}

/** DLG-310: 422 TRANSFER_NOT_INSERTABLE when no return trip fits the date (fixture: needed within 1 day). */
export function useCreateTransferMutation() {
  const invalidate = useTransferInvalidation();
  return useMutation({
    mutationFn: async (input: CreateTransferInput): Promise<WarehouseTransfer> => {
      if (!fixturesEnabled()) {
        return http<WarehouseTransfer>('/api/v1/inventory/transfers', { method: 'POST', body: input }); // TODO(api)
      }
      return fixtureResponse(() => {
        const daysLeft = (new Date(`${input.neededBy}T23:59:59`).getTime() - Date.now()) / 86_400_000;
        if (fixtureScenario() === 'notInsertable' || daysLeft < 2) {
          throw new ApiError({
            status: 422,
            code: 'TRANSFER_NOT_INSERTABLE',
            detail: 'No return trip available before the requested date',
          });
        }
        return createTransferFixture(input);
      });
    },
    onSuccess: invalidate,
  });
}

function patchTransfer(id: string, guard: WarehouseTransferStatus[], patch: (t: WarehouseTransfer) => WarehouseTransfer) {
  const current = transferFixtures.find(t => t.id === id);
  if (!current) throw notFound();
  if (!guard.includes(current.status)) {
    throw new ApiError({ status: 409, code: 'TRANSFER_INVALID_TRANSITION', detail: `Transfer is ${current.status}` });
  }
  return transferFixtures.update(t => t.id === id, patch)!;
}

/** Destination stock: goods leave „W drodze” and land on hand. */
function landStock(transfer: WarehouseTransfer, received: number) {
  stockFixtures.update(
    s => s.productName === transfer.productName && s.warehouseCode === transfer.to,
    s => {
      const left = (s.inTransit ?? 0) - transfer.quantity;
      return { ...s, onHand: s.onHand + received, inTransit: left > 0 ? left : null };
    }
  );
}

export interface ReceiveTransferInput {
  id: string;
  /** Omitted = full quantity (SCR-314.01); lower = RECEIVED_WITH_DISCREPANCY (SCR-314.02). */
  receivedQuantity?: number;
  note?: string;
}

export function useReceiveTransferMutation() {
  const invalidate = useTransferInvalidation();
  return useMutation({
    mutationFn: async ({ id, receivedQuantity, note }: ReceiveTransferInput): Promise<WarehouseTransfer> => {
      if (!fixturesEnabled()) {
        return http<WarehouseTransfer>(`/api/v1/inventory/transfers/${encodeURIComponent(id)}/receive`, {
          method: 'POST',
          body: { receivedQuantity, note },
        }); // TODO(api)
      }
      return fixtureResponse(() => {
        const updated = patchTransfer(id, ['IN_TRANSIT'], t => {
          const received = receivedQuantity ?? t.quantity;
          return {
            ...t,
            status: received < t.quantity ? 'RECEIVED_WITH_DISCREPANCY' : 'RECEIVED',
            receivedQuantity: received,
            discrepancyNote: note,
            receivedAt: new Date().toISOString(),
            mmIn: `MM/${t.to}/${t.number.slice(3)}`,
          };
        });
        landStock(updated, updated.receivedQuantity ?? updated.quantity);
        return updated;
      });
    },
    onSuccess: invalidate,
  });
}

/** SCR-314.03 Anuluj (DLG-011): allowed until the goods are issued. */
export const CANCELLABLE_TRANSFER: WarehouseTransferStatus[] = ['PROPOSED', 'PLANNED', 'SCHEDULED'];

export function useCancelTransferMutation() {
  const invalidate = useTransferInvalidation();
  return useMutation({
    mutationFn: async ({ id }: { id: string }): Promise<WarehouseTransfer> => {
      if (!fixturesEnabled()) {
        return http<WarehouseTransfer>(`/api/v1/inventory/transfers/${encodeURIComponent(id)}/cancel`, {
          method: 'POST',
        }); // TODO(api)
      }
      return fixtureResponse(() => patchTransfer(id, CANCELLABLE_TRANSFER, t => ({ ...t, status: 'CANCELLED' })));
    },
    onSuccess: invalidate,
  });
}
