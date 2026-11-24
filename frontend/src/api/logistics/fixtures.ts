import { createFixtureCollection } from '@/api/fixture-store';

import type { EcmrDocument, LogisticsTrip, Shipment, Vehicle } from './types';

// TODO(api): legacy demo logistics data (to be replaced by TR-0412 / DST/2026/11/0087 demo set).
export const INITIAL_SHIPMENTS: Shipment[] = [
    {
        id: '1',
        trackingNumber: 'TRK-PL-88219',
        orderNumber: 'ORD-2026-0893',
        carrier: 'Nexlify Fleet Express',
        origin: 'Warszawa (DC-01)',
        destination: 'Gdańsk Port',
        distanceKm: 342.5,
        eta: '1h 15m remaining',
        vehicle: 'WI 49102 (Scania R450)',
        status: 'IN_TRANSIT',
    },
    {
        id: '2',
        trackingNumber: 'TRK-PL-88220',
        orderNumber: 'ORD-2026-0892',
        carrier: 'Baltic Heavy Freight',
        origin: 'Szczecin Hub',
        destination: 'Katowice',
        distanceKm: 528.0,
        eta: 'Tomorrow, 09:00',
        vehicle: 'ZS 8831A (Volvo FH)',
        status: 'PLANNED',
    },
    {
        id: '3',
        trackingNumber: 'TRK-PL-88218',
        orderNumber: 'ORD-2026-0888',
        carrier: 'Nexlify Fleet Express',
        origin: 'Warszawa (DC-01)',
        destination: 'Poznań Logistics Hub',
        distanceKm: 310.2,
        eta: 'Delivered',
        vehicle: 'WI 30219 (MAN TGX)',
        status: 'DELIVERED',
    },
];

export const INITIAL_ECMR: EcmrDocument[] = [
    {
        id: 'cmr-01',
        cmrNumber: 'CMR-PL-2026-9912',
        orderNumber: 'ORD-2026-0891',
        carrierName: 'Nexlify Fleet Express (WI 49102)',
        consigneeName: 'Baltic Retail Group Sp. z o.o.',
        destinationCity: 'Warszawa DC (Gate 4)',
        signatureStatus: 'SIGNED_ON_GLASS',
        signedTimestamp: '2026-09-24 14:15 CEST',
    },
    {
        id: 'cmr-02',
        cmrNumber: 'CMR-PL-2026-9913',
        orderNumber: 'ORD-2026-0893',
        carrierName: 'Nexlify Fleet Express (WI 49102)',
        consigneeName: 'Pomerania Foods Sp. k.',
        destinationCity: 'Gdańsk Port Terminal',
        signatureStatus: 'PENDING_UNLOADING',
    },
];

export const INITIAL_FLEET: Vehicle[] = [
    {
        id: 'veh-01',
        plateNumber: 'WI 49102',
        makeModel: 'Scania R450 Streamline (Euro 6)',
        type: 'HEAVY_TRUCK',
        maxPayloadKg: 24000,
        cargoVolumeM3: 92.0,
        assignedDriver: 'Tomasz Lewandowski',
        fuelType: 'Diesel (Euro 6)',
        inspectionExpiry: '2027-04-15',
        status: 'ACTIVE_ON_ROAD',
    },
    {
        id: 'veh-02',
        plateNumber: 'ZS 8831A',
        makeModel: 'Volvo FH 500 Globetrotter',
        type: 'HEAVY_TRUCK',
        maxPayloadKg: 24000,
        cargoVolumeM3: 92.0,
        assignedDriver: 'Paweł Kamiński',
        fuelType: 'Diesel (Euro 6)',
        inspectionExpiry: '2027-02-10',
        status: 'AVAILABLE_DEPOT',
    },
    {
        id: 'veh-03',
        plateNumber: 'WI 30219',
        makeModel: 'MAN TGX 18.440 EfficientLine',
        type: 'HEAVY_TRUCK',
        maxPayloadKg: 24000,
        cargoVolumeM3: 92.0,
        assignedDriver: 'Michał Wójcik',
        fuelType: 'Diesel (Euro 6)',
        inspectionExpiry: '2026-11-20',
        status: 'AVAILABLE_DEPOT',
    },
];

// Moved from service/logistics/route-data.ts
export const INITIAL_ROUTES: LogisticsTrip[] = [
  { id: 'rot-01', routeCode: 'ROT-WAW-GDA-01', origin: 'Central DC Warszawa (WH-WAW-01)', destination: 'Gdańsk Sea Port Terminal', vehicle: 'WI 49102 (Scania R450)', driver: 'Tomasz Lewandowski', distanceKm: 342.5, durationHours: 4.2, stopsCount: 3, co2EmissionsKg: 38.4, status: 'ACTIVE_IN_TRANSIT' },
  { id: 'rot-02', routeCode: 'ROT-SZC-KTW-02', origin: 'Port Logistics Hub Szczecin (WH-SZC-02)', destination: 'Silesia Logistics Hub Katowice', vehicle: 'ZS 8831A (Volvo FH 500)', driver: 'Paweł Kamiński', distanceKm: 528, durationHours: 6.5, stopsCount: 2, co2EmissionsKg: 59.2, status: 'PLANNED' },
  { id: 'rot-03', routeCode: 'ROT-WAW-POZ-03', origin: 'Central DC Warszawa (WH-WAW-01)', destination: 'Poznań Logistics Center', vehicle: 'WI 30219 (MAN TGX 18.440)', driver: 'Marek Szymański', distanceKm: 310.2, durationHours: 3.8, stopsCount: 1, co2EmissionsKg: 34.8, status: 'COMPLETED' },
];

export const shipmentsFixtures = createFixtureCollection<Shipment>(() => INITIAL_SHIPMENTS);
export const ecmrFixtures = createFixtureCollection<EcmrDocument>(() => INITIAL_ECMR);
export const fleetFixtures = createFixtureCollection<Vehicle>(() => INITIAL_FLEET);
export const tripsFixtures = createFixtureCollection<LogisticsTrip>(() => INITIAL_ROUTES);
