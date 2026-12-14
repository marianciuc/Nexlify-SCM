/* Dev gallery — Phase 3b: domain components for Logistics, Warehouse and Driver (Figma 19:2481, 21:2708). */
import * as React from 'react';

import {
  type CapturedPhoto,
  OfflineBanner,
  PhotoCapture,
  ScannerView,
  SignaturePad,
  StopCard,
} from '@/components/domain/driver';
import {
  LoadBar,
  MapPanel,
  RouteLegendItem,
  TruckLoadPlan,
  type LoadMetric,
  type MapDelivery,
  type MapPanelMode,
  type MapRoute,
  type MapVehicle,
  type TruckPallet,
} from '@/components/domain/logistics';
import {
  BatchTraceGraph,
  CostAllocationTable,
  DockTimeline,
  HuScanList,
  type CostAllocationRow,
  type DockSlot,
  type HuScanItem,
} from '@/components/domain/warehouse';

// ------------------------------------------------------------------------------------------- demo data

const DEPOT = { lat: 52.1883, lng: 20.9131, name: 'MAG-WAW-01 · ul. Szyszkowa 35' };

const ROUTES: MapRoute[] = [
  {
    id: 'tr-0411',
    number: 1,
    name: 'TR-0411 · WX 12341',
    depot: DEPOT,
    stops: [
      { id: 's1', name: 'Delikatesy Centrum, Grójecka 12', lat: 52.214, lng: 20.98, eta: '08:40' },
      {
        id: 's2',
        name: 'Hurtownia Bracia Nowak, Kolejowa 5',
        lat: 52.247,
        lng: 21.012,
        eta: '09:25',
      },
      { id: 's3', name: 'Market Mokotów, Puławska 140', lat: 52.282, lng: 21.07, eta: '10:10' },
      { id: 's4', name: 'Sklep Praga, Targowa 22', lat: 52.296, lng: 21.14, eta: '10:55' },
    ],
  },
  {
    id: 'tr-0412',
    number: 2,
    name: 'TR-0412 · WX 12342',
    depot: DEPOT,
    stops: [
      { id: 's1', name: 'ChemPol S.A., Łopuszańska 38', lat: 52.181, lng: 21.0, eta: '08:30' },
      { id: 's2', name: 'Budmat, Wał Miedzeszyński 400', lat: 52.2, lng: 21.1, eta: '09:20' },
      { id: 's3', name: 'PakPol Sp.j., Płowiecka 9', lat: 52.218, lng: 21.19, eta: '10:05' },
      { id: 's4', name: 'Delikatesy Wawer, Patriotów 80', lat: 52.235, lng: 21.27, eta: '11:00' },
    ],
  },
  {
    id: 'tr-0413',
    number: 3,
    name: 'TR-0413 · WX 12343',
    depot: DEPOT,
    stops: [
      { id: 's1', name: 'Bielany, Kasprowicza 60', lat: 52.258, lng: 20.94, eta: '08:50' },
      { id: 's2', name: 'Łomianki, Warszawska 120', lat: 52.31, lng: 20.97, eta: '09:40' },
      { id: 's3', name: 'Jabłonna, Modlińska 1', lat: 52.35, lng: 21.03, eta: '10:30' },
    ],
  },
  {
    id: 'tr-0414',
    number: 4,
    name: 'TR-0414 · WX 12344',
    depot: DEPOT,
    stops: [
      { id: 's1', name: 'Piaseczno, Puławska 42', lat: 52.168, lng: 21.03, eta: '08:45' },
      { id: 's2', name: 'Józefów, Kościuszki 3', lat: 52.165, lng: 21.15, eta: '09:35' },
      { id: 's3', name: 'Otwock, Armii Krajowej 5', lat: 52.173, lng: 21.25, eta: '10:20' },
    ],
  },
];

const VEHICLES: MapVehicle[] = [
  {
    id: 'v1',
    name: 'WX 12341',
    route: 1,
    detail: 'TR-0411 · 54 km/h',
    lat: 52.27,
    lng: 21.04,
    eta: '10:10',
  },
  {
    id: 'v2',
    name: 'WX 12342',
    route: 2,
    detail: 'TR-0412 · 62 km/h',
    lat: 52.2,
    lng: 21.12,
    eta: '09:20',
  },
  {
    id: 'v3',
    name: 'WX 12343',
    route: 3,
    detail: 'TR-0413 · postój',
    lat: 52.31,
    lng: 20.97,
    eta: '09:40',
  },
  {
    id: 'v4',
    name: 'WX 12344',
    route: 4,
    detail: 'TR-0414 · 38 km/h',
    lat: 52.166,
    lng: 21.1,
    eta: '09:35',
  },
];

const DELIVERY: MapDelivery = {
  route: 1,
  path: [
    { lat: 52.205, lng: 20.95 },
    { lat: 52.214, lng: 20.98 },
    { lat: 52.226, lng: 21.0 },
    { lat: 52.24, lng: 21.02 },
    { lat: 52.247, lng: 21.04 },
  ],
  vehicle: { lat: 52.218, lng: 20.986, name: 'WX 12341' },
  destination: {
    lat: 52.247,
    lng: 21.04,
    name: 'Delikatesy Centrum, ul. Piotrkowska 120',
    eta: '11:40',
    detail: '12 km · okno 8:00–12:00',
  },
};

const LEGEND = [
  { route: 1, title: 'TR-0411 · WX 12341', stops: 5, km: 93 },
  { route: 2, title: 'TR-0412 · WX 12342', stops: 6, km: 106 },
  { route: 3, title: 'TR-0413 · WX 12343', stops: 7, km: 119 },
  { route: 4, title: 'TR-0414 · WX 12344', stops: 8, km: 132 },
  { route: 5, title: 'TR-0415 · WX 12345', stops: 9, km: 145 },
  { route: 6, title: 'TR-0416 · WX 12346', stops: 10, km: 158 },
  { route: 7, title: 'TR-0417 · WX 12347', stops: 11, km: 171 },
  { route: 8, title: 'TR-0418 · WX 12348', stops: 12, km: 184 },
];

const LOADS: { metric: LoadMetric; capacity: number; values: [number, number, number] }[] = [
  { metric: 'weight', capacity: 24000, values: [14200, 23400, 24600] },
  { metric: 'pallets', capacity: 33, values: [18, 31, 34] },
  { metric: 'ldm', capacity: 13.6, values: [8.2, 12.9, 13.8] },
  { metric: 'volume', capacity: 90, values: [52, 84, 91] },
];

const p = (stop: number, wrongOrder = false): TruckPallet => ({ stop, wrongOrder });
const VAN_SLOTS = [p(1), p(2), null, p(1), p(2), p(3)];
const TRUCK_SLOTS = [
  p(1),
  p(1),
  p(2),
  p(2),
  p(3),
  p(3),
  p(4),
  null,
  p(1),
  p(1, true),
  p(2),
  p(2),
  p(3),
  p(3),
  p(4),
  p(4),
];
const SEMI_SLOTS = [
  ...[p(1), p(1), p(1), p(2), p(2), p(2), p(3), p(3), p(3), p(4), null],
  ...[p(1), p(1), p(1), p(2), p(2), p(2), p(3), p(3), p(3), p(4), p(4)],
  ...[p(1), p(1, true), p(1), p(2), p(2), p(2), p(3), p(3), p(3), p(4), p(4)],
];

const today = (hh: number, mm = 0) =>
  `2026-11-24T${String(hh).padStart(2, '0')}:${String(mm).padStart(2, '0')}:00+01:00`;
const DOCKS = [1, 2, 3, 4].map(n => ({ id: `d${n}`, label: `Rampa ${n}` }));
const DOCK_SLOTS: DockSlot[] = [
  {
    id: 'a',
    dockId: 'd1',
    start: today(6),
    end: today(8),
    label: 'WZ/0188 · Załadowano',
    tone: 'success',
  },
  {
    id: 'b',
    dockId: 'd1',
    start: today(8, 30),
    end: today(10),
    label: 'DST/2026/11/0087 · Załadunek',
    tone: 'progress',
  },
  {
    id: 'c',
    dockId: 'd1',
    start: today(11),
    end: today(13),
    label: 'DST/0091 · Potwierdzony',
    tone: 'info',
  },
  {
    id: 'd',
    dockId: 'd2',
    start: today(7),
    end: today(8, 30),
    label: 'DST/0079 · Częściowo',
    tone: 'danger',
  },
  {
    id: 'e',
    dockId: 'd2',
    start: today(9),
    end: today(11),
    label: 'DST/0093 · Do potwierdzenia',
    tone: 'warning',
  },
  {
    id: 'f',
    dockId: 'd2',
    start: today(13),
    end: today(14, 30),
    label: 'PZ/SZC1/2026/11/0042 · Potwierdzony',
    tone: 'info',
  },
  {
    id: 'g',
    dockId: 'd3',
    start: today(6, 30),
    end: today(7, 30),
    label: 'Anulowany',
    tone: 'muted',
  },
  {
    id: 'h',
    dockId: 'd3',
    start: today(10),
    end: today(13),
    label: 'DST/0095 · Potwierdzony',
    tone: 'info',
  },
  {
    id: 'i',
    dockId: 'd4',
    start: today(8),
    end: today(10),
    label: 'PZ/0033 · Rozładunek',
    tone: 'progress',
  },
  {
    id: 'j',
    dockId: 'd4',
    start: today(14),
    end: today(16),
    label: 'DST/0101 · Do potwierdzenia',
    tone: 'warning',
  },
];

const HU_ITEMS: HuScanItem[] = [
  { sscc: '00590123450000012345', status: 'scanned', detail: 'Paleta 1 · 412 kg' },
  { sscc: '00590123450000012352', status: 'scanned', detail: 'Paleta 2 · 380 kg' },
  { sscc: '00590123450000099999', status: 'error' },
  { sscc: '00590123450000012369', status: 'pending', detail: 'Paleta 8 · 295 kg' },
  { sscc: '00590123450000012376', status: 'pending', detail: 'Paleta 9 · 310 kg' },
];

const costRows = (karton: string): CostAllocationRow[] => [
  {
    id: '1',
    name: 'Folia stretch 23 µm',
    weightKg: 420,
    value: '8400.00',
    share: 0.42,
    allocated: '462.00',
  },
  {
    id: '2',
    name: 'Taśma pakowa 48 mm',
    weightKg: 180,
    value: '5400.00',
    share: 0.18,
    allocated: '198.00',
  },
  {
    id: '3',
    name: 'Karton 600×400',
    weightKg: 400,
    value: '6200.00',
    share: 0.4,
    allocated: karton,
  },
];

const noop = () => undefined;

// ------------------------------------------------------------------------------------------- helpers

function Block({
  title,
  children,
  note,
}: {
  title: string;
  note?: string;
  children: React.ReactNode;
}) {
  return (
    <div className='flex flex-col gap-4'>
      <div>
        <h3 className='type-heading-2'>{title}</h3>
        {note && <p className='type-caption text-muted-foreground'>{note}</p>}
      </div>
      {children}
    </div>
  );
}

function Label({ children }: { children: React.ReactNode }) {
  return (
    <p className='type-caption-strong uppercase tracking-wide text-muted-foreground'>{children}</p>
  );
}

/** Driver components are designed at 390 px (358 content). */
function Phone({ children }: { children: React.ReactNode }) {
  return <div className='flex w-[358px] max-w-full flex-col gap-3'>{children}</div>;
}

// ------------------------------------------------------------------------------------------- sections

function MapSection() {
  const [hidden, setHidden] = React.useState<string[]>([]);
  const [highlighted, setHighlighted] = React.useState<string | null>(null);
  const modes: { mode: MapPanelMode; label: string }[] = [
    { mode: 'vehicles', label: 'Mode=Vehicles' },
    { mode: 'single', label: 'Mode=Single' },
    { mode: 'loading', label: 'Mode=Loading' },
    { mode: 'tilesUnavailable', label: 'Mode=TilesUnavailable' },
  ];
  return (
    <Block
      title='MapPanel · RouteLegendItem'
      note='19:2703 / 19:2799 — Leaflet + OSM, route/1…8 with numbers, Mapa/Tabela switch (84: Pokaż jako tabelę)'
    >
      <Label>Mode=Routes · legend toggles visibility and highlights on hover</Label>
      <div className='grid gap-4 lg:grid-cols-[1fr_260px]'>
        <MapPanel
          mode='routes'
          routes={ROUTES}
          hiddenRouteIds={hidden}
          highlightedRouteId={highlighted}
          label='Plan tras 25.11.2026'
        />
        <div className='flex flex-col gap-1'>
          {ROUTES.map(r => {
            const meta = LEGEND.find(l => l.route === r.number) ?? { stops: 0, km: 0 };
            return (
              <RouteLegendItem
                key={r.id}
                route={r.number}
                title={r.name}
                subtitle={`${meta.stops} przystanków · ${meta.km} km`}
                state={
                  hidden.includes(r.id)
                    ? 'hidden'
                    : highlighted === r.id
                      ? 'highlighted'
                      : 'default'
                }
                onVisibilityChange={visible =>
                  setHidden(h => (visible ? h.filter(x => x !== r.id) : [...h, r.id]))
                }
                onHighlightChange={on => setHighlighted(on ? r.id : null)}
              />
            );
          })}
        </div>
      </div>
      <div className='grid gap-4 lg:grid-cols-2'>
        {modes.map(({ mode, label }) => (
          <div key={mode} className='flex flex-col gap-2'>
            <Label>{label}</Label>
            <MapPanel
              mode={mode}
              routes={ROUTES}
              vehicles={VEHICLES}
              delivery={DELIVERY}
              height={320}
            />
          </div>
        ))}
      </div>
      <Label>RouteLegendItem · Route 1–8 × Default / Highlighted / Hidden</Label>
      <div className='grid gap-2 sm:grid-cols-2 lg:grid-cols-4'>
        <RouteLegendItem
          route={1}
          title='TR-0411 · WX 12341'
          subtitle='5 przystanków · 93 km'
          state='highlighted'
          onVisibilityChange={noop}
        />
        <RouteLegendItem
          route={1}
          title='TR-0411 · WX 12341'
          subtitle='5 przystanków · 93 km'
          state='hidden'
          onVisibilityChange={noop}
        />
        {LEGEND.map(l => (
          <RouteLegendItem
            key={l.route}
            route={l.route}
            title={l.title}
            subtitle={`${l.stops} przystanków · ${l.km} km`}
            onVisibilityChange={noop}
          />
        ))}
      </div>
    </Block>
  );
}

function LoadSection() {
  return (
    <Block
      title='LoadBar · TruckLoadPlan'
      note='19:2899 / 19:3062 — < 80 % success, 80–100 % warning, > 100 % danger; LIFO pallet plan'
    >
      <div className='grid grid-cols-1 gap-x-8 gap-y-5 sm:grid-cols-2 lg:grid-cols-4'>
        {[0, 1, 2].flatMap(level =>
          LOADS.map(l => (
            <LoadBar
              key={`${l.metric}-${level}`}
              metric={l.metric}
              value={l.values[level] ?? 0}
              capacity={l.capacity}
            />
          ))
        )}
      </div>
      <div className='flex flex-wrap gap-x-10 gap-y-6'>
        <TruckLoadPlan vehicle='VAN' slots={VAN_SLOTS} />
        <TruckLoadPlan vehicle='TRUCK' slots={TRUCK_SLOTS} />
        <TruckLoadPlan vehicle='SEMI' slots={SEMI_SLOTS} />
      </div>
    </Block>
  );
}

function DriverSection() {
  const [photos, setPhotos] = React.useState<CapturedPhoto[]>([]);
  const addPhotos = (files: File[]) =>
    setPhotos(list => [
      ...list,
      ...files.map((f, i) => ({
        id: `${Date.now()}-${i}`,
        url: URL.createObjectURL(f),
        status: 'uploaded' as const,
      })),
    ]);
  const stop = { sequence: 3, route: 1, window: '10:00–12:00', pallets: 4 };
  const states = ['current', 'upcoming', 'done', 'failed'] as const;
  return (
    <Block
      title='Driver · StopCard, OfflineBanner, SignaturePad, PhotoCapture, ScannerView'
      note='19:3237…19:3419 — TR-0412 · plomba PL-2026-118842 · 48 px targets, body/lg (D-4)'
    >
      <div className='flex flex-wrap gap-4'>
        {states.map(state => (
          <Phone key={`p-${state}`}>
            <Label>Pickup · {state}</Label>
            <StopCard
              type='pickup'
              state={state}
              name='MAG-WAW-01'
              address='ul. Szyszkowa 35, Warszawa'
              failureReason='odbiorca nieobecny · zdjęcie dołączone'
              onNavigate={noop}
              onCall={noop}
              onPrimaryAction={noop}
              {...stop}
            />
            <Label>Delivery · {state}</Label>
            <StopCard
              type='delivery'
              state={state}
              name='Delikatesy Centrum'
              address='ul. Piotrkowska 120, Łódź'
              failureReason='odbiorca nieobecny · zdjęcie dołączone'
              onNavigate={noop}
              onCall={noop}
              onPrimaryAction={noop}
              {...stop}
            />
          </Phone>
        ))}
      </div>

      <div className='grid gap-4 md:grid-cols-3'>
        <OfflineBanner state='offline' pendingCount={3} />
        <OfflineBanner state='syncing' pendingCount={3} />
        <OfflineBanner state='synced' syncedAt={today(11, 42)} autoHide={false} />
      </div>

      <div className='flex flex-wrap gap-4'>
        <Phone>
          <Label>SignaturePad · interactive</Label>
          <SignaturePad />
        </Phone>
        <Phone>
          <Label>PhotoCapture · interactive</Label>
          <PhotoCapture
            photos={photos}
            onAdd={addPhotos}
            onRemove={id => setPhotos(l => l.filter(x => x.id !== id))}
          />
          <Label>Captured</Label>
          <PhotoCapture photos={[{ id: 'a' }, { id: 'b' }]} onAdd={noop} onRemove={noop} />
          <Label>Uploading</Label>
          <PhotoCapture
            photos={[{ id: 'a' }, { id: 'b', status: 'uploading', progress: 100 }]}
            onAdd={noop}
          />
        </Phone>
        <Phone>
          <Label>ScannerView · live (camera or manual)</Label>
          <ScannerView
            validate={code =>
              code.endsWith('99999') ? 'Ta paleta nie należy do przystanku 3' : null
            }
          />
        </Phone>
      </div>

      <div className='flex flex-wrap gap-4'>
        <Phone>
          <Label>Scanning</Label>
          <ScannerView state='scanning' />
        </Phone>
        <Phone>
          <Label>Success</Label>
          <ScannerView state='success' code='00590123450000012345' />
        </Phone>
        <Phone>
          <Label>Error</Label>
          <ScannerView state='error' errorMessage='Ta paleta nie należy do przystanku 3' />
        </Phone>
        <Phone>
          <Label>PermissionDenied</Label>
          <ScannerView state='permissionDenied' />
        </Phone>
      </div>
    </Block>
  );
}

function WarehouseSection() {
  return (
    <Block
      title='Warehouse · DockTimeline, HuScanList, BatchTraceGraph, CostAllocationTable'
      note='21:2822…21:3191'
    >
      <DockTimeline docks={DOCKS} slots={DOCK_SLOTS} now={today(10, 15)} onSlotClick={noop} />
      <div className='grid gap-6 lg:grid-cols-[560px_1fr]'>
        <HuScanList items={HU_ITEMS} expected={9} scanned={7} />
        <Phone>
          <HuScanList items={HU_ITEMS} expected={9} scanned={7} platform='mobile' />
        </Phone>
      </div>
      <BatchTraceGraph
        direction='forward'
        origin={{
          id: 'pz',
          kind: 'PZ',
          number: 'PZ/2026/11/0031',
          caption: 'Przyjęcie · 18.11',
          onSelect: noop,
        }}
        batch={{ id: 'lot', kind: 'batch', number: 'LOT 24-1187', caption: 'Partia · 480 szt.' }}
        related={[
          {
            id: 'wz1',
            kind: 'WZ',
            number: 'WZ/2026/11/0188',
            caption: '120 szt. → Delikatesy',
            onSelect: noop,
          },
          {
            id: 'wz2',
            kind: 'WZ',
            number: 'WZ/2026/11/0191',
            caption: '200 szt. → Bracia Nowak',
            onSelect: noop,
          },
          {
            id: 'mm',
            kind: 'MM',
            number: 'MM/2026/11/0007',
            caption: '160 szt. → MAG-WRO-01',
            onSelect: noop,
          },
        ]}
      />
      <BatchTraceGraph
        direction='backward'
        origin={{
          id: 'wz',
          kind: 'WZ',
          number: 'WZ/2026/11/0188',
          caption: '120 szt. → Delikatesy',
          onSelect: noop,
        }}
        batch={{ id: 'lot', kind: 'batch', number: 'LOT 24-1187', caption: 'Partia · 480 szt.' }}
        related={[
          {
            id: 'pz',
            kind: 'PZ',
            number: 'PZ/2026/11/0031',
            caption: 'Dostawca: ChemPol',
            onSelect: noop,
          },
          {
            id: 'fv',
            kind: 'FV',
            number: 'FV/2026/11/0412',
            caption: 'Faktura zakupu',
            onSelect: noop,
          },
        ]}
      />
      <div className='grid gap-6 xl:grid-cols-2'>
        <div className='flex flex-col gap-2'>
          <Label>State=Match · PZ/SZC1/2026/11/0042</Label>
          <CostAllocationTable
            rows={costRows('440.00')}
            totalCost='1100.00'
            costLabel='transport'
            allocationKey='weight'
          />
        </div>
        <div className='flex flex-col gap-2'>
          <Label>State=Mismatch</Label>
          <CostAllocationTable
            rows={costRows('420.00')}
            totalCost='1100.00'
            costLabel='transport'
            allocationKey='weight'
          />
        </div>
      </div>
    </Block>
  );
}

function DomainLogisticsWarehouseGallery() {
  return (
    <div className='flex flex-col gap-14'>
      <MapSection />
      <LoadSection />
      <DriverSection />
      <WarehouseSection />
    </div>
  );
}

export default {
  title: 'Domain · Logistics, Warehouse, Driver (3b)',
  Component: DomainLogisticsWarehouseGallery,
};
