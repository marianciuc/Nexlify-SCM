import { Link } from '@tanstack/react-router';
import { createColumnHelper } from '@tanstack/react-table';
import { Archive, ArchiveRestore, Check, Pencil } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import {
  useArchiveCounterparty,
  useCounterpartyPricesQuery,
  useCounterpartyQuery,
  useCounterpartySummaryQuery,
  usePriceListQuery,
  useRestoreCounterparty,
  useSaveCounterpartyPrices,
  type CounterpartyDocRef,
  type CounterpartyOrderRef,
  type CounterpartyView,
} from '@/api/trade';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { DataTable } from '@/components/data/DataTable';
import { MonoCell, TextCell } from '@/components/data/DataTableCells';
import { EmptyState } from '@/components/feedback/EmptyState';
import { KeyValueList } from '@/components/layout/KeyValueList';
import { Section } from '@/components/layout/Section';
import { Money } from '@/components/money/Money';
import { BackLink } from '@/components/navigation/BackLink';
import { useCrumbLabel } from '@/components/navigation/crumb-label';
import { toast } from '@/components/overlays/toast';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs';
import { useCan } from '@/lib/access';
import { formatDate, formatNumber } from '@/lib/format';
import { DetailPage } from '@/patterns/DetailPage';

import { staticColumns } from '../../warehouse/shared/columns';
import {
  toCounterpartyPrices,
  toTierRows,
  validateTiers,
  type TierRow,
} from '../pricing/price-model';
import { TierEditor } from '../pricing/TierEditor';
import { KindChips } from '../trade-cells';
import { useTradeError } from '../trade-errors';
import { TRADE_PATHS, formatNetPrice, useTradeAccess } from '../TradeAccess';

import { CounterpartyFormScreen } from './CounterpartyFormScreen';
import { CounterpartySettlementTab } from './CounterpartySettlementTab';

const orderCol = createColumnHelper<CounterpartyOrderRef>();
const docCol = createColumnHelper<CounterpartyDocRef>();
const dash = '—';

/** SCR-T03 Kontrahent — karta: data, summary (orders, turnover, last documents), individual prices. */
export function CounterpartyCardScreen({
  counterpartyId,
  edit = false,
}: {
  counterpartyId: string;
  /** Opens the edit form at once (`?edit=1`, "Edytuj" of the list). */
  edit?: boolean;
}) {
  const { t } = useTranslation();
  const query = useCounterpartyQuery(counterpartyId);
  const counterparty = query.data;
  useCrumbLabel(counterparty ? (counterparty.shortName ?? counterparty.name) : undefined);
  const back = (
    <BackLink to={TRADE_PATHS.counterparties} variant='link'>
      {t('trade.counterparties.back')}
    </BackLink>
  );

  if (!counterparty) {
    return (
      <DetailPage
        header={{ eyebrow: back, title: t('trade.counterparties.card.title') }}
        state={
          query.isLoading
            ? { type: 'loading' }
            : query.isError
              ? { type: 'error', onRetry: () => void query.refetch() }
              : { type: 'notFound' }
        }
      >
        {null}
      </DetailPage>
    );
  }
  return <CounterpartyCard counterparty={counterparty} back={back} startEditing={edit} />;
}

function CounterpartyCard({
  counterparty,
  back,
  startEditing,
}: {
  counterparty: CounterpartyView;
  back: React.ReactNode;
  startEditing: boolean;
}) {
  const { t } = useTranslation();
  const { canManageCounterparties, canSeePrices } = useTradeAccess();
  const canReadFinance = useCan('finance.read');
  const [editing, setEditing] = React.useState(startEditing && canManageCounterparties);
  const archive = useArchiveCounterparty();
  const restore = useRestoreCounterparty();
  const toError = useTradeError();
  const summary = useCounterpartySummaryQuery(counterparty.id);
  const priceList = usePriceListQuery(canSeePrices ? counterparty.priceListId : undefined);
  const archived = counterparty.status === 'ARCHIVED';

  if (editing) {
    return (
      <CounterpartyFormScreen
        counterpartyId={counterparty.id}
        onSaved={() => setEditing(false)}
        onCancel={() => setEditing(false)}
      />
    );
  }

  const address = [
    counterparty.street,
    [counterparty.postalCode, counterparty.city].filter(Boolean).join(' '),
    counterparty.country && counterparty.country !== 'PL' ? counterparty.country : null,
  ]
    .filter(Boolean)
    .join(', ');

  const change = (action: 'archive' | 'restore') =>
    (action === 'archive' ? archive : restore).mutate(counterparty.id, {
      onSuccess: () =>
        toast.success(t(`trade.counterparties.${action}.done`, { name: counterparty.name })),
      onError: error => toast.error(toError(error).title, { description: toError(error).description }),
    });

  const orderColumns: DataTableColumn<CounterpartyOrderRef>[] = staticColumns([
    orderCol.accessor('number', {
      header: t('trade.counterparties.card.columns.number'),
      meta: { type: 'mono', label: t('trade.counterparties.card.columns.number'), width: '190px', mobile: 'title' },
      cell: info => (
        <Link
          to={
            info.row.original.kind === 'SALES'
              ? TRADE_PATHS.salesOrder(info.row.original.id)
              : TRADE_PATHS.purchaseOrder(info.row.original.id)
          }
          className='type-mono text-primary hover:underline'
        >
          {info.getValue()}
        </Link>
      ),
    }),
    orderCol.accessor('kind', {
      header: t('trade.counterparties.card.columns.kind'),
      meta: { label: t('trade.counterparties.card.columns.kind'), width: '150px' },
      cell: info => <TextCell>{t(`trade.counterparties.card.orderKind.${info.getValue()}`)}</TextCell>,
    }),
    orderCol.accessor('status', {
      header: t('trade.counterparties.card.columns.status'),
      meta: { label: t('trade.counterparties.card.columns.status') },
      cell: info => (
        <TextCell>
          {t(`trade.orderStatus.${info.getValue()}`, { defaultValue: info.getValue() })}
        </TextCell>
      ),
    }),
    orderCol.accessor('orderDate', {
      header: t('trade.counterparties.card.columns.date'),
      meta: { type: 'number', label: t('trade.counterparties.card.columns.date'), width: '120px', mobile: 'trailing' },
      cell: info => <MonoCell className='text-right'>{formatDate(info.getValue())}</MonoCell>,
    }),
  ]);

  const docColumns: DataTableColumn<CounterpartyDocRef>[] = staticColumns([
    docCol.accessor('number', {
      header: t('trade.counterparties.card.columns.number'),
      meta: { type: 'mono', label: t('trade.counterparties.card.columns.number'), width: '230px', mobile: 'title' },
      cell: info => (
        <Link
          to='/supplier/inventory/documents/$docId'
          params={{ docId: info.row.original.id }}
          className='type-mono text-primary hover:underline'
        >
          {info.getValue()}
        </Link>
      ),
    }),
    docCol.accessor('type', {
      header: t('trade.counterparties.card.columns.type'),
      meta: { label: t('trade.counterparties.card.columns.type'), width: '90px' },
    }),
    docCol.accessor('status', {
      header: t('trade.counterparties.card.columns.status'),
      meta: { label: t('trade.counterparties.card.columns.status') },
      cell: info => (
        <TextCell>
          {t(`warehouse.stockDocs.status.${info.getValue()}`, { defaultValue: info.getValue() })}
        </TextCell>
      ),
    }),
    docCol.accessor('docDate', {
      header: t('trade.counterparties.card.columns.date'),
      meta: { type: 'number', label: t('trade.counterparties.card.columns.date'), width: '120px', mobile: 'trailing' },
      cell: info => <MonoCell className='text-right'>{formatDate(info.getValue())}</MonoCell>,
    }),
  ]);

  const s = summary.data;
  // the key is absent for a role without trade prices: nothing is shown, not a dash
  const turnover = s && s.turnoverNet12m != null ? s.turnoverNet12m : null;

  const sections = (
    <>
      <Section title={t('trade.counterparties.card.data')}>
        <KeyValueList
          items={[
            { id: 'kind', label: t('trade.counterparties.columns.kind'), value: <KindChips isCustomer={counterparty.isCustomer} isSupplier={counterparty.isSupplier} /> },
            { id: 'nip', label: t('trade.counterparties.columns.nip'), value: counterparty.nip ?? dash, mono: true },
            { id: 'regon', label: t('trade.counterparties.form.regon'), value: counterparty.regon ?? dash, mono: true },
            { id: 'krs', label: t('trade.counterparties.form.krs'), value: counterparty.krs ?? dash, mono: true },
            { id: 'address', label: t('trade.counterparties.card.address'), value: address || dash },
            { id: 'email', label: t('trade.counterparties.form.email'), value: counterparty.email ?? dash },
            { id: 'phone', label: t('trade.counterparties.form.phone'), value: counterparty.phone ?? dash },
            { id: 'terms', label: t('trade.counterparties.form.paymentTermDays'), value: t('trade.counterparties.days', { count: counterparty.paymentTermDays }) },
            // The discount is a trade-price key: absent from the JSON for a pure warehouse operator, so no row for them.
            ...(counterparty.isCustomer && canSeePrices
              ? [
                  {
                    id: 'discount',
                    label: t('trade.counterparties.form.discountPct'),
                    value: counterparty.discountPct == null ? dash : `${formatNumber(counterparty.discountPct)} %`,
                  },
                  ...(canSeePrices
                    ? [
                        {
                          id: 'priceList',
                          label: t('trade.counterparties.form.priceList'),
                          value: counterparty.priceListId
                            ? (priceList.data?.name ?? counterparty.priceListId)
                            : dash,
                        },
                      ]
                    : []),
                ]
              : []),
            { id: 'vat', label: t('trade.counterparties.card.vatStatus'), value: counterparty.vatStatus ?? dash },
            ...(counterparty.platformCompanyName
              ? [{ id: 'platform', label: t('trade.counterparties.card.platformCompany'), value: counterparty.platformCompanyName }]
              : []),
            { id: 'note', label: t('trade.counterparties.form.note'), value: counterparty.note ?? dash },
          ]}
        />
      </Section>

      <Section title={t('trade.counterparties.card.summary.title')}>
        {summary.isLoading ? (
          <p className='type-body text-muted-foreground'>{t('trade.counterparties.card.summary.loading')}</p>
        ) : summary.isError || !s ? (
          <p role='alert' className='type-body text-destructive'>
            {t('trade.counterparties.card.summary.error')}
          </p>
        ) : (
          <KeyValueList
            items={[
              { id: 'openSales', label: t('trade.counterparties.card.summary.openSales'), value: formatNumber(s.openSalesOrders) },
              { id: 'openPurchase', label: t('trade.counterparties.card.summary.openPurchase'), value: formatNumber(s.openPurchaseOrders) },
              ...(turnover !== null
                ? [{ id: 'turnover', label: t('trade.counterparties.card.summary.turnover'), value: <Money amount={turnover} showBasis={false} size='inherit' /> }]
                : []),
            ]}
          />
        )}
      </Section>

      <Section title={t('trade.counterparties.card.lastOrders')} flush>
        <DataTable
          label={t('trade.counterparties.card.lastOrders')}
          columns={orderColumns}
          data={s?.lastOrders ?? []}
          getRowId={o => `${o.kind}-${o.id}`}
          loading={summary.isLoading}
          stickyHeader={false}
          empty={<EmptyState size='inline' title={t('trade.counterparties.card.noOrders')} />}
        />
      </Section>

      <Section title={t('trade.counterparties.card.lastDocuments')} flush>
        <DataTable
          label={t('trade.counterparties.card.lastDocuments')}
          columns={docColumns}
          data={s?.lastDocuments ?? []}
          getRowId={d => d.id}
          loading={summary.isLoading}
          stickyHeader={false}
          empty={<EmptyState size='inline' title={t('trade.counterparties.card.noDocuments')} />}
        />
      </Section>

      {canSeePrices && counterparty.isCustomer ? (
        <IndividualPrices counterparty={counterparty} editable={canManageCounterparties && !archived} />
      ) : null}
    </>
  );

  return (
    <DetailPage
      header={{
        eyebrow: back,
        title: counterparty.name,
        status: (
          <StatusChip
            tone={archived ? 'neutral' : 'success'}
            label={t(`trade.counterparties.status.${counterparty.status}`)}
            size='md'
          />
        ),
        subtitle: [counterparty.nip ? `NIP ${counterparty.nip}` : null, counterparty.city]
          .filter(Boolean)
          .join(' · '),
        actions: canManageCounterparties ? (
          <>
            {archived ? (
              <Button variant='outline' loading={restore.isPending} onClick={() => change('restore')}>
                <ArchiveRestore aria-hidden />
                {t('trade.counterparties.actions.restore')}
              </Button>
            ) : (
              <Button variant='outline' loading={archive.isPending} onClick={() => change('archive')}>
                <Archive aria-hidden />
                {t('trade.counterparties.actions.archive')}
              </Button>
            )}
            <Button onClick={() => setEditing(true)}>
              <Pencil aria-hidden />
              {t('trade.counterparties.actions.edit')}
            </Button>
          </>
        ) : undefined,
      }}
    >
      {canReadFinance ? (
        <Tabs defaultValue='data' className='min-w-0'>
          <TabsList variant='line' aria-label={t('trade.counterparties.card.tabs.label')}>
            <TabsTrigger value='data'>{t('trade.counterparties.card.tabs.data')}</TabsTrigger>
            <TabsTrigger value='settlements'>{t('trade.counterparties.card.tabs.settlements')}</TabsTrigger>
          </TabsList>
          <TabsContent value='data' className='flex flex-col gap-5 pt-4'>
            {sections}
          </TabsContent>
          <TabsContent value='settlements' className='pt-4'>
            <CounterpartySettlementTab counterpartyId={counterparty.id} />
          </TabsContent>
        </Tabs>
      ) : (
        sections
      )}
    </DetailPage>
  );
}

/** Individual prices of a customer: the whole set is replaced on save; periods of different tiers may overlap. */
function IndividualPrices({ counterparty, editable }: { counterparty: CounterpartyView; editable: boolean }) {
  const { t } = useTranslation();
  const { canManageSales } = useTradeAccess();
  const prices = useCounterpartyPricesQuery(counterparty.id);
  const save = useSaveCounterpartyPrices();
  const toError = useTradeError();
  const [rows, setRows] = React.useState<TierRow[] | null>(null);
  const [submitted, setSubmitted] = React.useState(false);
  const mayEdit = editable && canManageSales;

  const errors = rows ? validateTiers(rows) : {};
  const submit = () => {
    setSubmitted(true);
    if (!rows || Object.keys(errors).length > 0) return;
    save.mutate(
      { counterpartyId: counterparty.id, prices: toCounterpartyPrices(rows) },
      {
        onSuccess: () => {
          toast.success(t('trade.counterparties.card.prices.saved'));
          setRows(null);
        },
      }
    );
  };
  const error = save.error ? toError(save.error) : null;

  return (
    <Section
      title={t('trade.counterparties.card.prices.title')}
      description={t('trade.counterparties.card.prices.description')}
      actions={
        mayEdit && rows === null ? (
          <Button
            variant='outline'
            size='sm'
            disabled={prices.isLoading}
            onClick={() => {
              save.reset();
              setSubmitted(false);
              setRows(toTierRows(prices.data ?? []));
            }}
          >
            <Pencil aria-hidden />
            {t('trade.counterparties.card.prices.edit')}
          </Button>
        ) : undefined
      }
    >
      {rows === null ? (
        (prices.data ?? []).length === 0 ? (
          <p className='type-body text-muted-foreground'>{t('trade.counterparties.card.prices.none')}</p>
        ) : (
          <ul className='flex flex-col divide-y divide-border'>
            {(prices.data ?? []).map((p, i) => (
              <li key={`${p.productId}-${p.minQty}-${p.validFrom}-${i}`} className='flex flex-wrap items-baseline gap-x-4 gap-y-1 py-2'>
                <span className='min-w-0 flex-1 whitespace-normal break-words'>
                  {p.name}
                  <span className='type-caption block text-muted-foreground'>{p.sku}</span>
                </span>
                <span className='type-caption text-muted-foreground'>
                  {t('trade.counterparties.card.prices.fromQty', { count: p.minQty })}
                </span>
                <span className='type-mono text-right tabular-nums'>{formatNetPrice(p.netPrice)}</span>
                <span className='type-caption w-44 text-right text-muted-foreground'>
                  {p.validFrom || p.validTo
                    ? `${p.validFrom ? formatDate(p.validFrom) : '…'} – ${p.validTo ? formatDate(p.validTo) : '…'}`
                    : t('trade.pricing.list.noPeriod')}
                </span>
              </li>
            ))}
          </ul>
        )
      ) : (
        <div className='flex flex-col gap-4'>
          {error ? (
            <p role='alert' className='type-caption text-destructive'>{`${error.title}. ${error.description}`}</p>
          ) : null}
          <TierEditor rows={rows} onChange={setRows} withPeriod errors={submitted ? errors : {}} />
          <div className='flex justify-end gap-2'>
            <Button type='button' variant='outline' onClick={() => setRows(null)} disabled={save.isPending}>
              {t('trade.counterparties.form.cancel')}
            </Button>
            <Button type='button' onClick={submit} loading={save.isPending}>
              <Check aria-hidden />
              {t('trade.counterparties.card.prices.save')}
            </Button>
          </div>
        </div>
      )}
    </Section>
  );
}
