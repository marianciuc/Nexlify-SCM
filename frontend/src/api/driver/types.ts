/** Driver app (workspace 05 · Kierowca, SCR-501…508). TODO(api): no driver endpoints yet — fixtures only. */

export type DriverTripStatus = 'PLANNED' | 'IN_PROGRESS' | 'FINISHED';
export type DriverStopType = 'pickup' | 'delivery';
/** Same vocabulary as the StopCard `State`. */
export type DriverStopStatus = 'upcoming' | 'current' | 'done' | 'failed';
export type DriverVehicleType = 'VAN' | 'TRUCK' | 'SEMI';

export interface DriverHandlingUnit {
  sscc: string;
  /** e.g. "Paleta 3". */
  label: string;
  weightKg: number;
  /** Stop sequence the unit belongs to (pickup: delivery stop; delivery: this stop). */
  forStop: number;
  scanned: boolean;
  /** Blocked by the warehouse (HU_LOCKED). */
  locked?: boolean;
}

export interface DriverSeal {
  number: string;
  photos: number;
  recordedAt: string;
}

export type DriverSealCheck = 'ok' | 'mismatch';

export type DriverFailureReason = 'NO_RECIPIENT' | 'REFUSED' | 'WRONG_ADDRESS';

export type DriverDamageKind = 'DAMAGED_PACKAGING' | 'MISSING' | 'DAMAGED_GOODS';

export interface DriverDamage {
  id: string;
  sscc: string;
  label: string;
  kind: DriverDamageKind;
  quantity: number;
  photos: number;
}

export type DriverPartialReason = 'NOT_READY' | 'DAMAGED' | 'NO_SPACE';

export interface DriverStop {
  id: string;
  sequence: number;
  type: DriverStopType;
  /** Company name; pickup stops add the site (`ChemPol S.A. · SZC1`). */
  name: string;
  site?: string;
  address: string;
  windowFrom: string;
  windowTo: string;
  pallets: number;
  weightKg: number;
  contact?: { name: string; phone: string };
  /** DST/… shipment number of a delivery. */
  shipmentNumber?: string;
  /** Purchase orders loaded / unloaded here (fixture mode: from the approved plan, api/fixture-bridge). */
  shipments?: { orderNumber: string; shipmentNumber: string }[];
  status: DriverStopStatus;
  arrivedAt?: string;
  units: DriverHandlingUnit[];
  /** Codes scanned here that do not belong to the stop (shown as error rows). */
  foreignScans: string[];
  seal?: DriverSeal;
  sealCheck?: DriverSealCheck;
  partial?: { reason: DriverPartialReason; comment: string; missing: string[] };
  failure?: { reason: DriverFailureReason; comment: string; photos: number };
  damages: DriverDamage[];
  pod?: { signerName: string; photos: number; signedAt: string };
  lat: number;
  lng: number;
  /** Planned ETA, `HH:mm`. */
  eta: string;
  /** Road distance from the previous stop. */
  legKm: number;
  legMinutes: number;
}

export interface DriverDocument {
  id: string;
  kind: 'CMR' | 'LOAD_PLAN' | 'WZ' | 'ADR';
  number: string;
  detail: string;
  /** signed: CMR signed · pdf: viewable PDF · na: not applicable. */
  state: 'signed' | 'pdf' | 'na';
}

export interface DriverTrip {
  id: string;
  number: string;
  /** ISO date of the trip. */
  date: string;
  vehiclePlate: string;
  vehicleType: DriverVehicleType;
  plannedSeal: string;
  depot: string;
  startTime: string;
  distanceKm: number;
  durationMinutes: number;
  status: DriverTripStatus;
  startOdometer?: number;
  endOdometer?: number;
  startedAt?: string;
  finishedAt?: string;
  /** Last known odometer (prefills the steppers). */
  odometer: number;
  stops: DriverStop[];
  documents: DriverDocument[];
}

/** Road polyline of the current leg (`GET /driver/trip/leg`). `road: false` is a straight chord. */
export interface DriverLegGeometry {
  road: boolean;
  points: { lat: number; lng: number }[];
}

/** Result of a scan on SCR-503 (85: HU_UNKNOWN / HU_WRONG_STOP / HU_LOCKED). */
export type DriverScanResult =
  | { ok: true; unit: DriverHandlingUnit }
  | {
      ok: false;
      code: 'HU_UNKNOWN' | 'HU_WRONG_STOP' | 'HU_LOCKED' | 'HU_DUPLICATE';
      sscc: string;
      stop?: number;
    };

/** One action waiting in the offline queue. */
export interface DriverQueuedAction {
  id: string;
  type: string;
  payload: unknown;
  queuedAt: string;
}
