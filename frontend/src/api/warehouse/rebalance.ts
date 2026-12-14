import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';

import { fixtureScenario } from '@/api/fixture-scenario';
import { createFixtureCollection, fixtureResponse } from '@/api/fixture-store';
import { fixturesEnabled } from '@/api/fixtures-mode';
import { ApiError, http } from '@/api/http';
import { queryKeys } from '@/api/query-keys';
import { useTenantId } from '@/api/tenant';

import { createTransferFixture, type WarehouseTransfer } from './transfers';

// ================================================================ SCR-315 / DLG-311 / DLG-312 / DRW-301 (PF-11)
// TODO(api): rebalancing endpoints (REQ-045) do not exist yet; fixture mode serves the Figma demo data.

export interface RebalanceSide {
  warehouseCode: string;
  /** Days of cover at the current sales rate. */
  coverDays: number;
  /** Units on hand (shown when the API sends it). */
  onHand?: number;
}

export interface RebalanceProposal {
  id: string;
  productName: string;
  donor: RebalanceSide;
  recipient: RebalanceSide;
  quantity: number;
  /** Recipient cover after the transfer (days). */
  coverAfterDays?: number;
  /** Avoided lost sales — decimal string (💰). */
  benefit: string;
  /** Transfer price max(150; ΔC × 1,1) — decimal string (💰). */
  price: string;
  /** ISO instant; after it the proposal is recomputed. */
  validUntil: string;
}

export interface RebalanceThresholds {
  /** Recipient: propose when cover drops below (days). */
  minCoverDays: number;
  /** Donor: must have more than (days). */
  maxCoverDays: number;
  /** Cover the recipient should reach (days). */
  targetCoverDays: number;
  /** Daily automatic proposals at 06:00. */
  autoPropose: boolean;
}

const INITIAL_PROPOSALS: RebalanceProposal[] = [
  {
    id: 'rbl-chempol-waw1',
    productName: 'Środek czyszczący ChemPol Pro 5 l',
    donor: { warehouseCode: 'SZC1', coverDays: 46, onHand: 520 },
    recipient: { warehouseCode: 'WAW1', coverDays: 4, onHand: 60 },
    quantity: 120,
    coverAfterDays: 14,
    benefit: '1386.00',
    price: '150.00',
    validUntil: '2026-11-23T18:00:00+01:00',
  },
  {
    id: 'rbl-folia-waw1',
    productName: 'Folia stretch 23 µm, 500 mm, 2,4 kg',
    donor: { warehouseCode: 'SZC1', coverDays: 29 },
    recipient: { warehouseCode: 'WAW1', coverDays: 6 },
    quantity: 240,
    benefit: '412.80',
    price: '218.90',
    validUntil: '2026-11-23T18:00:00+01:00',
  },
];

export const rebalanceFixtures = createFixtureCollection<RebalanceProposal>(() => INITIAL_PROPOSALS);
export const rebalanceThresholdFixtures = createFixtureCollection<RebalanceThresholds>(() => [
  { minCoverDays: 7, maxCoverDays: 21, targetCoverDays: 14, autoPropose: true },
]);

export function useRebalanceProposalsQuery() {
  const tenant = useTenantId();
  return useQuery({
    queryKey: [...queryKeys.warehouse.rebalance(tenant), fixtureScenario()],
    queryFn: async (): Promise<RebalanceProposal[]> => {
      if (!fixturesEnabled()) return http<RebalanceProposal[]>('/api/v1/inventory/rebalance/proposals'); // TODO(api)
      return fixtureResponse(() => (fixtureScenario() === 'empty' ? [] : rebalanceFixtures.all()));
    },
  });
}

export function useRebalanceThresholdsQuery() {
  const tenant = useTenantId();
  return useQuery({
    queryKey: [...queryKeys.warehouse.rebalance(tenant), 'thresholds'],
    queryFn: async (): Promise<RebalanceThresholds> => {
      if (!fixturesEnabled()) return http<RebalanceThresholds>('/api/v1/inventory/rebalance/thresholds'); // TODO(api)
      return fixtureResponse(() => rebalanceThresholdFixtures.all()[0]!);
    },
  });
}

function useRebalanceInvalidation() {
  const queryClient = useQueryClient();
  const tenant = useTenantId();
  return () =>
    Promise.all([
      queryClient.invalidateQueries({ queryKey: queryKeys.warehouse.rebalance(tenant) }),
      queryClient.invalidateQueries({ queryKey: queryKeys.warehouse.transferOrders(tenant) }),
    ]);
}

const take = (id: string): RebalanceProposal => {
  const proposal = rebalanceFixtures.find(p => p.id === id);
  if (!proposal || fixtureScenario() === 'stale') {
    throw new ApiError({ status: 409, code: 'PROPOSAL_STALE', detail: 'Stock levels changed since the proposal' });
  }
  rebalanceFixtures.set(rebalanceFixtures.all().filter(p => p.id !== id));
  return proposal;
};

/** DLG-311: the proposal becomes a PROPOSED transfer (→ SCR-314); 409 PROPOSAL_STALE when stock changed. */
export function useAcceptRebalanceMutation() {
  const invalidate = useRebalanceInvalidation();
  return useMutation({
    mutationFn: async ({ id }: { id: string }): Promise<WarehouseTransfer> => {
      if (!fixturesEnabled()) {
        return http<WarehouseTransfer>(`/api/v1/inventory/rebalance/proposals/${encodeURIComponent(id)}/accept`, {
          method: 'POST',
        }); // TODO(api)
      }
      return fixtureResponse(() => {
        const proposal = take(id);
        return createTransferFixture({
          from: proposal.donor.warehouseCode,
          to: proposal.recipient.warehouseCode,
          productName: proposal.productName,
          quantity: proposal.quantity,
          neededBy: proposal.validUntil.slice(0, 10),
          price: proposal.price,
        });
      });
    },
    onSuccess: invalidate,
  });
}

export interface RejectRebalanceInput {
  id: string;
  reason?: string;
  comment?: string;
}

/** DLG-312: similar proposals are suppressed for 14 days (server side). */
export function useRejectRebalanceMutation() {
  const invalidate = useRebalanceInvalidation();
  return useMutation({
    mutationFn: async ({ id, reason, comment }: RejectRebalanceInput) => {
      if (!fixturesEnabled()) {
        return http(`/api/v1/inventory/rebalance/proposals/${encodeURIComponent(id)}/reject`, {
          method: 'POST',
          body: { reason, comment },
        }); // TODO(api)
      }
      return fixtureResponse(() => take(id));
    },
    onSuccess: invalidate,
  });
}

/** DRW-301. */
export function useSaveRebalanceThresholdsMutation() {
  const invalidate = useRebalanceInvalidation();
  return useMutation({
    mutationFn: async (input: RebalanceThresholds) => {
      if (!fixturesEnabled()) {
        return http('/api/v1/inventory/rebalance/thresholds', { method: 'PUT', body: input }); // TODO(api)
      }
      return fixtureResponse(() => {
        rebalanceThresholdFixtures.set([input]);
        return input;
      });
    },
    onSuccess: invalidate,
  });
}
