import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { toast } from 'sonner';

import { fixtureId, fixtureResponse } from '@/api/fixture-store';
import { fixturesEnabled } from '@/api/fixtures-mode';
import { http, pageContent } from '@/api/http';
import { ordersFixtures } from '@/api/orders/fixtures';
import { queryKeys } from '@/api/query-keys';
import { useTenantId } from '@/api/tenant';
import type { OrderStatus } from '@/types/scm-domain';

import { ecmrFixtures, fleetFixtures, shipmentsFixtures, tripsFixtures } from './fixtures';
import type {
    EcmrDocument,
    LogisticsTrip,
    RouteCalculationResult,
    RouteOptimizationRequest,
    RouteOptimizationResult,
    Shipment,
    Vehicle,
} from './types';

// eslint-disable-next-line @typescript-eslint/no-explicit-any
function normalizeShipment(item: any): Shipment {
    return {
        id: item.id,
        trackingNumber: item.trackingNumber ?? item.id,
        orderNumber: item.orderNumber ?? '',
        carrier: item.carrier ?? '',
        origin: item.origin ?? '',
        destination: item.destination ?? '',
        distanceKm: Number(item.distanceKm ?? 0),
        eta: item.eta ?? '',
        vehicle: item.vehicle ?? '',
        status: item.status ?? 'PLANNED',
    };
}

export function useShipmentsQuery() {
    const tenant = useTenantId();
    return useQuery<Shipment[]>({
        queryKey: queryKeys.logistics.shipments(tenant),
        queryFn: async () => {
            if (fixturesEnabled()) return fixtureResponse(() => shipmentsFixtures.all());
            const response = await http<{ content?: unknown[] } | unknown[]>('/api/v1/logistics/shipments', {
                query: { page: 0, size: 20 },
            });
            return pageContent(response).map(normalizeShipment);
        },
        staleTime: 30 * 1000,
    });
}

export function useOptimizeRouteMutation() {
    return useMutation({
        mutationFn: async (req: RouteOptimizationRequest): Promise<RouteOptimizationResult> => {
            const body = { origin: req.origin, destination: req.destination, optimalProfile: req.vehicleType || 'truck_heavy_40t' };
            const res: RouteCalculationResult = fixturesEnabled()
                ? await fixtureResponse<RouteCalculationResult>({
                      distanceKm: 342.5,
                      timeMinutes: 252,
                      co2EmissionsKg: 38.4,
                      estimatedCostPln: 1890,
                      profile: body.optimalProfile,
                      viaExpressways: true,
                      tollRoadsUsed: true,
                  })
                : await http<RouteCalculationResult>('/api/v1/logistics/routes/calculate', { method: 'POST', body });
            if (!res || !res.distanceKm) throw new Error('Route calculation returned no result');
            return {
                distanceKm: res.distanceKm,
                durationHours: Number((res.timeMinutes / 60).toFixed(1)),
                costPln: res.estimatedCostPln,
                co2Kg: res.co2EmissionsKg,
            };
        },
    });
}

// ---------- Trips (planned routes) ----------
// TODO(api): trips list/detail endpoints (logistic service) — fixtures only for now.

export function useTripsQuery() {
    const tenant = useTenantId();
    return useQuery<LogisticsTrip[]>({
        queryKey: queryKeys.logistics.trips(tenant),
        queryFn: () => fixtureResponse(() => tripsFixtures.all()),
        staleTime: 60 * 1000,
    });
}

// ---------- e-CMR ----------
// TODO(api): transport documents endpoints — fixtures only for now.

export function useEcmrQuery() {
    const tenant = useTenantId();
    return useQuery<EcmrDocument[]>({
        queryKey: queryKeys.logistics.ecmr(tenant),
        queryFn: () => fixtureResponse(() => ecmrFixtures.all()),
        staleTime: 60 * 1000,
    });
}

export function useCreateEcmrMutation() {
    const queryClient = useQueryClient();
    const tenant = useTenantId();

    return useMutation({
        mutationFn: async (doc: Partial<EcmrDocument>) =>
            fixtureResponse(() =>
                ecmrFixtures.upsert(
                    {
                        id: doc.id ?? fixtureId('cmr'),
                        cmrNumber: doc.cmrNumber ?? `CMR-PL-2026-${Math.floor(1000 + Math.random() * 9000)}`,
                        orderNumber: doc.orderNumber ?? '',
                        carrierName: doc.carrierName ?? '',
                        consigneeName: doc.consigneeName ?? '',
                        destinationCity: doc.destinationCity ?? '',
                        signatureStatus: 'PENDING_UNLOADING',
                    },
                    (d) => d.id,
                ),
            ),
        onSuccess: async (created) => {
            await queryClient.invalidateQueries({ queryKey: queryKeys.logistics.ecmr(tenant) });
            toast.success(`Накладная e-CMR ${created.cmrNumber} создана для рейса!`);
        },
    });
}

export function useSignEcmrMutation() {
    const queryClient = useQueryClient();
    const tenant = useTenantId();

    return useMutation({
        mutationFn: async ({ cmrId, signerName }: { cmrId: string; signerName: string }) =>
            fixtureResponse(() => {
                const timestamp = new Date().toLocaleTimeString();
                const signed = ecmrFixtures.update(
                    (doc) => doc.id === cmrId,
                    (doc) => ({ ...doc, signatureStatus: 'SIGNED_ON_GLASS', signedTimestamp: `${timestamp} (${signerName})` }),
                );
                if (signed) {
                    ordersFixtures.update(
                        (o) => o.orderNumber === signed.orderNumber,
                        (o) => ({ ...o, status: 'COMPLETED' as OrderStatus }),
                    );
                }
                return signed;
            }),
        onSuccess: async () => {
            await Promise.all([
                queryClient.invalidateQueries({ queryKey: queryKeys.logistics.ecmr(tenant) }),
                queryClient.invalidateQueries({ queryKey: queryKeys.orders.all(tenant) }),
            ]);
            toast.success('e-CMR успешно подписан (POD подтвержден)! Заказ переведен в статус COMPLETED.');
        },
    });
}

// ---------- Fleet ----------
// TODO(api): GET /api/v1/logistics/fleet exists but its DTO is not mapped to Vehicle yet; no create endpoint.

export function useFleetQuery() {
    const tenant = useTenantId();
    return useQuery<Vehicle[]>({
        queryKey: queryKeys.logistics.fleet(tenant),
        queryFn: () => fixtureResponse(() => fleetFixtures.all()),
        staleTime: 60 * 1000,
    });
}

export function useCreateVehicleMutation() {
    const queryClient = useQueryClient();
    const tenant = useTenantId();

    return useMutation({
        mutationFn: async (vehicle: Vehicle) => fixtureResponse(() => fleetFixtures.upsert(vehicle, (v) => v.id)),
        onSuccess: async (vehicle) => {
            await queryClient.invalidateQueries({ queryKey: queryKeys.logistics.fleet(tenant) });
            toast.success(`Транспортное средство ${vehicle.plateNumber} (${vehicle.makeModel}) зарегистрировано в автопарке!`);
        },
    });
}
