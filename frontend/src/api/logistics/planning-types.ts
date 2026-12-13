/**
 * Route planning (PF-06 / PF-01): shipment pool → planning run (VRP) → proposed trips → approved trips (kursy).
 * Shapes follow vault 82 SCR-402…406, flow 45 (run QUEUED → MATRIX → SOLVING → PROPOSED | FAILED, FALLBACK matrix).
 */

/** Vehicle classes used by the planner (TruckLoadPlan `Vehicle`). */
export type PlanVehicleType = 'SEMI' | 'TRUCK' | 'VAN';

/**
 * EU 561/2006 remedy the planner chose for a trip (note 21 §HOS, `hos/CrewPlanner`): the cheapest feasible of
 * one driver within the daily limits, one driver with daily rests on the way, or a second driver.
 */
export type CrewMode = 'SOLO' | 'OVERNIGHT_REST' | 'DOUBLE_CREW';

/** `planning_run.status` (81 §3 machine `planningRun`). */
export type PlanningRunStatus =
  | 'QUEUED'
  | 'MATRIX'
  | 'SOLVING'
  | 'PROPOSED'
  | 'APPROVED'
  | 'REJECTED'
  | 'FAILED';

/** GraphHopper matrix or the haversine × 1,3 fallback (flow 45 §2). */
export type MatrixSource = 'GRAPHHOPPER' | 'FALLBACK';

/** Shipment READY_FOR_PLANNING in the pool for a delivery date (SCR-402). */
export interface PoolShipment {
  id: string;
  /** DST/2026/11/0087 */
  number: string;
  sender: string;
  receiver: string;
  /** Szczecin → Warszawa */
  lane: string;
  /** Planning day whose pool holds the shipment (ISO date). */
  poolDate: string;
  /** ISO date of delivery. */
  date: string;
  /** Delivery window, ISO date-times. */
  windowFrom: string;
  windowTo: string;
  hu: number;
  weightKg: number;
  ldm: number;
  status: 'READY_FOR_PLANNING' | 'PLANNED';
  /** Fixture mode: purchase order shipped by this shipment (ShipmentReady from the warehouse, DLG-314). */
  orderNumber?: string;
  /** Shipment kind: ORDER (marketplace), TRANSFER or DIRECT (the carrier's own sale). */
  kind?: 'ORDER' | 'TRANSFER' | 'DIRECT';
}

/** A purchase order picked up / delivered at a stop, with its shipment (`DST/…`). */
export interface StopShipment {
  orderNumber: string;
  shipmentNumber: string;
}

/** DLG-401 Parametry przebiegu. */
export interface PlanningParams {
  /** Solver time limit in seconds. */
  timeLimitS: number;
  /** Depot set id, e.g. `SZC1+WAW1`. */
  depot: string;
  vehicleTypes: PlanVehicleType[];
  /** Backhauls / transfers (przejazdy powrotne). */
  includeBackhauls: boolean;
}

export interface PlanStop {
  seq: number;
  kind: 'PICKUP' | 'DELIVERY';
  company: string;
  /** `SZC1…`, `ul. Kolejowa 5` — shown after the company. */
  place?: string;
  /** `07:00` */
  windowFrom: string;
  windowTo: string;
  /** Planned arrival `HH:mm`. */
  eta: string;
  pallets: number;
  /** Pallets picked up for another day, e.g. `21.11`. */
  forDate?: string;
  lat: number;
  lng: number;
  /** Orders loaded / unloaded here (fixture mode: shipments from the pool). */
  shipments?: StopShipment[];
}

/** Vehicle base. Planned km includes the legs from here to the first stop and back from the last. */
export interface PlanDepot {
  /** `SZC1` */
  code: string;
  /** `SZC1 · Szczecin` */
  name: string;
  lat: number;
  lng: number;
}

/** One pallet place of the load plan; `null` = empty place. */
export interface PlanPallet {
  stop: number;
  wrongOrder?: boolean;
}

export interface TripCostShare {
  /** ZAM/2026/11/0142 */
  order: string;
  /** Share of the trip cost, proportional to C_solo (0…1). */
  share: number;
}

/** A trip proposed by a planning run (SCR-403 list, DRW-401). */
export interface PlanTrip {
  /** TR-0412 */
  id: string;
  /** Route colour slot 1…8 on the map. */
  route: number;
  vehicleType: PlanVehicleType;
  /** Plate of the vehicle chosen by the solver (may be re-assigned in DLG-405). */
  plate: string;
  driver: string | null;
  km: number;
  durationMin: number;
  /** Net PLN. */
  cost: number;
  weightKg: number;
  weightCapacityKg: number;
  ldm: number;
  ldmCapacity: number;
  stops: PlanStop[];
  slots: (PlanPallet | null)[];
  costShares: TripCostShare[];
  /**
   * Base the vehicle starts from and returns to. Null when that base has no coordinates yet
   * (the map then draws the stops only).
   */
  depot?: PlanDepot | null;
  /** Hours-of-service check result; absent on runs planned before the check existed. */
  crewMode?: CrewMode | null;
  /** Daily rests on the way (OVERNIGHT_REST), part of `durationMin`; 0 otherwise. */
  restMinutes?: number | null;
  /** Crew surcharge in PLN (overnight allowances / second driver), included in `cost`; 0 for SOLO. */
  crewExtraCost?: number | null;
}

export interface UnassignedShipment {
  number: string;
  /** `Folmax → Gdańsk` */
  summary: string;
  /** Polish reason from the solver. */
  reason: string;
}

export interface PlanningRun {
  /** Run number as string id, e.g. `1188`. */
  id: string;
  number: number;
  /** Delivery date planned (ISO date). */
  date: string;
  status: PlanningRunStatus;
  trigger: 'SCHEDULED' | 'MANUAL';
  matrixSource: MatrixSource;
  createdAt: string;
  /** When the result was computed (PROPOSED/FAILED). */
  computedAt: string | null;
  params: PlanningParams;
  shipmentsCount: number;
  trips: PlanTrip[];
  unassigned: UnassignedShipment[];
  /** Cost of serving every shipment by a solo trip (net PLN). */
  soloCost: number;
  /** Km of the naive assignment. */
  naiveKm: number;
  co2Kg: number;
  /** CO₂ of the naive assignment. */
  naiveCo2Kg: number;
  rejectReason?: string;
  rejectComment?: string;
  /** Solver error (FAILED). */
  error?: string;
  /** 0…100 while QUEUED/MATRIX/SOLVING. */
  progress?: number;
  /** Who requested the run (WS-6 §5.16); absent for the scheduled platform run. */
  requestedByEmail?: string;
  /** Who approved or rejected it. */
  decidedByEmail?: string;
}

export interface FleetVehicleOption {
  plate: string;
  type: PlanVehicleType;
  /** `ciągnik + naczepa` */
  description: string;
}

export interface DriverOption {
  id: string;
  name: string;
}

/** `trip.status` (81 §3 machine `trip`). */
export type TripStatus = 'DRAFT' | 'APPROVED' | 'IN_PROGRESS' | 'COMPLETED' | 'CANCELLED';

export type TripStopStatus = 'PENDING' | 'PICKED_UP' | 'DELIVERED' | 'DELIVERY_FAILED';

export interface TripProofOfDelivery {
  receivedBy: string;
  /** ISO date-time. */
  at: string;
  seal: string;
  sealOk: boolean;
  shortages: string | null;
  photos: number;
}

export interface TripStop extends PlanStop {
  status: TripStopStatus;
  /** Actual arrival `HH:mm`. */
  actual: string | null;
  pod?: TripProofOfDelivery;
  failureReason?: string;
}

/** Kurs (SCR-405 / SCR-406). */
export interface Trip {
  id: string;
  date: string;
  plate: string;
  vehicleType: PlanVehicleType;
  vehicleDescription: string;
  driver: string | null;
  depot: string;
  status: TripStatus;
  /** Planning run that created the trip. */
  runId: string | null;
  plannedKm: number;
  actualKm: number | null;
  plannedDurationMin: number;
  actualDurationMin: number | null;
  stops: TripStop[];
  /** Current vehicle position (IN_PROGRESS). */
  position?: { lat: number; lng: number };
  /** Hours-of-service check result (see `PlanTrip.crewMode`). */
  crewMode?: CrewMode | null;
  restMinutes?: number | null;
  /** Crew surcharge in PLN (see `PlanTrip.crewExtraCost`). */
  crewExtraCost?: number | null;
  /** The assigned driver's account is inactive: the trip stays but needs another driver (WS-6 §5.7). */
  driverInactive?: boolean;
}

/**
 * Road polyline of one planned run (`GET /planning/runs/{id}/geometry`). Display only: planned kilometres stay the
 * matrix values. `road: false` is the straight chord for a leg GraphHopper could not draw.
 */
export interface TripGeometryLeg {
  kind: 'outbound' | 'between' | 'return';
  road: boolean;
  points: { lat: number; lng: number }[];
}

export interface TripGeometry {
  id: string;
  /** GraphHopper profile of the vehicle type (`car` or `truck`), the same one the matrix used. */
  profile: string;
  legs: TripGeometryLeg[];
}

export interface RunGeometry {
  trips: TripGeometry[];
}

/** 422 from the manual reorder (DRW-401.02 → DLG-404). */
export interface ConstraintViolation {
  /** Stop that would be late (1-based position after the change). */
  position: number;
  company: string;
  movedCompany: string;
  beforeCompany: string;
  eta: string;
  windowFrom: string;
  windowTo: string;
  lateMin: number;
}
