/* Dev gallery — Phase 3a: domain components for Orders, RFQ and KYB / Platform with Figma demo data (PF-02). */
import * as React from 'react';
import { useForm } from 'react-hook-form';
import { useTranslation } from 'react-i18next';

import { SegmentedFilter } from '@/components/data/SegmentedFilter';
import { CountdownTimer } from '@/components/domain/orders/CountdownTimer';
import { DeliveryWindowGroup, DeliveryWindowOption } from '@/components/domain/orders/DeliveryWindowOption';
import { MarginMeter } from '@/components/domain/orders/MarginMeter';
import { OfferRow } from '@/components/domain/orders/OfferRow';
import { OrderTimeline, orderTimelineSteps, type TimelineStep } from '@/components/domain/orders/OrderTimeline';
import { QuoteBreakdown } from '@/components/domain/orders/QuoteBreakdown';
import { type PriceTier, TierPriceTable, TierPriceTableField } from '@/components/domain/orders/TierPriceTable';
import { DocumentChecklist } from '@/components/domain/platform/DocumentChecklist';
import { ImportReport } from '@/components/domain/platform/ImportReport';
import { RegistryCheckCard } from '@/components/domain/platform/RegistryCheckCard';
import { RiskFactorList } from '@/components/domain/platform/RiskFactorList';
import { WebhookDeliveryRow } from '@/components/domain/platform/WebhookDeliveryRow';
import { AwardAllocationRow } from '@/components/domain/rfq/AwardAllocationRow';
import { cellKey, ComparisonMatrix, type ComparisonMode, type MatrixOffer, type MatrixRow, type MatrixSupplier } from '@/components/domain/rfq/ComparisonMatrix';
import { Money } from '@/components/money/Money';
import { toast } from '@/components/overlays/toast';
import { formatMoney } from '@/lib/format';

// ------------------------------------------------------------------------------------------- helpers

function Block({ title, note, children }: { title: string; note?: string; children: React.ReactNode }) {
  return (
    <div className='flex flex-col gap-4'>
      <div>
        <h3 className='type-heading-3'>{title}</h3>
        {note ? <p className='type-caption text-muted-foreground'>{note}</p> : null}
      </div>
      {children}
    </div>
  );
}

const Row = ({ children, className = '' }: { children: React.ReactNode; className?: string }) => (
  <div className={`flex flex-wrap items-start gap-4 ${className}`}>{children}</div>
);

const Caption = ({ children }: { children: React.ReactNode }) => <span className='type-caption text-muted-foreground'>{children}</span>;

// ---------------------------------------------------------------------------------------------- orders

const OFFER = {
  sellerName: 'Hurtownia Bracia Nowak',
  sellerScore: 92,
  shipFrom: 'Łódź',
  ordersCount: 418,
  priceSource: 'prog' as const,
  unitPrice: '23.40',
  nextTier: { minQty: 50, unitPrice: '21.90' },
  stock: 480,
  eta: 'dostawa jutro',
};

const TIERS: PriceTier[] = [
  { minQty: 1, unitPrice: '24.90' },
  { minQty: 50, unitPrice: '23.40' },
  { minQty: 200, unitPrice: '21.90' },
];

function TierEditDemo({ invalid = false }: { invalid?: boolean }) {
  const form = useForm<{ tiers: PriceTier[] }>({
    defaultValues: { tiers: invalid ? [TIERS[0]!, TIERS[1]!, { minQty: 200, unitPrice: '23,90' }] : TIERS },
  });
  return (
    <form onSubmit={form.handleSubmit(v => toast.success(`Zapisano ${v.tiers.length} progi`))} className='flex flex-col gap-2'>
      <TierPriceTableField control={form.control} name='tiers' />
    </form>
  );
}

const day = (h: number, d = 20) => new Date(Date.UTC(2026, 10, d, h - 1)); // Europe/Warsaw = UTC+1 in November

function OrdersSection() {
  const { t } = useTranslation();
  const [slot, setSlot] = React.useState('thu-8');
  const vertical = orderTimelineSteps('IN_PROCESSING', {
    t,
    meta: {
      SUBMITTED: '18.11.2026, 09:42 · Anna Kowalska',
      PAID: '18.11.2026, 10:14 · PayU',
      IN_PROCESSING: 'od 18.11.2026, 11:02',
      SHIPPED: 'planowane 19.11.2026',
      DELIVERED: 'planowane 20.11.2026, 8–12',
    },
  });
  const failed = orderTimelineSteps('PAYMENT_FAILED', { t, meta: { SUBMITTED: '18.11.2026, 09:42 · Anna Kowalska', PAYMENT_FAILED: '18.11.2026, 10:14 · System' } });
  const now = Date.now();
  return (
    <div className='flex flex-col gap-10'>
      <Block title='OfferRow' note='18:2487 — Default / Hover / Provisional / Inactive. Hover is also live on pointer-over.'>
        <div className='overflow-hidden rounded-lg border border-border'>
          <OfferRow {...OFFER} onAdd={() => toast.success('Dodano do koszyka')} />
          <OfferRow {...OFFER} state='Hover' />
          <OfferRow {...OFFER} state='Provisional' moq={10} />
          <OfferRow {...OFFER} state='Inactive' />
        </div>
      </Block>

      <Block title='TierPriceTable' note='18:2672 — Read / Edit / Error (react-hook-form field array; edit the 3rd price to see validation).'>
        <Row className='gap-8'>
          <TierPriceTable tiers={TIERS} />
          <TierEditDemo />
          <TierEditDemo invalid />
        </Row>
      </Block>

      <Block title='MarginMeter' note='18:2722 — Good ≥ 10 % / Low 5–10 % / Below < 5 % (blocks saving) / Override.'>
        <Row className='gap-8'>
          <MarginMeter percent={14.2} />
          <MarginMeter percent={7.1} />
          <MarginMeter percent={3.4} />
          <MarginMeter percent={4.1} override={{ approvedBy: 'J. Wiśniewski', approvedAt: '2026-11-18T10:00:00Z' }} />
        </Row>
      </Block>

      <Block title='QuoteBreakdown' note='18:2762 — Normal / Fallback.'>
        <Row className='gap-8'>
          {(['Normal', 'Fallback'] as const).map(mode => (
            <QuoteBreakdown
              key={mode}
              mode={mode}
              lines={[
                { label: 'Transport (2 palety · 132 km)', amount: '164.00' },
                { label: 'Dopłata paliwowa 9 %', amount: '14.76' },
                { label: 'Okno 8:00–12:00', amount: '25.00' },
              ]}
              total='203.76'
            />
          ))}
        </Row>
      </Block>

      <Block title='DeliveryWindowOption' note='18:2796 — radio group (arrow keys): Default / Selected / Unavailable.'>
        <DeliveryWindowGroup value={slot} onValueChange={setSlot} aria-label='Okno dostawy' className='max-w-[600px] grid-cols-3'>
          <DeliveryWindowOption value='thu-8' start={day(8)} end={day(12)} risk='Good' surcharge='25.00' />
          <DeliveryWindowOption value='thu-12' start={day(12)} end={day(16)} risk='Mid' surcharge='25.00' />
          <DeliveryWindowOption value='thu-16' start={day(16)} end={day(20)} unavailable />
        </DeliveryWindowGroup>
      </Block>

      <Block title='OrderTimeline' note='18:2904 — Vertical / Horizontal, steps from the order status registry (Done / Current / Future / Failed).'>
        <Row className='gap-12'>
          <OrderTimeline steps={vertical} className='w-80' />
          <OrderTimeline steps={failed} className='w-80' />
        </Row>
        <OrderTimeline steps={vertical.map(({ meta: _meta, ...s }): TimelineStep => s)} orientation='Horizontal' className='max-w-[960px]' />
      </Block>

      <Block title='CountdownTimer' note='18:2932 — Normal > 1 h / Warning ≤ 1 h / Overdue; live region announces once a minute.'>
        <Row>
          <CountdownTimer deadline={now + (3 * 3600 + 12 * 60 + 45) * 1000} label='do końca okna płatności' />
          <CountdownTimer deadline={now + 42 * 60_000} label='do odcięcia zamówień (cut-off 14:00)' />
          <CountdownTimer deadline={now - 3 * 3_600_000} label='SLA odpowiedzi na spór' />
        </Row>
      </Block>
    </div>
  );
}

// ------------------------------------------------------------------------------------------------- rfq

const SUPPLIERS: MatrixSupplier[] = [
  { id: 'chempol', name: 'ChemPol S.A.', meta: 'Ocena 92 · dostawa 3 dni', shortlisted: true },
  { id: 'folmax', name: 'Folmax sp. z o.o.', meta: 'Ocena 78 · dostawa 3 dni' },
  { id: 'pakserwis', name: 'PakSerwis', meta: 'Ocena 78 · dostawa 3 dni' },
];

const o = (price: string, landed: string, deviation: number, extra: Partial<MatrixOffer> = {}): MatrixOffer => ({
  unitPrice: price,
  landedUnitPrice: landed,
  deviation,
  quantity: 500,
  requestedQuantity: 500,
  ...extra,
});

const ITEM_ROWS: MatrixRow[] = [
  {
    id: 'L1',
    label: 'Folia stretch 23 µm · 500 szt. · cel 22,80 zł',
    offers: { chempol: o('21.90', '23.10', -4.1), folmax: o('22.10', '23.30', -3.1), pakserwis: o('21.50', '22.70', -5.7, { expired: true }) },
  },
  {
    id: 'L2',
    label: 'Taśma 48 mm · 1 200 szt. · cel 3,10 zł',
    offers: {
      chempol: o('3.05', '3.22', 3.9, { quantity: 1200, requestedQuantity: 1200 }),
      folmax: o('2.95', '3.14', 1.3, { quantity: 1200, requestedQuantity: 1200, substitute: 'Folia 20 µm' }),
      pakserwis: o('2.90', '3.04', -1.9, { quantity: 1200, requestedQuantity: 1200 }),
    },
  },
  {
    id: 'L3',
    label: 'Karton 600×400 · 800 szt. · cel 4,20 zł',
    offers: {
      chempol: o('4.25', '4.46', 6.2, { quantity: 300, requestedQuantity: 800 }),
      folmax: o('3.95', '4.10', -2.4, { quantity: 800, requestedQuantity: 800 }),
      pakserwis: null,
    },
  },
];

const TOTAL_ROW: MatrixRow = {
  id: 'total',
  label: 'Razem (3 pozycje) · cel 31 200 zł',
  offers: {
    chempol: o('12740.00', '13160.00', -1.1, { quantity: 3, requestedQuantity: 3, unit: 'poz.' }),
    folmax: o('13420.00', '13420.00', 0.9, { quantity: 3, requestedQuantity: 3, unit: 'poz.' }),
    pakserwis: o('9850.00', '13310.00', 6.2, { quantity: 2, requestedQuantity: 3, unit: 'poz.' }),
  },
};

function RfqSection() {
  const [mode, setMode] = React.useState<ComparisonMode>('PerItem');
  const [shortlist, setShortlist] = React.useState<Set<string>>(new Set(['chempol']));
  const [award, setAward] = React.useState<Record<string, string>>({ L1: 'chempol', L2: 'pakserwis', L3: 'folmax' });
  const [mapped, setMapped] = React.useState<string | undefined>('tasma-48');
  const [qty, setQty] = React.useState(500);
  const suppliers = SUPPLIERS.map(s => ({ ...s, shortlisted: shortlist.has(s.id) }));
  const selected = mode === 'PerItem' ? Object.entries(award).map(([r, s]) => cellKey(r, s)) : [cellKey('total', 'chempol')];
  const products = [
    { value: 'tasma-48', label: 'Taśma pakowa 48 mm × 66 m', description: 'TP-48-66' },
    { value: 'karton-600', label: 'Karton klapowy 600×400×400', description: 'KK-600-400' },
  ];
  return (
    <div className='flex flex-col gap-10'>
      <Block
        title='ComparisonMatrix'
        note='21:3439 — Total / PerItem. Grid: Tab into the matrix, arrows / Home / End move, Enter or Space awards the cell; ★ toggles the shortlist. Sticky first column + header.'
      >
        <SegmentedFilter
          label='Tryb porównania'
          value={mode}
          onValueChange={setMode}
          options={[
            { value: 'Total', label: 'Całość' },
            { value: 'PerItem', label: 'Po pozycjach' },
          ]}
        />
        <ComparisonMatrix
          mode={mode}
          suppliers={suppliers}
          rows={ITEM_ROWS}
          totalRow={TOTAL_ROW}
          totals={{ chempol: '30410.00', folmax: '32980.00', pakserwis: '31750.00' }}
          selected={selected}
          onCellSelect={(rowId, supplierId) => mode === 'PerItem' && setAward(a => ({ ...a, [rowId]: supplierId }))}
          onToggleShortlist={id =>
            setShortlist(s => {
              const next = new Set(s);
              if (next.has(id)) next.delete(id);
              else next.add(id);
              return next;
            })
          }
          className='max-w-[780px]'
        />
        <p className='type-body'>
          Przydział po pozycjach: <strong className='tabular-nums'>{formatMoney('12980.00')}</strong> · najlepsza oferta w całości:{' '}
          <span className='tabular-nums'>{formatMoney('13160.00')}</span>
        </p>
      </Block>

      <Block title='AwardAllocationRow' note='21:3497 — Catalog / FreeText (mapped) / Unmapped (blocks the award). Sum = 12 980,00 zł (PF-02).'>
        <div className='flex max-w-[960px] flex-col gap-3'>
          <AwardAllocationRow title='Folia stretch 23 µm' sku='FS-23-500' supplierName='ChemPol S.A.' quantity={qty} onQuantityChange={setQty} requestedQuantity={500} value='10950.00' />
          <AwardAllocationRow
            title='taśma pakowa 48 mm, brązowa'
            freeText
            supplierName='PakSerwis'
            quantity={1200}
            onQuantityChange={() => undefined}
            requestedQuantity={1200}
            value='1310.00'
            productOptions={products}
            mappedProductId={mapped}
            onMapProduct={setMapped}
          />
          <AwardAllocationRow title='folia do palet ok. 20-25 mikronów' freeText supplierName='Folmax sp. z o.o.' quantity={800} onQuantityChange={() => undefined} requestedQuantity={800} value='720.00' productOptions={products} onMapProduct={() => undefined} />
          <div className='flex items-center justify-end gap-3 px-4'>
            <Caption>Razem przydział</Caption>
            <Money amount='12980.00' showBasis layout='inline' emphasize />
          </div>
        </div>
      </Block>
    </div>
  );
}

// -------------------------------------------------------------------------------------------- platform

function PlatformSection() {
  const [retrying, setRetrying] = React.useState(false);
  const vatFields = (account: string, mismatch = false, pending = false) => [
    { label: 'Status VAT', value: pending ? null : 'Czynny' },
    { label: 'Rachunek', value: account, mono: true, mismatch },
  ];
  return (
    <div className='flex flex-col gap-10'>
      <Block title='RegistryCheckCard' note='22:3062 — OK / Mismatch / Unavailable ("Sprawdź ponownie") / Pending.'>
        <Row>
          <RegistryCheckCard state='OK' registry='Biała lista VAT (MF)' fields={vatFields('PL 61 1090 … 0000')} footnote='Sprawdzono 18.11.2026, 11:40' />
          <RegistryCheckCard
            state='Mismatch'
            registry='Biała lista VAT (MF)'
            fields={vatFields('PL 12 1140 … 4410 ≠ deklarowany', true)}
            footnote='Sprawdzono 18.11.2026, 11:40'
          />
          <RegistryCheckCard
            state='Unavailable'
            registry='Biała lista VAT (MF)'
            fields={vatFields('PL 61 1090 … 0000')}
            footnote='Ostatnia próba 11:42 · ponowimy za 15 min'
            retrying={retrying}
            onRetry={() => {
              setRetrying(true);
              window.setTimeout(() => setRetrying(false), 1500);
            }}
          />
          <RegistryCheckCard state='Pending' registry='Biała lista VAT (MF)' fields={vatFields('PL 61 1090 … 0000', false, true)} footnote='Sprawdzono 18.11.2026, 11:40' />
        </Row>
      </Block>

      <Block title='RiskFactorList' note='22:3106 — Buyer / KYB.'>
        <Row>
          <RiskFactorList
            type='Buyer'
            score={58}
            factors={[
              { label: 'Opóźnienia płatności 90 dni', points: 18 },
              { label: 'Wartość zamówienia > 3× średnia', points: 14 },
              { label: 'Nowy adres dostawy', points: 8 },
              { label: 'Historia 26 mies.', points: -6 },
            ]}
          />
          <RiskFactorList
            type='KYB'
            score={34}
            factors={[
              { label: 'Zmiana zarządu < 6 mies.', points: 12 },
              { label: 'Rachunek spoza białej listy', points: 15 },
              { label: 'Kapitał zakładowy < 50 tys. zł', points: 7 },
              { label: 'Aktywny VAT, VIES OK', points: 0 },
            ]}
          />
        </Row>
      </Block>

      <Block title='DocumentChecklist' note='22:3224 — KYB / Onboarding.'>
        <Row>
          <DocumentChecklist
            type='KYB'
            onAction={id => toast.info(`Prześlij: ${id}`)}
            items={[
              { id: 'krs', title: 'Odpis KRS (≤ 3 mies.)', description: 'KRS_odpis_2026.pdf · zaakceptowany', status: 'done' },
              { id: 'regon', title: 'Zaświadczenie o nadaniu NIP / REGON', description: 'REGON.pdf · zaakceptowany', status: 'done' },
              { id: 'poa', title: 'Pełnomocnictwo osoby reprezentującej', description: 'Brak podpisu kwalifikowanego — prześlij ponownie', status: 'rejected' },
              { id: 'bank', title: 'Potwierdzenie rachunku bankowego', description: 'Wymagane do płatności odroczonych', status: 'missing' },
            ]}
          />
          <DocumentChecklist
            type='Onboarding'
            onAction={id => toast.info(`Uzupełnij: ${id}`)}
            items={[
              { id: 'company', title: 'Dane firmy', description: 'Uzupełnione', status: 'done' },
              { id: 'address', title: 'Adres dostawy', description: '1 adres', status: 'done' },
              { id: 'users', title: 'Użytkownicy i role', description: 'Zaproś co najmniej 1 osobę', status: 'missing' },
              { id: 'integration', title: 'Integracja (opcjonalnie)', description: 'Możesz pominąć', status: 'missing' },
            ]}
          />
        </Row>
      </Block>

      <Block title='ImportReport' note='22:3370 — Running / Done / WithErrors / Failed.'>
        <div className='grid gap-4 lg:grid-cols-2'>
          <ImportReport state='Running' fileName='cennik_listopad.csv' totalRows={1248} savedRows={612} errorCount={0} progress={49} />
          <ImportReport state='Done' fileName='cennik_listopad.csv' totalRows={1248} savedRows={1248} errorCount={0} />
          <ImportReport
            state='WithErrors'
            fileName='cennik_listopad.csv'
            totalRows={1248}
            savedRows={1231}
            errorCount={17}
            errors={[
              { row: 14, column: 'gtin', message: 'Nieprawidłowa suma kontrolna GTIN-13' },
              { row: 87, column: 'price_net', message: 'Cena ≤ 0' },
              { row: 203, column: 'unit', message: 'Nieznana jednostka „opak”' },
            ]}
            onDownloadErrors={() => toast.info('Pobieranie raportu błędów')}
          />
          <ImportReport
            state='Failed'
            fileName='cennik_listopad.csv'
            totalRows={null}
            savedRows={0}
            errorCount={0}
            failureMessage='Plik nie jest w formacie UTF-8 CSV. Użyj szablonu.'
          />
        </div>
      </Block>

      <Block title='WebhookDeliveryRow' note='22:3437 — Success / Retrying / Failed.'>
        <div className='max-w-[960px] overflow-hidden rounded-lg border border-border'>
          {(
            [
              { state: 'Success', httpStatus: 200, durationMs: 142 },
              { state: 'Retrying', httpStatus: 503, attempt: 2, nextAttemptAt: '2026-11-18T10:47:00Z' },
              { state: 'Failed', httpStatus: 503, attempt: 5 },
            ] as const
          ).map(r => (
            <WebhookDeliveryRow
              key={r.state}
              {...r}
              event='order.status_changed'
              url='https://erp.nowak.pl/hooks/nexlify'
              deliveredAt='2026-11-18T10:42:07Z'
              onDetails={() => toast.info('Szczegóły dostarczenia')}
              onRetry={() => toast.success('Wysłano ponownie')}
            />
          ))}
        </div>
      </Block>
    </div>
  );
}

// ------------------------------------------------------------------------------------------------ page

function DomainOrdersRfqPlatformGallery() {
  return (
    <div className='flex flex-col gap-16'>
      <section className='flex flex-col gap-6'>
        <h3 className='type-heading-2'>Domain · Orders</h3>
        <OrdersSection />
      </section>
      <section className='flex flex-col gap-6'>
        <h3 className='type-heading-2'>Domain · RFQ</h3>
        <RfqSection />
      </section>
      <section className='flex flex-col gap-6'>
        <h3 className='type-heading-2'>Domain · KYB & Platform</h3>
        <PlatformSection />
      </section>
    </div>
  );
}

export default { title: 'Domain · Orders, RFQ & Platform', Component: DomainOrdersRfqPlatformGallery };
