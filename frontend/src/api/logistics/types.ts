export type { RouteOptimizationResult, Shipment } from '@/types/scm-domain';

export interface RouteOptimizationRequest {
    origin: string;
    destination: string;
    vehicleType?: string;
    maxWeightKg?: number;
}

export interface RouteCalculationPayload {
    origin: string;
    destination: string;
    optimalProfile?: string;
}

export interface RouteCalculationResult {
    distanceKm: number;
    timeMinutes: number;
    co2EmissionsKg: number;
    estimatedCostPln: number;
    profile: string;
    viaExpressways: boolean;
    tollRoadsUsed: boolean;
}

export interface EcmrDocument {
    id: string;
    cmrNumber: string;
    orderNumber: string;
    carrierName: string;
    consigneeName: string;
    destinationCity: string;
    signatureStatus: 'SIGNED_ON_GLASS' | 'PENDING_UNLOADING';
    signedTimestamp?: string;
    discrepancyNote?: string;
}

export interface Vehicle {
    id: string;
    plateNumber: string;
    makeModel: string;
    type: 'HEAVY_TRUCK' | 'MEDIUM_VAN' | 'ELECTRIC_VAN';
    maxPayloadKg: number;
    cargoVolumeM3: number;
    assignedDriver: string;
    fuelType: string;
    inspectionExpiry: string;
    status: 'ACTIVE_ON_ROAD' | 'AVAILABLE_DEPOT' | 'IN_MAINTENANCE';
}

export interface LogisticsTrip {
  id: string;
  routeCode: string;
  origin: string;
  destination: string;
  vehicle: string;
  driver: string;
  distanceKm: number;
  durationHours: number;
  stopsCount: number;
  co2EmissionsKg: number;
  status: 'ACTIVE_IN_TRANSIT' | 'PLANNED' | 'COMPLETED';
}
