/* Dev gallery — Phase 1A: data display, layout, feedback and chart components with Figma demo data. */
import { createColumnHelper, type RowSelectionState, type SortingState } from '@tanstack/react-table';
import { Banknote, Boxes, Building2, Clock, CreditCard, Download, Ellipsis, Eye, Pencil, Percent, Plus, Trash2, Truck, Upload, User, X, Info, CircleCheck, TriangleAlert, CircleAlert } from 'lucide-react';
import * as React from 'react';

import { BarChartCard } from '@/components/charts/BarChartCard';
import { ChartCard } from '@/components/charts/ChartCard';
import { DonutChartCard } from '@/components/charts/DonutChartCard';
import { LineChartCard } from '@/components/charts/LineChartCard';
import { DataPagination } from '@/components/data/DataPagination';
import { DataTable } from '@/components/data/DataTable';
import { ActionsCell, MonoCell, NumberCell, StatusCell, TextCell } from '@/components/data/DataTableCells';
import { DataTableColumnsMenu } from '@/components/data/DataTableColumnsMenu';
import { DataTableHeaderCell } from '@/components/data/DataTableHeaderCell';
import { FilterBar, type ActiveFilter } from '@/components/data/FilterBar';
import { FilterButton } from '@/components/data/FilterButton';
import { KpiCard } from '@/components/data/KpiCard';
import { KpiGrid } from '@/components/data/KpiGrid';
import { SegmentedFilter } from '@/components/data/SegmentedFilter';
import { StatCell } from '@/components/data/StatCell';
import { EmptyState } from '@/components/feedback/EmptyState';
import { ErrorState } from '@/components/feedback/ErrorState';
import { LoadingState } from '@/components/feedback/LoadingState';
import { DetailLayout } from '@/components/layout/DetailLayout';
import { PageHeader } from '@/components/layout/PageHeader';
import { Section } from '@/components/layout/Section';
import { StatusChip } from '@/components/status/StatusChip';
import { Alert, AlertAction, AlertDescription, AlertTitle } from '@/components/ui/alert';
import { Avatar, AvatarFallback } from '@/components/ui/avatar';
import { Button } from '@/components/ui/button';
import { Card, CardContent } from '@/components/ui/card';
import { Tabs, TabsContent, TabsCount, TabsList, TabsTrigger } from '@/components/ui/tabs';
import { formatDate, formatMoney } from '@/lib/format';

// ------------------------------------------------------------------------------------------- demo data

type OrderStatus = 'paid' | 'inProgress' | 'awaitingPayment' | 'delivered' | 'cancelled' | 'inTransit';

interface DemoOrder {
  id: string;
  number: string;
  company: string;
  placedAt: string;
  status: OrderStatus;
  amount: string;
}

const STATUS: Record<OrderStatus, { tone: 'success' | 'progress' | 'warning' | 'muted' | 'info'; label: string }> = {
  paid: { tone: 'success', label: 'Opłacone' },
  inProgress: { tone: 'progress', label: 'W realizacji' },
  awaitingPayment: { tone: 'warning', label: 'Oczekuje na płatność' },
  delivered: { tone: 'success', label: 'Doręczone' },
  cancelled: { tone: 'muted', label: 'Anulowane' },
  inTransit: { tone: 'info', label: 'W drodze' },
};

const ORDERS: DemoOrder[] = [
  { id: '142', number: 'ZAM/2026/11/0142', company: 'Hurtownia Bracia Nowak', placedAt: '2026-11-18T09:42:00+01:00', status: 'paid', amount: '12480.00' },
  { id: '141', number: 'ZAM/2026/11/0141', company: 'ChemPol S.A.', placedAt: '2026-11-17T14:05:00+01:00', status: 'inProgress', amount: '8214.50' },
  { id: '139', number: 'ZAM/2026/11/0139', company: 'Hurtownia Bracia Nowak', placedAt: '2026-11-16T08:10:00+01:00', status: 'awaitingPayment', amount: '12980.00' },
  { id: '137', number: 'ZAM/2026/11/0137', company: 'Budmat Sp. z o.o.', placedAt: '2026-11-15T11:30:00+01:00', status: 'delivered', amount: '3412.00' },
  { id: '133', number: 'ZAM/2026/11/0133', company: 'ChemPol S.A.', placedAt: '2026-11-14T16:45:00+01:00', status: 'cancelled', amount: '640.00' },
  { id: '128', number: 'ZAM/2026/11/0128', company: 'PakPol Sp.j.', placedAt: '2026-11-12T07:55:00+01:00', status: 'inTransit', amount: '21905.10' },
];

const col = createColumnHelper<DemoOrder>();

const noop = () => undefined;

const ORDER_COLUMNS = [
  col.accessor('number', {
    header: 'Numer',
    meta: { type: 'mono', label: 'Numer', width: '180px', mobile: 'title' },
    cell: (c) => <MonoCell>{c.getValue()}</MonoCell>,
  }),
  col.accessor('company', {
    header: 'Sprzedawca',
    meta: { label: 'Sprzedawca', mobile: 'subtitle' },
    cell: (c) => <TextCell>{c.getValue()}</TextCell>,
  }),
  col.accessor('placedAt', {
    header: 'Data złożenia',
    meta: { label: 'Data złożenia', width: '140px' },
    cell: (c) => <TextCell>{formatDate(c.getValue())}</TextCell>,
  }),
  col.accessor('status', {
    header: 'Status',
    meta: { type: 'status', label: 'Status', width: '200px' },
    sortingFn: (a, b) => STATUS[a.original.status].label.localeCompare(STATUS[b.original.status].label, 'pl'),
    cell: (c) => (
      <StatusCell>
        <StatusChip tone={STATUS[c.getValue()].tone} label={STATUS[c.getValue()].label} />
      </StatusCell>
    ),
  }),
  col.accessor('amount', {
    header: 'Kwota netto',
    meta: { type: 'number', label: 'Kwota netto', width: '140px' },
    sortingFn: (a, b) => Number(a.original.amount) - Number(b.original.amount),
    cell: (c) => <NumberCell>{formatMoney(c.getValue())}</NumberCell>,
  }),
  col.display({
    id: 'actions',
    meta: { type: 'actions', width: '56px', label: 'Akcje' },
    enableHiding: false,
    cell: () => (
      <ActionsCell
        actions={[
          { label: 'Szczegóły', icon: Eye, onSelect: noop },
          { label: 'Edytuj', icon: Pencil, onSelect: noop },
          { label: 'Anuluj zamówienie', icon: Trash2, onSelect: noop, destructive: true, separated: true },
        ]}
      />
    ),
  }),
];

const MONTHS = [
  { month: 'cze', y2026: 40000, y2025: 22000, orders: 54000, delivered: 36000, transit: 18000, failed: 6000 },
  { month: 'lip', y2026: 50000, y2025: 27500, orders: 60000, delivered: 48000, transit: 12000, failed: 7000 },
  { month: 'sie', y2026: 45500, y2025: 31000, orders: 63000, delivered: 42000, transit: 21000, failed: 4000 },
  { month: 'wrz', y2026: 66500, y2025: 35000, orders: 80000, delivered: 66000, transit: 15000, failed: 8000 },
  { month: 'paź', y2026: 62500, y2025: 43000, orders: 71000, delivered: 54000, transit: 17000, failed: 6000 },
  { month: 'lis', y2026: 81000, y2025: 48000, orders: 89000, delivered: 78000, transit: 12000, failed: 3000 },
];

const compactK = (v: number) => (v === 0 ? '0' : `${Math.round(v / 1000)} k`);

// ------------------------------------------------------------------------------------------- helpers

function Block({ title, children, note }: { title: string; note?: string; children: React.ReactNode }) {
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
  return <p className='type-caption-strong uppercase tracking-wide text-muted-foreground'>{children}</p>;
}

// ------------------------------------------------------------------------------------------- sections

function InteractiveTable() {
  const [search, setSearch] = React.useState('');
  const [status, setStatus] = React.useState<'all' | OrderStatus>('all');
  const [statusFilter, setStatusFilter] = React.useState(true);
  const [dateFilter, setDateFilter] = React.useState(true);
  const [sorting, setSorting] = React.useState<SortingState>([{ id: 'placedAt', desc: true }]);
  const [selection, setSelection] = React.useState<RowSelectionState>({ '139': true });
  const [page, setPage] = React.useState(1);
  const [pageSize, setPageSize] = React.useState(20);
  const [clicked, setClicked] = React.useState<string | null>(null);

  const data = ORDERS.filter(
    (o) =>
      (status === 'all' || o.status === status) &&
      (search === '' || `${o.number} ${o.company}`.toLowerCase().includes(search.toLowerCase()))
  );
  const active: ActiveFilter[] = [
    ...(statusFilter ? [{ id: 'status', label: 'Status: Opłacone, W realizacji', onRemove: () => setStatusFilter(false) }] : []),
    ...(dateFilter ? [{ id: 'date', label: 'Data: 01.11–18.11.2026', onRemove: () => setDateFilter(false) }] : []),
  ];
  const counts = ORDERS.reduce<Record<string, number>>((acc, o) => ({ ...acc, [o.status]: (acc[o.status] ?? 0) + 1 }), {});

  return (
    <div className='flex flex-col gap-4'>
      <SegmentedFilter
        label='Filtruj według statusu'
        value={status}
        onValueChange={setStatus}
        options={[
          { value: 'all', label: 'Wszystkie', count: ORDERS.length },
          { value: 'awaitingPayment', label: 'Do opłacenia', count: counts.awaitingPayment ?? 0 },
          { value: 'inProgress', label: 'W realizacji', count: counts.inProgress ?? 0 },
          { value: 'inTransit', label: 'W drodze', count: counts.inTransit ?? 0 },
          { value: 'delivered', label: 'Doręczone', count: counts.delivered ?? 0 },
          { value: 'cancelled', label: 'Anulowane', count: counts.cancelled ?? 0, disabled: false },
        ]}
      />
      <DataTable
        label='Zamówienia'
        columns={ORDER_COLUMNS}
        data={data}
        getRowId={(o) => o.id}
        selectable
        rowSelection={selection}
        onRowSelectionChange={setSelection}
        sorting={sorting}
        onSortingChange={setSorting}
        onRowClick={(o) => setClicked(o.number)}
        toolbar={(table) => (
          <FilterBar
            search={{ value: search, onChange: setSearch }}
            filters={
              <>
                <FilterButton label='Status' selectedCount={statusFilter ? 2 : 0} />
                <FilterButton label='Sprzedawca' />
                <FilterButton label='Data złożenia' selectedCount={dateFilter ? 1 : 0} />
              </>
            }
            trailing={<DataTableColumnsMenu table={table} />}
            activeFilters={active}
            onClearAll={() => {
              setStatusFilter(false);
              setDateFilter(false);
              setSearch('');
            }}
            resultCount={37}
          />
        )}
        footer={
          <DataPagination
            page={page}
            pageSize={pageSize}
            total={248}
            onPageChange={setPage}
            onPageSizeChange={setPageSize}
            itemLabel='zamówień'
          />
        }
      />
      <p className='type-caption text-muted-foreground'>
        Zaznaczone: {Object.keys(selection).length} · ostatnio kliknięty wiersz: {clicked ?? '—'}
      </p>
    </div>
  );
}

function TableSection() {
  return (
    <Block title='DataTable' note='Table/HeaderCell · Table/Cell · Table/Row — sortowanie, zaznaczanie, kolumny, stany, karty < md'>
      <InteractiveTable />
      <div className='grid gap-6'>
        <div className='flex flex-col gap-2'>
          <Label>Density = Compact · sticky header (max-height 220px)</Label>
          <DataTable label='Zamówienia (kompaktowo)' columns={ORDER_COLUMNS} data={[...ORDERS, ...ORDERS.map((o) => ({ ...o, id: `${o.id}b` }))]} density='compact' maxHeight='220px' showColumnsMenu />
        </div>
        <div className='flex flex-col gap-2'>
          <Label>State = Loading</Label>
          <DataTable label='Zamówienia (ładowanie)' columns={ORDER_COLUMNS} data={[]} selectable loading loadingRows={3} />
        </div>
        <div className='grid gap-6 lg:grid-cols-2'>
          <div className='flex flex-col gap-2'>
            <Label>Empty</Label>
            <DataTable
              label='Zamówienia (puste)'
              columns={ORDER_COLUMNS.slice(0, 3)}
              data={[]}
              empty={
                <EmptyState
                  size='inline'
                  title='Brak wyników dla „cement 25 kg”'
                  description='Zmień kryteria wyszukiwania albo wyczyść filtry.'
                  actions={
                    <Button size='sm' variant='outline'>
                      Wyczyść filtry
                    </Button>
                  }
                />
              }
            />
          </div>
          <div className='flex flex-col gap-2'>
            <Label>Error</Label>
            <DataTable label='Zamówienia (błąd)' columns={ORDER_COLUMNS.slice(0, 3)} data={[]} error={{ correlationId: '7f3c9a2e-41b8', onRetry: noop }} />
          </div>
        </div>
        <div className='flex flex-col gap-2'>
          <Label>Table/HeaderCell — Sort × Align</Label>
          <div className='flex flex-wrap gap-4'>
            {(['none', 'asc', 'desc'] as const).flatMap((sort) =>
              (['left', 'right'] as const).map((align) => (
                <div key={`${sort}-${align}`} className='flex h-10 w-40 items-center bg-muted px-3' style={{ justifyContent: align === 'right' ? 'flex-end' : 'flex-start' }}>
                  <DataTableHeaderCell sort={sort} align={align} onSort={noop} label='Kwota netto'>
                    Kwota netto
                  </DataTableHeaderCell>
                </div>
              ))
            )}
          </div>
        </div>
      </div>
    </Block>
  );
}

function PaginationSection() {
  const [a, setA] = React.useState(1);
  const [b, setB] = React.useState(1);
  const [size, setSize] = React.useState(20);
  return (
    <Block title='DataPagination' note='Type = Simple / Full'>
      <DataPagination type='simple' page={a} pageSize={20} total={248} onPageChange={setA} itemLabel='zamówień' />
      <DataPagination type='full' page={b} pageSize={size} total={248} onPageChange={setB} onPageSizeChange={setSize} itemLabel='zamówień' />
      <DataPagination type='full' page={7} pageSize={20} total={248} onPageChange={noop} onPageSizeChange={noop} />
    </Block>
  );
}

function FilterSection() {
  const [view, setView] = React.useState('all');
  return (
    <Block title='FilterBar · SegmentedFilter' note='State = Default / Active'>
      <FilterBar
        search={{ value: '', onChange: noop }}
        filters={
          <>
            <FilterButton label='Status' />
            <FilterButton label='Sprzedawca' />
            <FilterButton label='Data złożenia' />
          </>
        }
        trailing={
          <Button variant='ghost' size='sm' className='text-sm'>
            Widok: Wszystkie
          </Button>
        }
      />
      <FilterBar
        search={{ value: 'Nowak', onChange: noop }}
        filters={
          <>
            <FilterButton label='Status' selectedCount={2} />
            <FilterButton label='Sprzedawca' />
            <FilterButton label='Data złożenia' selectedCount={1} />
          </>
        }
        activeFilters={[
          { id: 's', label: 'Status: Opłacone, W realizacji', onRemove: noop },
          { id: 'd', label: 'Data: 01.11–18.11.2026', onRemove: noop },
        ]}
        onClearAll={noop}
        resultCount={37}
      />
      <SegmentedFilter
        label='Widok'
        value={view}
        onValueChange={setView}
        options={[
          { value: 'all', label: 'Wszystkie', count: 248 },
          { value: 'open', label: 'Otwarte', count: 12 },
          { value: 'closed', label: 'Zamknięte', count: 236 },
          { value: 'archived', label: 'Archiwum', disabled: true },
        ]}
      />
    </Block>
  );
}

function HeaderSection() {
  return (
    <Block title='PageHeader' note='Type = List / Detail'>
      <PageHeader
        title='Zamówienia'
        subtitle='Wszystkie zamówienia Twojej firmy u sprzedawców platformy.'
        actions={
          <>
            <Button variant='outline'>
              <Download aria-hidden />
              Eksportuj
            </Button>
            <Button>
              <Plus aria-hidden />
              Nowe zamówienie
            </Button>
          </>
        }
      />
      <PageHeader
        onBack={noop}
        monoTitle
        title='ZAM/2026/11/0142'
        status={<StatusChip size='md' tone='warning' label='Oczekuje na płatność' />}
        meta={['Hurtownia Bracia Nowak', 'Złożone 18.11.2026, 09:42', '12 pozycji · 12 480,00 zł netto']}
        actions={
          <>
            <Button variant='outline'>
              <Download aria-hidden />
              Pobierz PDF
            </Button>
            <Button>
              <CreditCard aria-hidden />
              Opłać teraz
            </Button>
            <Button variant='outline' size='icon' aria-label='Więcej akcji'>
              <Ellipsis aria-hidden />
            </Button>
          </>
        }
      />
    </Block>
  );
}

function KpiSection() {
  return (
    <Block title='KpiCard · KpiGrid · StatCell' note='State = Up / Down / Loading / NoData / Error'>
      <KpiGrid label='Wskaźniki' columns={4}>
        <KpiCard label='Wartość zamówień (30 dni)' icon={Banknote} value='1 248 300 zł' delta={{ value: '+12,4 %', direction: 'up' }} comparison='vs poprzednie 30 dni' />
        <KpiCard label='Terminowość dostaw' icon={Percent} value='86,4 %' delta={{ value: '−3,1 p.p.', direction: 'down' }} comparison='vs poprzednie 30 dni' />
        <KpiCard label='Wartość zamówień (30 dni)' icon={Banknote} loading />
        <KpiCard label='Wartość zamówień (30 dni)' icon={Banknote} value={null} noDataText='Za mało danych (min. 7 dni)' />
      </KpiGrid>
      <KpiGrid columns={4}>
        <KpiCard label='Wartość zamówień (30 dni)' icon={Banknote} error onRetry={noop} />
        <KpiCard label='Koszt transportu / zam.' icon={Truck} value='184,20 zł' delta={{ value: '−6,0 %', direction: 'down', positive: true }} comparison='vs październik' />
      </KpiGrid>
      <div className='grid grid-cols-2 gap-3 lg:grid-cols-4'>
        <StatCell label='Pojazdy w trasie' value='18' sublabel='z 24 pojazdów' icon={Truck} tone='info' />
        <StatCell label='Zrealizowane dziś' value='42' icon={CircleCheck} tone='success' />
        <StatCell label='Opóźnione' value='3' icon={Clock} tone='warning' />
        <StatCell label='Partie' value={null} icon={Boxes} />
      </div>
    </Block>
  );
}

function ChartSection() {
  return (
    <Block title='Charts' note='Chart Type = Line / Bar / Stacked / Donut / Empty (+ Loading, Error)'>
      <div className='grid gap-6 md:grid-cols-2 xl:grid-cols-3'>
        <LineChartCard
          title='Wartość zamówień'
          description='Ostatnie 6 miesięcy · netto'
          data={MONTHS}
          categoryKey='month'
          series={[
            { key: 'y2026', label: '2026' },
            { key: 'y2025', label: '2025' },
          ]}
          axisFormatter={compactK}
          valueFormatter={(v) => formatMoney(v)}
        />
        <BarChartCard
          title='Zamówienia wg miesiąca'
          description='Ostatnie 6 miesięcy · netto'
          data={MONTHS}
          categoryKey='month'
          series={[{ key: 'orders', label: 'Zamówienia' }]}
          axisFormatter={compactK}
          valueFormatter={(v) => formatMoney(v)}
        />
        <BarChartCard
          stacked
          title='Dostawy wg statusu'
          description='Ostatnie 6 miesięcy · netto'
          data={MONTHS}
          categoryKey='month'
          series={[
            { key: 'delivered', label: 'Doręczone' },
            { key: 'transit', label: 'W drodze' },
            { key: 'failed', label: 'Niedoręczone' },
          ]}
          axisFormatter={compactK}
        />
        <DonutChartCard
          title='Udział kategorii'
          description='Ostatnie 6 miesięcy · netto'
          centerValue='1 284'
          centerLabel='pozycji'
          slices={[
            { key: 'pack', label: 'Opakowania', value: 38 },
            { key: 'chem', label: 'Chemia', value: 24 },
            { key: 'food', label: 'Spożywcze', value: 18 },
            { key: 'bhp', label: 'BHP', value: 12 },
            { key: 'other', label: 'Inne', value: 8 },
          ]}
        />
        <ChartCard title='Wartość zamówień' description='Ostatnie 6 miesięcy · netto' empty emptyText='Wykres pojawi się po pierwszych 5 zamówieniach.' />
        <ChartCard title='Wartość zamówień' description='Ostatnie 6 miesięcy · netto' loading />
        <ChartCard title='Wartość zamówień' description='Ostatnie 6 miesięcy · netto' error correlationId='7f3c9a2e-41b8' onRetry={noop} />
      </div>
    </Block>
  );
}

function StatesSection() {
  return (
    <Block title='EmptyState · ErrorState · LoadingState'>
      <div className='grid gap-6 lg:grid-cols-2'>
        <Card>
          <EmptyState
            title='Nie masz jeszcze zamówień'
            description='Złóż pierwsze zamówienie z katalogu albo zaimportuj listę z pliku CSV.'
            actions={
              <>
                <Button>Przeglądaj katalog</Button>
                <Button variant='outline'>
                  <Upload aria-hidden />
                  Importuj CSV
                </Button>
              </>
            }
          />
        </Card>
        <Card className='justify-center'>
          <EmptyState
            size='inline'
            title='Nie masz jeszcze zamówień'
            description='Złóż pierwsze zamówienie z katalogu albo zaimportuj listę z pliku CSV.'
            actions={
              <>
                <Button size='sm'>Przeglądaj katalog</Button>
                <Button size='sm' variant='outline'>
                  <Upload aria-hidden />
                  Importuj CSV
                </Button>
              </>
            }
          />
        </Card>
        <Card>
          <ErrorState type='error' correlationId='7f3c9a2e-41b8' onRetry={noop} />
        </Card>
        <Card>
          <ErrorState type='noPermission' description='Twoja rola w tej firmie nie obejmuje tego widoku. Poproś administratora firmy o uprawnienie „Zamówienia — odczyt”.' onBack={noop} />
        </Card>
        <Card>
          <ErrorState type='offline' onRetry={noop} />
        </Card>
        <Card>
          <ErrorState type='notFound' onBack={noop} />
        </Card>
      </div>
      <div className='grid gap-6 lg:grid-cols-3'>
        <div className='flex flex-col gap-2'>
          <Label>Text</Label>
          <LoadingState preset='text' />
        </div>
        <div className='flex flex-col gap-2 lg:col-span-2'>
          <Label>Row × 3</Label>
          <LoadingState preset='row' count={3} />
        </div>
        <div className='flex flex-col gap-2'>
          <Label>Card</Label>
          <LoadingState preset='card' />
        </div>
        <div className='flex flex-col gap-2'>
          <Label>Chart</Label>
          <LoadingState preset='chart' />
        </div>
        <div className='flex flex-col gap-2'>
          <Label>Map</Label>
          <LoadingState preset='map' />
        </div>
      </div>
    </Block>
  );
}

function PrimitivesSection() {
  const [selected, setSelected] = React.useState('waw');
  const tones = [
    { tone: 'info', icon: Info, title: 'Nowa wersja cennika od 1 grudnia', text: 'Ceny w koszyku zostaną przeliczone przy składaniu zamówienia.', action: 'Szczegóły' },
    { tone: 'success', icon: CircleCheck, title: 'Firma zweryfikowana', text: 'Możesz składać zamówienia z odroczonym terminem płatności.', action: 'Szczegóły' },
    { tone: 'warning', icon: TriangleAlert, title: 'Kończy się okno płatności', text: 'Zamówienie zostanie anulowane za 2 h 14 min, jeśli płatność nie wpłynie.', action: 'Szczegóły' },
    { tone: 'danger', icon: CircleAlert, title: 'Nie udało się pobrać danych z GUS', text: 'Rejestr REGON jest chwilowo niedostępny. Spróbuj ponownie za kilka minut.', action: 'Ponów' },
    { tone: 'neutral', icon: Info, title: 'Tryb tylko do odczytu', text: 'Twoja rola nie pozwala edytować tego zamówienia.', action: 'Szczegóły' },
  ] as const;
  const alert = (layout: 'inline' | 'banner') =>
    tones.map(({ tone, icon: Icon, title, text, action }) => (
      <Alert key={`${layout}-${tone}`} tone={tone} layout={layout}>
        <Icon aria-hidden />
        <AlertTitle>{title}</AlertTitle>
        <AlertDescription>{text}</AlertDescription>
        <AlertAction>
          <Button size='sm' variant='outline' className='text-sm'>
            {action}
          </Button>
          <Button size='icon-xs' variant='ghost' aria-label='Zamknij komunikat' className='text-muted-foreground'>
            <X aria-hidden />
          </Button>
        </AlertAction>
      </Alert>
    ));
  const warehouses = [
    { id: 'waw', name: 'Magazyn Warszawa Okęcie', code: 'MAG-WAW-01 · ul. Szyszkowa 35' },
    { id: 'poz', name: 'Magazyn Poznań Franowo', code: 'MAG-POZ-02 · ul. Franowo 4' },
  ];
  return (
    <Block title='Tabs · Card · Alert · Avatar' note='Variants on the existing ui/* primitives'>
      <div className='flex flex-col gap-6'>
        <Tabs defaultValue='items'>
          <TabsList variant='line'>
            <TabsTrigger value='overview'>Przegląd</TabsTrigger>
            <TabsTrigger value='items'>
              Pozycje <TabsCount>12</TabsCount>
            </TabsTrigger>
            <TabsTrigger value='deliveries'>Dostawy</TabsTrigger>
            <TabsTrigger value='docs'>
              Dokumenty <TabsCount>12</TabsCount>
            </TabsTrigger>
            <TabsTrigger value='history' disabled>
              Historia
            </TabsTrigger>
          </TabsList>
          <TabsContent value='items' className='type-body text-muted-foreground'>
            12 pozycji · 12 480,00 zł netto
          </TabsContent>
        </Tabs>
        <Tabs defaultValue='items'>
          <TabsList variant='pill'>
            <TabsTrigger value='overview'>Przegląd</TabsTrigger>
            <TabsTrigger value='items'>
              Pozycje <TabsCount>12</TabsCount>
            </TabsTrigger>
            <TabsTrigger value='deliveries'>Dostawy</TabsTrigger>
            <TabsTrigger value='docs'>
              Dokumenty <TabsCount>12</TabsCount>
            </TabsTrigger>
            <TabsTrigger value='history' disabled>
              Historia
            </TabsTrigger>
          </TabsList>
        </Tabs>
      </div>
      <div className='grid gap-6 md:grid-cols-3'>
        {[{ label: 'Default' }, { label: 'Interactive (hover)', interactive: true }, { label: 'Selected', interactive: true, selected: true }].map((v, i) => (
          <Card key={v.label} interactive={v.interactive} selected={v.selected} tabIndex={v.interactive ? 0 : undefined} className='rounded-xl'>
            <div className='flex flex-col gap-1 px-5 pt-5'>
              <p className='type-heading-3'>Magazyn Warszawa Okęcie</p>
              <p className='type-caption text-muted-foreground'>MAG-WAW-01 · ul. Szyszkowa 35 · {v.label}</p>
            </div>
            <CardContent className='type-body flex flex-col gap-2 px-5 py-4'>
              {[['Zapełnienie', '78 %'], ['Rampy wolne', '3 z 8'], ['Dostawy dziś', `${14 + i}`]].map(([k, val]) => (
                <div key={k} className='flex gap-2'>
                  <span className='flex-1 text-muted-foreground'>{k}</span>
                  <span className='font-medium tabular-nums'>{val}</span>
                </div>
              ))}
            </CardContent>
            <div className='flex justify-end border-t border-border px-5 py-3'>
              <Button size='sm' variant='outline' className='text-sm'>
                Szczegóły
              </Button>
            </div>
          </Card>
        ))}
      </div>
      <div className='flex flex-col gap-2'>
        <Label>Card selectable group (aria-pressed)</Label>
        <div className='grid gap-3 sm:grid-cols-2'>
          {warehouses.map((w) => (
            <Card
              key={w.id}
              interactive
              selected={selected === w.id}
              role='button'
              tabIndex={0}
              aria-pressed={selected === w.id}
              onClick={() => setSelected(w.id)}
              onKeyDown={(e) => (e.key === 'Enter' || e.key === ' ') && setSelected(w.id)}
              className='rounded-xl p-4'
            >
              <p className='type-body-strong'>{w.name}</p>
              <p className='type-caption text-muted-foreground'>{w.code}</p>
            </Card>
          ))}
        </div>
      </div>
      <div className='grid gap-4 lg:grid-cols-2'>{alert('inline')}</div>
      <div className='-mx-4 flex flex-col sm:mx-0'>{alert('banner')}</div>
      <div className='flex flex-wrap items-center gap-6'>
        {(['sm', 'md', 'lg'] as const).map((size) => (
          <React.Fragment key={size}>
            <Avatar size={size}>
              <AvatarFallback>AK</AvatarFallback>
            </Avatar>
            <Avatar size={size}>
              <AvatarFallback aria-label='Użytkownik'>
                <User aria-hidden />
              </AvatarFallback>
            </Avatar>
          </React.Fragment>
        ))}
        <Avatar size='lg'>
          <AvatarFallback aria-label='Firma'>
            <Building2 aria-hidden />
          </AvatarFallback>
        </Avatar>
      </div>
    </Block>
  );
}

function LayoutSection() {
  return (
    <Block title='Section · DetailLayout' note='PAT-03: main 736 + aside 360, stacks below lg'>
      <DetailLayout
        asideLabel='Podsumowanie zamówienia'
        aside={
          <>
            <Section title='Płatność' description='Termin: 20.11.2026, 09:42' footer={<Button className='w-full'>Opłać teraz</Button>}>
              <div className='type-body flex justify-between'>
                <span className='text-muted-foreground'>Do zapłaty</span>
                <span className='type-heading-3 tabular-nums'>{formatMoney('15350.40')}</span>
              </div>
            </Section>
            <Section title='Historia'>
              <LoadingState preset='text' />
            </Section>
          </>
        }
      >
        <Alert tone='warning'>
          <TriangleAlert aria-hidden />
          <AlertTitle>Kończy się okno płatności</AlertTitle>
          <AlertDescription>Zamówienie zostanie anulowane za 2 h 14 min, jeśli płatność nie wpłynie.</AlertDescription>
        </Alert>
        <Section
          title='Pozycje'
          description='12 pozycji · ChemPol S.A.'
          flush
          actions={
            <Button size='sm' variant='outline' className='text-sm'>
              <Download aria-hidden />
              CSV
            </Button>
          }
        >
          <DataTable label='Pozycje zamówienia' variant='plain' columns={ORDER_COLUMNS.slice(0, 2).concat(ORDER_COLUMNS.slice(4, 5))} data={ORDERS.slice(0, 3)} density='compact' />
        </Section>
      </DetailLayout>
    </Block>
  );
}

function DataDisplayGallery() {
  return (
    <div className='flex flex-col gap-14'>
      <HeaderSection />
      <FilterSection />
      <TableSection />
      <PaginationSection />
      <KpiSection />
      <ChartSection />
      <StatesSection />
      <PrimitivesSection />
      <LayoutSection />
    </div>
  );
}

export default { title: 'Data display & layout (1A)', Component: DataDisplayGallery };
