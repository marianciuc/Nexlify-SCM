import { createColumnHelper } from '@tanstack/react-table';
import { ArrowRight, CircleAlert, Merge, Store } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useMergeProductsMutation } from '@/api/platform/catalog-admin-queries';
import type { DuplicateCard, DuplicatePair, MergeAttributeKey, MergeProductsInput, MergeSide } from '@/api/platform/catalog-admin-types';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { DataTable } from '@/components/data/DataTable';
import { TextCell } from '@/components/data/DataTableCells';
import { IconList, IconListItem } from '@/components/data/IconList';
import { KeyValueList } from '@/components/layout/KeyValueList';
import { Section } from '@/components/layout/Section';
import { FormDialog } from '@/components/overlays/FormDialog';
import { toast } from '@/components/overlays/toast';
import { StatusChip } from '@/components/status/StatusChip';
import { Alert, AlertDescription, AlertTitle } from '@/components/ui/alert';
import { ToggleGroup, ToggleGroupItem } from '@/components/ui/toggle-group';
import { EMPTY_VALUE, formatMoney, formatNumber } from '@/lib/format';


import { catalogError } from './common';

export type MergeChoices = MergeProductsInput['choices'];

interface CompareRow {
  key: MergeAttributeKey;
  a: string;
  b: string;
  /** `equal` = "= zgodne", `union` = "A + B" (photos), `unit` = same value, different unit, `choice` = pick A/B. */
  kind: 'equal' | 'union' | 'unit' | 'choice';
}

/** Attribute rows of the comparison (Nazwa, GTIN, Marka, Pojemność, Kategoria, Zdjęcia). */
export function compareRows(pair: DuplicatePair): CompareRow[] {
  const { a, b } = pair;
  const text = (key: MergeAttributeKey, va: string, vb: string): CompareRow => ({
    key,
    a: va,
    b: vb,
    kind: va.trim().toLowerCase() === vb.trim().toLowerCase() ? 'equal' : 'choice',
  });
  const rows: CompareRow[] = [text('name', a.name, b.name), text('gtin', a.gtin, b.gtin), text('brand', a.brand, b.brand)];
  if (a.capacity || b.capacity) {
    const sameValue = a.capacityMl !== null && a.capacityMl === b.capacityMl;
    rows.push({
      key: 'capacity',
      a: a.capacity ?? EMPTY_VALUE,
      b: b.capacity ?? EMPTY_VALUE,
      kind: a.capacity === b.capacity ? 'equal' : sameValue ? 'unit' : 'choice',
    });
  }
  rows.push(text('category', a.categoryName, b.categoryName));
  rows.push({ key: 'photos', a: formatNumber(a.photos), b: formatNumber(b.photos), kind: 'union' });
  return rows;
}

const column = createColumnHelper<CompareRow>();

/** SCR-704 attribute comparison: A (wzorzec) vs B and the chosen value per attribute. */
export function MergeComparisonTable({
  pair,
  choices,
  onChoose,
  disabled,
}: {
  pair: DuplicatePair;
  choices: MergeChoices;
  onChoose: (key: MergeAttributeKey, side: MergeSide) => void;
  disabled?: boolean;
}) {
  const { t } = useTranslation();
  const rows = React.useMemo(() => compareRows(pair), [pair]);
  const columns: DataTableColumn<CompareRow>[] = React.useMemo(
    () => [
      column.accessor('key', {
        header: t('admin.catalogAdmin.merge.columns.attribute'),
        cell: (info) => <TextCell>{t(`admin.catalogAdmin.merge.attributes.${info.getValue()}`)}</TextCell>,
        enableSorting: false,
        meta: { width: '180px', mobile: 'title' },
      }),
      column.accessor('a', {
        header: t('admin.catalogAdmin.merge.columns.a'),
        cell: (info) => <TextCell className='whitespace-normal'>{info.getValue()}</TextCell>,
        enableSorting: false,
      }),
      column.accessor('b', {
        header: t('admin.catalogAdmin.merge.columns.b'),
        cell: (info) => <TextCell className='whitespace-normal'>{info.getValue()}</TextCell>,
        enableSorting: false,
      }),
      column.display({
        id: 'choice',
        header: t('admin.catalogAdmin.merge.columns.choice'),
        cell: (info) => {
          const row = info.row.original;
          if (row.kind === 'equal') return <TextCell>{t('admin.catalogAdmin.merge.equal')}</TextCell>;
          if (row.kind === 'union') return <TextCell>{t('admin.catalogAdmin.merge.union')}</TextCell>;
          const value = choices[row.key] ?? 'A';
          return (
            <ToggleGroup
              type='single'
              variant='outline'
              size='sm'
              value={value}
              disabled={disabled}
              data-row-interactive=''
              aria-label={t('admin.catalogAdmin.merge.choiceLabel', { attribute: t(`admin.catalogAdmin.merge.attributes.${row.key}`) })}
              onValueChange={(next) => next && onChoose(row.key, next as MergeSide)}
            >
              {(['A', 'B'] as const).map((side) => (
                <ToggleGroupItem key={side} value={side} className='px-2.5'>
                  {row.kind === 'unit' ? t('admin.catalogAdmin.merge.unitChoice', { side }) : side}
                </ToggleGroupItem>
              ))}
            </ToggleGroup>
          );
        },
        enableSorting: false,
        meta: { width: '200px', mobile: 'trailing', label: t('admin.catalogAdmin.merge.columns.choice') },
      }),
    ],
    [choices, disabled, onChoose, t]
  );

  return <DataTable label={t('admin.catalogAdmin.merge.tableLabel')} columns={columns} data={rows} getRowId={(r) => r.key} />;
}

function OffersSection({ title, card, moving }: { title: string; card: DuplicateCard; moving?: boolean }) {
  const { t } = useTranslation();
  return (
    <Section title={title}>
      {card.offers.length === 0 ? (
        <p className='type-body text-muted-foreground'>{t('admin.catalogAdmin.merge.noOffers')}</p>
      ) : (
        <IconList label={title}>
          {card.offers.map((offer) => (
            <IconListItem
              key={offer.id}
              icon={Store}
              title={offer.sellerName}
              description={t('admin.catalogAdmin.merge.offerMeta', { price: formatMoney(offer.price), moq: formatNumber(offer.moq) })}
              trailing={moving ? <StatusChip tone='info' icon={ArrowRight} label={t('admin.catalogAdmin.merge.moving')} /> : undefined}
            />
          ))}
        </IconList>
      )}
    </Section>
  );
}

/** Offer lists of both cards: A stays, B's offers move to A. */
export function MergeOffersSections({ pair }: { pair: DuplicatePair }) {
  const { t } = useTranslation();
  const pending = pair.status === 'PENDING';
  return (
    <div className='grid min-w-0 grid-cols-1 items-start gap-6 lg:grid-cols-2'>
      <OffersSection title={t('admin.catalogAdmin.merge.offersA', { count: pair.a.offers.length })} card={pair.a} />
      <OffersSection
        title={
          pending
            ? t('admin.catalogAdmin.merge.offersBMoving', { count: pair.b.offers.length })
            : t('admin.catalogAdmin.merge.offersB', { count: pair.b.offers.length })
        }
        card={pair.b}
        moving={pending}
      />
    </div>
  );
}

/** DLG-704 Potwierdź scalenie: what moves (offers, 301, price history, watchers); irreversible; 422 MERGE_CYCLE. */
export function MergeConfirmDialog({
  pair,
  choices,
  open,
  onOpenChange,
  onDone,
}: {
  pair: DuplicatePair;
  choices: MergeChoices;
  open: boolean;
  onOpenChange: (open: boolean) => void;
  onDone: () => void;
}) {
  const { t } = useTranslation();
  const merge = useMergeProductsMutation();

  React.useEffect(() => {
    if (open) merge.reset();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open]);

  const submit = async (event: React.FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    try {
      await merge.mutateAsync({ pairId: pair.id, choices });
      toast.success(t('admin.catalogAdmin.toasts.merged'), { description: `${pair.a.name} ← ${pair.b.name}` });
      onOpenChange(false);
      onDone();
    } catch {
      // shown in the dialog Alert
    }
  };

  const moved = pair.b.offers;
  const error = catalogError(t, merge.error);

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      title={t('admin.catalogAdmin.mergeDialog.title')}
      description={t('admin.catalogAdmin.mergeDialog.description', { a: pair.a.name, b: pair.b.name })}
      submitLabel={
        <>
          <Merge aria-hidden />
          {t('admin.catalogAdmin.mergeDialog.submit')}
        </>
      }
      destructive
      onSubmit={(e) => void submit(e)}
      submitting={merge.isPending}
      error={error}
    >
      <KeyValueList
        items={[
          {
            id: 'offers',
            label: t('admin.catalogAdmin.mergeDialog.offers'),
            value:
              moved.length > 0
                ? t('admin.catalogAdmin.mergeDialog.offersValue', { count: moved.length, sellers: moved.map((o) => o.sellerName).join(', ') })
                : formatNumber(0),
          },
          { id: 'url', label: t('admin.catalogAdmin.mergeDialog.url'), value: t('admin.catalogAdmin.mergeDialog.urlValue') },
          { id: 'prices', label: t('admin.catalogAdmin.mergeDialog.prices'), value: t('admin.catalogAdmin.mergeDialog.pricesValue') },
          {
            id: 'watchers',
            label: t('admin.catalogAdmin.mergeDialog.watchers'),
            value: t('admin.catalogAdmin.mergeDialog.watchersValue', { count: pair.b.watchers }),
          },
        ]}
      />
      {error ? null : (
        <Alert tone='danger' layout='inline'>
          <CircleAlert aria-hidden />
          <AlertTitle className='line-clamp-none'>{t('admin.catalogAdmin.mergeDialog.irreversibleTitle')}</AlertTitle>
          <AlertDescription>{t('admin.catalogAdmin.mergeDialog.irreversibleDescription')}</AlertDescription>
        </Alert>
      )}
    </FormDialog>
  );
}
