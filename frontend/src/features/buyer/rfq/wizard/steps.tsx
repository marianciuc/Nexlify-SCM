import {
  Ban,
  Bell,
  Box,
  ChevronDown,
  ClipboardList,
  EyeOff,
  FileText,
  Globe,
  Info,
  ListFilter,
  ListOrdered,
  Mail,
  Plus,
  Send,
  Settings,
  Tag,
  Truck,
  Upload,
  UserPlus,
  Users,
} from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useDeliveryLocationsQuery } from '@/api/orders/purchase-queries';
import type { DeliveryLocation } from '@/api/orders/purchase-types';
import {
  MIN_SELLER_RELIABILITY,
  rfqReach,
  targetTotal,
  topCategory,
  type BuyerRfqLine,
  type BuyerRfqParams,
  type BuyerRfqScope,
  type RfqSellerCandidate,
  type SaveRfqDraftPayload,
} from '@/api/rfq';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { DataTable } from '@/components/data/DataTable';
import { ActionsCell } from '@/components/data/DataTableCells';
import { ChoiceMenu, FacetFilter } from '@/components/data/FacetMenu';
import { FilterBar } from '@/components/data/FilterBar';
import { KpiCard } from '@/components/data/KpiCard';
import { KpiGrid } from '@/components/data/KpiGrid';
import { EmptyState } from '@/components/feedback/EmptyState';
import { InfoNote, Notice } from '@/components/feedback/Notice';
import { DatePicker } from '@/components/forms/DatePicker';
import { Field } from '@/components/forms/FormField';
import { RadioCard, RadioCardGroup } from '@/components/forms/RadioCard';
import { SwitchField } from '@/components/forms/SwitchField';
import { KeyValueList } from '@/components/layout/KeyValueList';
import { Section } from '@/components/layout/Section';
import { StatusChip } from '@/components/status/StatusChip';
import { TierBadge } from '@/components/status/TierBadge';
import { Button } from '@/components/ui/button';
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuTrigger,
} from '@/components/ui/dropdown-menu';
import { Input } from '@/components/ui/input';
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from '@/components/ui/select';
import {
  EMPTY_VALUE,
  formatDate,
  formatMoney,
  formatNip,
  formatQuantity,
  formatTime,
  formatWeekdayDate,
} from '@/lib/format';
import { cn } from '@/lib/utils';

import { shortLineName } from '../shared';

/** The buyer's default delivery location (first of `/companies/me/locations`, as the RFQ service uses); undefined while loading. */
const useDefaultDeliveryLocation = (): DeliveryLocation | undefined => useDeliveryLocationsQuery().data?.[0];
/** Address without the "ul." prefix; the city is appended unless the address already ends with it. */
const locationLabel = (location: DeliveryLocation | undefined) => {
  if (!location) return EMPTY_VALUE;
  const street = location.address.replace(/^ul\.\s*/, '');
  const city = location.city.replace(/^\d{2}-\d{3}\s*/, '');
  return !city || street.endsWith(city) ? street : `${street}, ${city}`;
};

export type WizardDraft = SaveRfqDraftPayload & { number?: string; deliveryBy?: string | null };

// ------------------------------------------------------------------------------------------ step 1

const SCOPE_ICON: Record<BuyerRfqScope, typeof Truck> = { CATEGORIES: Tag, INVITED: Mail, PUBLIC: Globe };
const SWITCHES = ['targetPriceVisible', 'partialQuantities', 'substitutesAllowed', 'awardPerLine', 'earlyAward'] as const;

/** SCR-114 Nowe zapytanie — parametry. X: deadline < 24 h (on the field). */
export function ParamsStep({
  params,
  onChange,
  errors,
}: {
  params: BuyerRfqParams;
  onChange: (patch: Partial<BuyerRfqParams>) => void;
  errors: { title?: string; deadline?: string };
}) {
  const { t } = useTranslation();
  return (
    <>
      <Section title={t('buyer.rfq.wizard.params.title')} contentClassName='flex flex-col gap-4'>
        <Field label={t('buyer.rfq.wizard.params.name')} required error={errors.title}>
          <Input value={params.title} maxLength={120} onChange={(e) => onChange({ title: e.target.value })} />
        </Field>
        <div className='grid gap-4 sm:grid-cols-[minmax(0,1fr)_240px]'>
          <Field label={t('buyer.rfq.wizard.params.deadline')} required hint={t('buyer.rfq.wizard.params.deadlineHint')} error={errors.deadline}>
            <DatePicker
              mode='datetime'
              value={params.deadline ? new Date(params.deadline) : undefined}
              onChange={(value) => onChange({ deadline: value ? value.toISOString() : null })}
              disabledDays={{ before: new Date() }}
            />
          </Field>
          <Field label={t('buyer.rfq.wizard.params.currency')} hint={t('buyer.rfq.wizard.params.currencyHint')}>
            <Select value={params.currency} onValueChange={(currency) => onChange({ currency })}>
              <SelectTrigger className='w-full'>
                <SelectValue />
              </SelectTrigger>
              <SelectContent>
                <SelectItem value='PLN'>PLN</SelectItem>
              </SelectContent>
            </Select>
          </Field>
        </div>
        <div className='flex flex-col gap-2'>
          <span id='rfq-scope-label' className='type-body-strong text-foreground'>
            {t('buyer.rfq.wizard.params.scope')}
          </span>
          <RadioCardGroup aria-labelledby='rfq-scope-label' value={params.scope} onValueChange={(scope) => onChange({ scope: scope as BuyerRfqScope })} className='sm:grid-cols-3'>
            {(['CATEGORIES', 'INVITED', 'PUBLIC'] as const).map((scope) => (
              <RadioCard
                key={scope}
                value={scope}
                icon={SCOPE_ICON[scope]}
                title={t(`buyer.rfq.wizard.params.scopes.${scope}.title`)}
                description={t(`buyer.rfq.wizard.params.scopes.${scope}.description`)}
              />
            ))}
          </RadioCardGroup>
        </div>
      </Section>
      <Section title={t('buyer.rfq.wizard.rules.title')} contentClassName='flex flex-col gap-4'>
        {SWITCHES.map((key) => (
          <SwitchField
            key={key}
            checked={params[key]}
            onCheckedChange={(checked) => onChange({ [key]: checked })}
            label={t(`buyer.rfq.wizard.rules.${key}.label`)}
            description={t(`buyer.rfq.wizard.rules.${key}.description`)}
          />
        ))}
      </Section>
    </>
  );
}

const HOW_ICONS = [Settings, ListOrdered, Users, Send] as const;

/** "Jak to działa" side card of step 1. */
export function HowItWorks() {
  const { t } = useTranslation();
  return (
    <Section title={t('buyer.rfq.wizard.how.title')} contentClassName='flex flex-col gap-4'>
      <ol className='flex flex-col divide-y divide-border'>
        {HOW_ICONS.map((Icon, i) => (
          <li key={i} className='flex items-center gap-3 py-3 first:pt-0 last:pb-0'>
            <span className='flex size-8 shrink-0 items-center justify-center rounded-md bg-muted text-muted-foreground'>
              <Icon aria-hidden className='size-4' />
            </span>
            <span className='flex min-w-0 flex-col'>
              <span className='type-body-strong text-foreground'>{t(`buyer.rfq.wizard.how.steps.${i + 1}.title`)}</span>
              <span className='type-caption text-muted-foreground'>{t(`buyer.rfq.wizard.how.steps.${i + 1}.text`)}</span>
            </span>
          </li>
        ))}
      </ol>
      <InfoNote icon={EyeOff}>{t('buyer.rfq.wizard.how.note')}</InfoNote>
    </Section>
  );
}

// ------------------------------------------------------------------------------------------ step 2

/** SCR-115 Nowe zapytanie — pozycje. 84: .01 → DLG-110, .02 → DLG-111, .03 → DLG-112, .04 Usuń wiersz. E: no lines. */
export function LinesStep({
  draft,
  onAddCatalog,
  onAddDescriptive,
  onImport,
  onEdit,
  onRemove,
}: {
  draft: WizardDraft;
  onAddCatalog: () => void;
  onAddDescriptive: () => void;
  onImport: () => void;
  onEdit: (line: BuyerRfqLine) => void;
  onRemove: (line: BuyerRfqLine) => void;
}) {
  const { t } = useTranslation();
  const location = useDefaultDeliveryLocation();
  const descriptive = draft.lines.filter((l) => l.source === 'DESCRIPTIVE');

  const columns = React.useMemo<DataTableColumn<BuyerRfqLine>[]>(
    () => [
      {
        id: 'product',
        header: t('buyer.rfq.lines.table.product'),
        meta: { label: t('buyer.rfq.lines.table.product'), mobile: 'title' },
        cell: ({ row }) => (
          <div className='flex min-w-0 flex-col'>
            <span className='type-body truncate text-foreground'>{row.original.name}</span>
            <span className='type-caption truncate text-muted-foreground'>
              {row.original.source === 'CATALOG' ? t('buyer.rfq.lines.gtin', { gtin: row.original.gtin ?? EMPTY_VALUE }) : `${topCategory(row.original.category)} · ${row.original.unit}`}
            </span>
          </div>
        ),
      },
      {
        id: 'source',
        header: t('buyer.rfq.lines.table.source'),
        meta: { label: t('buyer.rfq.lines.table.source'), width: '130px', mobile: 'trailing' },
        cell: ({ row }) =>
          row.original.source === 'CATALOG' ? (
            <StatusChip tone='info' icon={Box} label={t('buyer.rfq.lines.source.CATALOG')} />
          ) : (
            <StatusChip tone='warning' icon={FileText} label={t('buyer.rfq.lines.source.DESCRIPTIVE')} />
          ),
      },
      {
        id: 'quantity',
        header: t('buyer.rfq.lines.table.quantity'),
        meta: { label: t('buyer.rfq.lines.table.quantity'), width: '120px' },
        cell: ({ row }) => formatQuantity(row.original.quantity, row.original.unit),
      },
      {
        id: 'target',
        header: t('buyer.rfq.lines.table.target'),
        meta: { label: t('buyer.rfq.lines.table.target'), width: '140px', type: 'number' },
        cell: ({ row }) =>
          row.original.targetPrice ? (
            <span className='type-body-strong tabular-nums'>{formatMoney(row.original.targetPrice)}</span>
          ) : (
            <span className='text-status-warning-fg'>{t('buyer.rfq.lines.noTarget')}</span>
          ),
      },
      {
        id: 'market',
        header: t('buyer.rfq.lines.table.market'),
        meta: { label: t('buyer.rfq.lines.table.market'), width: '240px' },
        cell: ({ row }) => {
          const market = row.original.market;
          if (!market || !market.offers || !market.best) return t('buyer.rfq.lines.noMarket');
          return t('buyer.rfq.lines.market', { count: market.offers, price: formatMoney(market.best) });
        },
      },
      {
        id: 'actions',
        header: '',
        meta: { type: 'actions', width: '56px', mobile: 'hidden' },
        cell: ({ row }) => (
          <ActionsCell
            label={t('buyer.rfq.common.more')}
            actions={[
              { label: t('buyer.rfq.lines.edit'), onSelect: () => onEdit(row.original) },
              { label: t('buyer.rfq.lines.remove'), destructive: true, separated: true, onSelect: () => onRemove(row.original) },
            ]}
          />
        ),
      },
    ],
     
    [t, onEdit, onRemove],
  );

  const addButtons = (
    <>
      <Button variant='ghost' onClick={onImport}>
        <Upload aria-hidden />
        {t('buyer.rfq.lines.import')}
      </Button>
      <Button variant='outline' onClick={onAddDescriptive}>
        <FileText aria-hidden />
        {t('buyer.rfq.lines.addDescriptive')}
      </Button>
      <Button onClick={onAddCatalog}>
        <Plus aria-hidden />
        {t('buyer.rfq.lines.addCatalog')}
      </Button>
    </>
  );

  if (!draft.lines.length) {
    return (
      <Section>
        <EmptyState title={t('buyer.rfq.lines.empty')} description={t('buyer.rfq.lines.emptyText')} actions={<div className='flex flex-wrap justify-center gap-2'>{addButtons}</div>} />
      </Section>
    );
  }

  return (
    <>
      <Section
        title={t('buyer.rfq.lines.title', { count: draft.lines.length })}
        description={t('buyer.rfq.lines.delivery', {
          name: location?.name ?? EMPTY_VALUE,
          address: locationLabel(location),
          date: draft.deliveryBy ? formatDate(draft.deliveryBy) : EMPTY_VALUE,
        })}
        actions={<div className='hidden flex-wrap items-center justify-end gap-2 md:flex'>{addButtons}</div>}
      >
        <div className='mb-3 flex flex-wrap gap-2 md:hidden'>{addButtons}</div>
        <DataTable label={t('buyer.rfq.lines.table.label')} columns={columns} data={draft.lines} getRowId={(l) => l.id} />
      </Section>
      {descriptive.length ? (
        <Notice align='center'
          tone='info'
          title={t('buyer.rfq.lines.descriptiveTitle')}
          description={t('buyer.rfq.lines.descriptiveText', { names: descriptive.map((l) => l.name).join(', ') })}
          className='items-start'
        />
      ) : null}
    </>
  );
}

// ------------------------------------------------------------------------------------------ step 3

interface SellerRow extends RfqSellerCandidate {
  covers: string[];
  state: 'INVITED' | 'CATEGORY' | 'OUT' | 'BELOW';
}

const lineCategories = (lines: ReadonlyArray<BuyerRfqLine>) => new Set(lines.flatMap((l) => l.category.split('›').map((part) => part.trim())));

export function sellerRows(draft: WizardDraft, sellers: ReadonlyArray<RfqSellerCandidate>): SellerRow[] {
  const categories = lineCategories(draft.lines);
  return sellers.map((seller) => {
    const covers = draft.lines.filter((l) => (l.masterProductId ? seller.productIds.includes(l.masterProductId) : seller.quotesDescriptive)).map((l) => shortLineName(l.name));
    const inCategory = seller.categories.some((c) => categories.has(c));
    const state: SellerRow['state'] =
      seller.reliability < MIN_SELLER_RELIABILITY
        ? 'BELOW'
        : draft.invitedSellerIds.includes(seller.id)
          ? 'INVITED'
          : draft.params.scope !== 'INVITED' && (inCategory || draft.params.scope === 'PUBLIC')
            ? 'CATEGORY'
            : 'OUT';
    return { ...seller, covers: [...new Set(covers)], state };
  });
}


/** SCR-116 Nowe zapytanie — sprzedawcy. 84: .01 Zaproś sprzedawcę, .02 Usuń zaproszenie. S: "tylko zaproszeni" without invitations. */
export function SellersStep({
  draft,
  sellers,
  loading,
  error,
  onRetry,
  onToggle,
}: {
  draft: WizardDraft;
  sellers: RfqSellerCandidate[];
  loading: boolean;
  error: boolean;
  onRetry: () => void;
  onToggle: (sellerId: string) => void;
}) {
  const { t } = useTranslation();
  const [search, setSearch] = React.useState('');
  const [categories, setCategories] = React.useState<string[]>([]);
  const [reliable, setReliable] = React.useState<string[]>([]);
  const [view, setView] = React.useState<'all' | 'invited'>('all');

  const all = React.useMemo(() => sellerRows(draft, sellers), [draft, sellers]);
  const rows = React.useMemo(() => {
    const q = search.trim().toLowerCase();
    return all.filter(
      (s) =>
        (!q || `${s.name} ${s.nip ?? ''} ${s.city}`.toLowerCase().includes(q)) &&
        (!categories.length || s.categories.some((c) => categories.includes(c))) &&
        (!reliable.length || s.reliability >= MIN_SELLER_RELIABILITY) &&
        (view === 'all' || s.state === 'INVITED'),
    );
  }, [all, search, categories, reliable, view]);

  const reachable = all.filter((s) => s.state === 'INVITED' || s.state === 'CATEGORY');
  const perLine = draft.lines.map((l) => reachable.filter((s) => s.covers.includes(shortLineName(l.name))).length);
  const covered = perLine.filter((n) => n > 0).length;
  const invited = all.filter((s) => s.state === 'INVITED');
  const invitable = all.filter((s) => s.state !== 'INVITED' && s.state !== 'BELOW');
  const reach = rfqReach(draft.params.scope, draft.lines, draft.invitedSellerIds);

  const columns = React.useMemo<DataTableColumn<SellerRow>[]>(
    () => [
      {
        id: 'company',
        header: t('buyer.rfq.sellers.table.company'),
        meta: { label: t('buyer.rfq.sellers.table.company'), mobile: 'title' },
        cell: ({ row }) => (
          <div className={cn('flex min-w-0 flex-col', row.original.state === 'BELOW' && 'opacity-60')}>
            <span className='type-body truncate text-foreground'>{row.original.name}</span>
            <span className='type-caption truncate text-muted-foreground'>
              {[row.original.city, row.original.nip ? t('buyer.rfq.sellers.nip', { nip: formatNip(row.original.nip) }) : null].filter(Boolean).join(' · ')}
            </span>
          </div>
        ),
      },
      {
        id: 'reliability',
        header: t('buyer.rfq.sellers.table.reliability'),
        meta: { label: t('buyer.rfq.sellers.table.reliability'), width: '170px' },
        cell: ({ row }) => {
          const score = row.original.reliability;
          return (
            <TierBadge
              scale='seller'
              level={score >= 80 ? 'Good' : score >= MIN_SELLER_RELIABILITY ? 'Mid' : 'Bad'}
              value={String(score)}
              label={t('buyer.rfq.sellers.reliabilityBadge', { score })}
              className={cn(row.original.state === 'BELOW' && 'opacity-60 grayscale')}
            />
          );
        },
      },
      {
        id: 'categories',
        header: t('buyer.rfq.sellers.table.categories'),
        meta: { label: t('buyer.rfq.sellers.table.categories'), width: '170px' },
        cell: ({ row }) => <span className={cn(row.original.state === 'BELOW' && 'opacity-60')}>{row.original.categories.join(', ')}</span>,
      },
      {
        id: 'covers',
        header: t('buyer.rfq.sellers.table.covers'),
        meta: { label: t('buyer.rfq.sellers.table.covers'), width: '230px' },
        cell: ({ row }) => <span className={cn(row.original.state === 'BELOW' && 'opacity-60')}>{row.original.covers.join(', ') || EMPTY_VALUE}</span>,
      },
      {
        id: 'status',
        header: t('buyer.rfq.sellers.table.status'),
        meta: { label: t('buyer.rfq.sellers.table.status'), width: '170px', type: 'status', mobile: 'trailing' },
        cell: ({ row }) => (
          <StatusChip
            machine='rfqSeller'
            status={row.original.state}
            label={t(`status.rfqSeller.${row.original.state}`, { min: MIN_SELLER_RELIABILITY })}
          />
        ),
      },
      {
        id: 'actions',
        header: '',
        meta: { type: 'actions', width: '56px', mobile: 'hidden' },
        cell: ({ row }) => (
          <ActionsCell
            label={t('buyer.rfq.common.more')}
            actions={[
              row.original.state === 'INVITED'
                ? { label: t('buyer.rfq.sellers.uninvite'), icon: Ban, onSelect: () => onToggle(row.original.id) }
                : { label: t('buyer.rfq.sellers.invite'), icon: UserPlus, disabled: row.original.state === 'BELOW', onSelect: () => onToggle(row.original.id) },
            ]}
          />
        ),
      },
    ],
     
    [t, onToggle],
  );

  return (
    <>
      <KpiGrid columns={3} label={t('buyer.rfq.sellers.kpi.label')}>
        <KpiCard
          label={t(`buyer.rfq.sellers.kpi.reach.${draft.params.scope}`)}
          icon={Users}
          loading={loading}
          value={reach}
          delta={{ value: '', direction: 'up' }}
          comparison={t('buyer.rfq.sellers.kpi.reachHint')}
        />
        <KpiCard
          label={t('buyer.rfq.sellers.kpi.invited')}
          icon={Mail}
          loading={loading}
          value={invited.length}
          delta={{ value: '', direction: 'up' }}
          comparison={invited.map((s) => s.name.split(' ')[0]).join(', ') || t('buyer.rfq.sellers.kpi.invitedNone')}
        />
        <KpiCard
          label={t('buyer.rfq.sellers.kpi.coverage')}
          icon={ClipboardList}
          loading={loading}
          value={t('buyer.rfq.common.of', { count: covered, total: draft.lines.length })}
          delta={{ value: '', direction: covered === draft.lines.length ? 'up' : 'down' }}
          comparison={t('buyer.rfq.sellers.kpi.coverageHint', { count: perLine.length ? Math.min(...perLine) : 0 })}
        />
      </KpiGrid>
      <Section
        title={t('buyer.rfq.sellers.title')}
        actions={
          <DropdownMenu>
            <DropdownMenuTrigger asChild>
              <Button variant='outline' disabled={!invitable.length}>
                <UserPlus aria-hidden />
                {t('buyer.rfq.sellers.invite')}
              </Button>
            </DropdownMenuTrigger>
            <DropdownMenuContent align='end' className='min-w-56'>
              {invitable.map((seller) => (
                <DropdownMenuItem key={seller.id} onSelect={() => onToggle(seller.id)}>
                  {seller.name}
                </DropdownMenuItem>
              ))}
            </DropdownMenuContent>
          </DropdownMenu>
        }
        contentClassName='flex flex-col gap-4'
      >
        <FilterBar
          search={{ value: search, onChange: setSearch, placeholder: t('buyer.rfq.sellers.search') }}
          filters={
            <>
              <FacetFilter
                label={t('buyer.rfq.sellers.filters.category')}
                options={[...new Set(sellers.flatMap((s) => s.categories))].sort().map((c) => ({ value: c, label: c }))}
                selected={categories}
                onChange={setCategories}
              />
              <FacetFilter
                label={t('buyer.rfq.sellers.filters.reliability', { min: MIN_SELLER_RELIABILITY })}
                options={[{ value: 'min', label: t('buyer.rfq.sellers.filters.reliabilityOnly', { min: MIN_SELLER_RELIABILITY }) }]}
                selected={reliable}
                onChange={setReliable}
              />
            </>
          }
          trailing={
            <ChoiceMenu
              value={view}
              onChange={(v) => setView(v as 'all' | 'invited')}
              options={[
                { value: 'all', label: t('buyer.rfq.sellers.filters.viewAll') },
                { value: 'invited', label: t('buyer.rfq.sellers.filters.viewInvited') },
              ]}
              trigger={
                <Button variant='ghost' size='sm' className='text-sm'>
                  <ListFilter aria-hidden />
                  {t('buyer.rfq.sellers.filters.view', { value: t(view === 'all' ? 'buyer.rfq.sellers.filters.viewAll' : 'buyer.rfq.sellers.filters.viewInvited') })}
                  <ChevronDown aria-hidden className='text-muted-foreground' />
                </Button>
              }
            />
          }
        />
        <DataTable
          label={t('buyer.rfq.sellers.table.label')}
          columns={columns}
          data={rows}
          getRowId={(s) => s.id}
          loading={loading}
          error={error ? { onRetry } : null}
          empty={<EmptyState size='inline' title={t('buyer.rfq.sellers.empty')} />}
        />
        <InfoNote icon={Info}>{t('buyer.rfq.sellers.note', { min: MIN_SELLER_RELIABILITY })}</InfoNote>
      </Section>
    </>
  );
}

// ------------------------------------------------------------------------------------------ step 4

/** Warnings shown before publication (82 SCR-117: line without a target price, descriptive lines). */
export function summaryWarnings(
  draft: WizardDraft,
  t: (key: string, options?: Record<string, unknown>) => string,
  location?: DeliveryLocation,
): string[] {
  return [
    ...draft.lines.filter((l) => l.source === 'DESCRIPTIVE').map((l) => t('buyer.rfq.summary.warnings.descriptive', { name: l.name })),
    ...draft.lines.filter((l) => !l.targetPrice).map((l) => t('buyer.rfq.summary.warnings.noTarget', { name: l.name })),
    ...(!location || location.hasGeo ? [] : [t('buyer.rfq.summary.warnings.noGeo')]),
  ];
}

/** SCR-117 Nowe zapytanie — podsumowanie (main column). X: 403 COMPANY_NOT_VERIFIED (banner above). */
export function SummaryStep({ draft }: { draft: WizardDraft }) {
  const { t } = useTranslation();
  const warnings = summaryWarnings(draft, t, useDefaultDeliveryLocation());
  const columns = React.useMemo<DataTableColumn<BuyerRfqLine>[]>(
    () => [
      {
        id: 'product',
        header: t('buyer.rfq.lines.table.product'),
        meta: { label: t('buyer.rfq.lines.table.product'), mobile: 'title' },
        cell: ({ row }) => <span className='block max-w-[220px] truncate'>{row.original.name}</span>,
      },
      {
        id: 'quantity',
        header: t('buyer.rfq.lines.table.quantity'),
        meta: { label: t('buyer.rfq.lines.table.quantity'), width: '120px' },
        cell: ({ row }) => formatQuantity(row.original.quantity, row.original.unit),
      },
      {
        id: 'target',
        header: t('buyer.rfq.lines.table.target'),
        meta: { label: t('buyer.rfq.lines.table.target'), width: '130px', type: 'number' },
        cell: ({ row }) => (row.original.targetPrice ? formatMoney(row.original.targetPrice) : EMPTY_VALUE),
      },
      {
        id: 'value',
        header: t('buyer.rfq.summary.targetValue'),
        meta: { label: t('buyer.rfq.summary.targetValue'), width: '150px', type: 'number', mobile: 'trailing' },
        cell: ({ row }) =>
          row.original.targetPrice ? <span className='type-body-strong tabular-nums'>{formatMoney(targetTotal([row.original]))}</span> : EMPTY_VALUE,
      },
    ],
    [t],
  );
  return (
    <>
      <Section title={t('buyer.rfq.lines.title', { count: draft.lines.length })} contentClassName='flex flex-col gap-4'>
        <DataTable label={t('buyer.rfq.lines.table.label')} columns={columns} data={draft.lines} getRowId={(l) => l.id} density='compact' />
        <div className='flex items-baseline justify-between gap-4'>
          <span className='type-body text-muted-foreground'>{t('buyer.rfq.summary.total')}</span>
          <span className='type-heading-3 tabular-nums text-foreground'>{t('buyer.rfq.summary.totalValue', { amount: formatMoney(targetTotal(draft.lines)) })}</span>
        </div>
      </Section>
      {warnings.length ? (
        <Notice align='center' tone='warning' title={t('buyer.rfq.summary.warningsTitle', { count: warnings.length })} description={warnings.join(' ')} className='items-start' />
      ) : null}
    </>
  );
}

/** "Parametry" side card of step 4. */
export function SummaryAside({ draft }: { draft: WizardDraft }) {
  const { t } = useTranslation();
  const { params } = draft;
  const location = useDefaultDeliveryLocation();
  const yesNo = (value: boolean) => t(value ? 'buyer.rfq.common.yes' : 'buyer.rfq.common.no');
  const reach = rfqReach(params.scope, draft.lines, draft.invitedSellerIds);
  return (
    <>
      <Section title={t('buyer.rfq.summary.params.title')} contentClassName='flex flex-col gap-2'>
        <KeyValueList
          items={[
            { label: t('buyer.rfq.summary.params.number'), value: draft.number ?? EMPTY_VALUE, mono: true },
            { label: t('buyer.rfq.summary.params.deadline'), value: params.deadline ? `${formatWeekdayDate(params.deadline)}, ${formatTime(params.deadline)}` : EMPTY_VALUE },
            { label: t('buyer.rfq.summary.params.currency'), value: t('buyer.rfq.summary.params.currencyValue', { currency: params.currency }) },
            {
              label: t('buyer.rfq.summary.params.scope'),
              value:
                params.scope !== 'INVITED' && draft.invitedSellerIds.length
                  ? t('buyer.rfq.summary.params.scopeWithInvited', { scope: t(`buyer.rfq.wizard.params.scopes.${params.scope}.title`), count: draft.invitedSellerIds.length })
                  : t(`buyer.rfq.wizard.params.scopes.${params.scope}.title`),
            },
          ]}
        />
        <div className='border-t border-border pt-2'>
          <KeyValueList
            items={[
              { label: t('buyer.rfq.summary.params.target'), value: t(params.targetPriceVisible ? 'buyer.rfq.summary.params.visible' : 'buyer.rfq.summary.params.hidden') },
              { label: t('buyer.rfq.summary.params.partial'), value: yesNo(params.partialQuantities) },
              { label: t('buyer.rfq.summary.params.substitutes'), value: params.substitutesAllowed ? t('buyer.rfq.summary.params.substitutesYes') : yesNo(false) },
              { label: t('buyer.rfq.summary.params.award'), value: t(params.awardPerLine ? 'buyer.rfq.summary.params.perLine' : 'buyer.rfq.summary.params.whole') },
              ...(params.earlyAward ? [{ label: t('buyer.rfq.summary.params.early'), value: yesNo(true) }] : []),
              { label: t('buyer.rfq.summary.params.address'), value: locationLabel(location) },
            ]}
          />
        </div>
      </Section>
      <InfoNote icon={Bell}>{t('buyer.rfq.summary.notify', { count: reach })}</InfoNote>
    </>
  );
}
