/**
 * Logistics operations beyond the planner (vault 82 SCR-401, 404, 407–418; flows 45, 42, 41):
 * reports, shipment pool, live map, fleet catalogue (vehicles, vehicle types, drivers, depots), dock slots,
 * pool transfers, at-risk shipments, transport documents, planning settings.
 */

/** Vehicle type catalogue codes (82 SCR-410). */
export type VehicleTypeCode = 'VAN_3_5T' | 'TRUCK_12T' | 'SEMI_13_6' | 'CONTAINER_40HC';

/** GraphHopper routing profile. */
export type RoutingProfile = 'car' | 'truck';

/** SCR-410 / DLG-407: parameters the VRP optimiser uses. */
export interface VehicleTypeSpec {
  code: VehicleTypeCode;
  /** `TRUCK 12 t` */
  label: string;
  payloadKg: number;
  pallets: number;
  ldm: number;
  profile: RoutingProfile;
  /** Net PLN per km. */
  ratePerKm: number;
  /** Net PLN per hour. */
  ratePerHour: number;
  /** kg CO₂ per km. */
  co2PerKm: number;
  sealRequired: boolean;
  /** CONTAINER_40HC: used only for port transport. */
  optional?: boolean;
}

/** `RETIRED`: taken out of the fleet for good (WS-6 "Wycofaj"); the row stays because trips refer to it. */
export type FleetVehicleStatus = 'AVAILABLE' | 'ON_ROUTE' | 'SERVICE' | 'RETIRED';

export interface FleetVehicle {
  /** Slug of the plate, e.g. `zs-4521k`. */
  id: string;
  plate: string;
  typeCode: VehicleTypeCode;
  /** `ciągnik + naczepa` */
  description: string;
  /** Depot code, e.g. `SZC1`. */
  depot: string;
  status: FleetVehicleStatus;
  /** SERVICE: ISO date the service ends. */
  serviceUntil?: string | null;
  /** Nearest trip (kurs) using the vehicle. */
  nextTrip: { id: string; date: string } | null;
}

export interface VehicleTripRow {
  id: string;
  date: string;
  /** `SZC1 → Łódź → Warszawa → Grodzisk` */
  route: string;
  km: number;
  /** Weight fill 0…1. */
  fill: number;
}

/** SCR-409 Pojazd — szczegóły. */
export interface VehicleDetail extends FleetVehicle {
  type: VehicleTypeSpec;
  /** Month the stats cover (`2026-11`). */
  month: string;
  tripsMonth: number;
  tripsWeek: number;
  kmMonth: number;
  /** Average weight fill 0…1. */
  fill: number;
  recentTrips: VehicleTripRow[];
}

export interface VehicleInput {
  /** Present when editing. */
  id?: string;
  plate: string;
  typeCode: VehicleTypeCode;
  depot: string;
}

/** `INACTIVE`: the account lost the FLEET_DRIVER role or was deactivated; not assigned to trips (WS-6 §5.7). */
export type FleetDriverStatus = 'ACTIVE' | 'ON_ROUTE' | 'INVITED' | 'INACTIVE';

/** SCR-411: account with role DRIVER. */
export interface FleetDriver {
  id: string;
  name: string;
  phone: string;
  email: string;
  depot: string | null;
  status: FleetDriverStatus;
  nextTripId: string | null;
  /** Licence categories (`C`, `CE`), edited by the manager on the driver card. */
  categories: string[];
}

/** `PUT /drivers/{slug}` (`DriverCardInput`): depot and categories of the driver card. */
export interface DriverCardInput {
  depot: string | null;
  categories: string[];
}

export interface DriverInviteInput {
  name: string;
  phone: string;
  email: string;
  depot: string | null;
}

/** SCR-412 Bazy (depoty). */
export interface Depot {
  /** `POZ1` */
  code: string;
  /** `POZ1 · Poznań` */
  name: string;
  address: string;
  lat: number;
  lng: number;
}

export interface DepotInput {
  /** Present when editing. */
  code?: string;
  name: string;
  address: string;
  /** `52.3842, 16.8754`; empty = geocoded from the address. */
  coordinates: string;
}

// ------------------------------------------------------------------------------------------- pool (SCR-404)

export type DeliveryRisk = 'LOW' | 'MEDIUM' | 'HIGH';

/** Shipment statuses shown in the pool (subset of the `shipment` machine). */
export type PoolShipmentStatus = 'AWAITING_READINESS' | 'READY_FOR_PLANNING' | 'PLANNED';

export interface PoolHandlingUnit {
  sscc: string;
  /** `EUR 1200×800` */
  kind: string;
  weightKg: number;
}

export interface PoolListShipment {
  id: string;
  number: string;
  sender: string;
  receiver: string;
  /** Pool (planning) date, ISO. */
  poolDate: string;
  windowFrom: string;
  windowTo: string;
  hu: number;
  weightKg: number;
  status: PoolShipmentStatus;
  risk: DeliveryRisk;
  units: PoolHandlingUnit[];
  /** Order number (`ZAM/…`, or `ZS/…` of a direct sale). */
  orderNumber?: string | null;
  /** Shipment kind: ORDER (marketplace), TRANSFER or DIRECT (the carrier's own sale). */
  kind?: 'ORDER' | 'TRANSFER' | 'DIRECT';
}

// ------------------------------------------------------------------------------------------- reports (SCR-401)

export interface ReportRun {
  id: string;
  number: number;
  date: string;
  trips: number;
  shipments: number;
  /** Net PLN. */
  cost: number;
  savings: number;
}

/** SCR-401: only completed trips (82). KPI fields are `null` when there is not enough data (S: KPI null). */
export interface LogisticsReport {
  /** `2026-11` */
  month: string;
  /** Last day with data (ISO date). */
  to: string | null;
  savings: number | null;
  /** Savings vs solo trips, fraction (0,32). */
  savingsShare: number | null;
  runs: number;
  trips: number;
  savedKm: number | null;
  savedKmShare: number | null;
  /** Weight fill 0…1. */
  fill: number | null;
  fillDeltaPp: number | null;
  ldmFill: number | null;
  otif: number | null;
  otifDeltaPp: number | null;
  /** Monthly plan cost vs solo trips (zł), 6 months back. */
  costSeries: { month: string; plan: number; solo: number }[];
  /** Empty-running share in %, this year vs last year. */
  emptySeries: { month: string; current: number; previous: number }[];
  runsList: ReportRun[];
}

// ------------------------------------------------------------------------------------------- live map (SCR-407)

export interface LiveVehicle {
  tripId: string;
  plate: string;
  route: number;
  lat: number;
  lng: number;
  /** Current stop (1-based) and total. */
  stop: number;
  stops: number;
  /** ETA at the next stop `HH:mm`. */
  eta: string;
  /** Minutes behind the planned ETA (0 = on time). */
  delayMin: number;
  /** ISO date-time of the last GPS fix. */
  lastSignalAt: string;
  km: number;
}

/** No GPS signal for more than 5 min (82 SCR-407 S). */
export const LIVE_SIGNAL_LOST_MS = 5 * 60 * 1000;

// ------------------------------------------------------------------------------------------- docks (SCR-413)

export type DockBoardSlotStatus = 'PROPOSED' | 'CONFIRMED' | 'IN_LOADING' | 'LOADED' | 'SHORT_LOADED' | 'CANCELLED';

export interface DockBoardSlot {
  id: string;
  dock: string;
  start: string;
  end: string;
  /** `DST/0087` */
  ref: string | null;
  status: DockBoardSlotStatus;
}

/** Slot proposed to a seller's warehouse for D+1 (confirmation until 18:00). */
export interface DockConfirmation {
  id: string;
  /** `SZC1 · ChemPol S.A.` */
  warehouse: string;
  dock: string;
  start: string;
  end: string;
  tripId: string;
  status: DockBoardSlotStatus;
  /** 422 DOCK_SLOT_INFEASIBLE from the seller's change. */
  infeasible?: boolean;
  /** ISO date-time of the last reminder. */
  remindedAt?: string | null;
}

export interface DockBoard {
  date: string;
  /** Confirmation deadline `HH:mm`. */
  deadline: string;
  docks: string[];
  slots: DockBoardSlot[];
  confirmations: DockConfirmation[];
}

export interface DockReminderResult {
  sent: number;
  infeasible: string[];
}

// ------------------------------------------------------------------------------------------- transfers (SCR-414)

export type PoolTransferStatus = 'INSERTED' | 'IN_POOL' | 'NOT_INSERTABLE';

export interface PoolTransfer {
  id: string;
  /** MM/2026/11/0019 */
  number: string;
  from: string;
  to: string;
  pallets: number;
  weightKg: number;
  ldm: number;
  dueDate: string;
  status: PoolTransferStatus;
  /** INSERTED: trip and stops; IN_POOL: proposed trip. */
  tripId: string | null;
  stopFrom?: number;
  stopTo?: number;
  /** Net PLN; null when not insertable. */
  price: number | null;
  insertedAt?: string | null;
}

// ------------------------------------------------------------------------------------------- at risk (SCR-415)

export type AtRiskAction = 'NOTIFY' | 'SHIFT_WINDOW' | 'REPLAN';

export interface AtRiskShipment {
  id: string;
  number: string;
  receiver: string;
  sender: string;
  windowFrom: string;
  windowTo: string;
  /** Slack in minutes (negative = late). */
  slackMin: number;
  risk: Exclude<DeliveryRisk, 'LOW'>;
  /** Polish cause from the ETA engine. */
  cause: string;
  tripId: string | null;
  /** Window proposed by "Przesuń okno" (`HH:mm`). */
  proposedWindow: { from: string; to: string };
  /** Date proposed by "Przeplanuj" (ISO). */
  replanDate: string;
  /** Last action taken. */
  notifiedAt?: string | null;
}

export interface AtRiskActionInput {
  id: string;
  action: AtRiskAction;
  message: string;
}

// ------------------------------------------------------------------------------------------- documents (SCR-416)

export type TransportDocumentKind = 'CMR' | 'LOAD_PLAN' | 'WZ' | 'PACKING_LIST' | 'POD';
export type TransportDocumentStatus = 'ISSUED' | 'SIGNED' | 'DONE' | 'APPROVED' | 'DELIVERED';

export interface TransportDocument {
  id: string;
  number: string;
  kind: TransportDocumentKind;
  tripId: string;
  tripDate: string;
  /** Stop sequence; null = whole trip. */
  stop: number | null;
  stopName: string | null;
  createdAt: string;
  status: TransportDocumentStatus;
}

// ------------------------------------------------------------------------------------------- settings (SCR-418)

export interface PlanningSettings {
  /** `15:00` */
  runTime: string;
  cutOff: string;
  /** Transport margin m (fraction). */
  margin: number;
  /** Savings share for the buyer d_share (fraction). */
  dShare: number;
  /** Forecast fill ŝ. */
  forecastFill: number;
  timeLimitS: number;
}

/**
 * Crew rates — economics of the EU 561 remedies (overnight rest away from the depot, double crew, overtime).
 * `GET|PUT /api/v1/logistics/planning/settings/crew-rates`; editable by the operator, applied from the next planning run.
 */
export interface CrewRates {
  /** PLN per daily rest taken away from the depot (0–100 000, 2 decimals). */
  overnightAllowance: number;
  /** PLN per hour for the second driver of a double crew (0–10 000, 2 decimals). */
  secondDriverPerHour: number;
  /** Multiplier for driving/working time above the target shift (1–5, up to 3 decimals). */
  overtimeFactor: number;
  /** ISO instant of the last change; `null` while the defaults from the service configuration are in force. */
  updatedAt: string | null;
}

/** PUT body of the crew rates (DLG-less inline form on SCR-418). */
export type CrewRatesInput = Omit<CrewRates, 'updatedAt'>;
