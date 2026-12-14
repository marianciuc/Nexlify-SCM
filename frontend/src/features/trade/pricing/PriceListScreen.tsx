import { useNavigate } from '@tanstack/react-router';
import { Archive, Check } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { isApiError } from '@/api/http';
import {
  useArchivePriceList,
  usePriceListQuery,
  useSavePriceList,
  type PriceListView,
} from '@/api/trade';
import { Notice } from '@/components/feedback/Notice';
import { DatePicker } from '@/components/forms/DatePicker';
import { Field } from '@/components/forms/FormField';
import { Section } from '@/components/layout/Section';
import { BackLink } from '@/components/navigation/BackLink';
import { useCrumbLabel } from '@/components/navigation/crumb-label';
import { ConfirmDialog } from '@/components/overlays/ConfirmDialog';
import { toast } from '@/components/overlays/toast';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { fromIsoDay, toIsoDay } from '@/lib/format';
import { DetailPage } from '@/patterns/DetailPage';

import { useTradeError } from '../trade-errors';
import { TRADE_PATHS, useTradeAccess } from '../TradeAccess';

import { toPriceItems, toTierRows, validateTiers, type TierRow } from './price-model';
import { TierEditor } from './TierEditor';

/** `new` in the URL = a price list that does not exist yet. */
export const NEW_PRICE_LIST = 'new';

/** SCR-T05 Cennik: name, validity, and the tiers of each product (`minQty`, 4-decimal net price). */
export function PriceListScreen({ priceListId }: { priceListId: string }) {
  const { t } = useTranslation();
  const isNew = priceListId === NEW_PRICE_LIST;
  const query = usePriceListQuery(isNew ? undefined : priceListId);
  const back = (
    <BackLink to={TRADE_PATHS.priceLists} variant='link'>
      {t('trade.pricing.back')}
    </BackLink>
  );

  if (!isNew && !query.data) {
    return (
      <DetailPage
        header={{ eyebrow: back, title: t('trade.pricing.card.title') }}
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
  return <PriceListForm key={priceListId} list={query.data ?? null} back={back} />;
}

function PriceListForm({ list, back }: { list: PriceListView | null; back: React.ReactNode }) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const { canManageSales } = useTradeAccess();
  const save = useSavePriceList();
  const archive = useArchivePriceList();
  const toError = useTradeError();
  useCrumbLabel(list ? list.name : t('trade.pricing.card.titleNew'));
  const [name, setName] = React.useState(list?.name ?? '');
  const [validFrom, setValidFrom] = React.useState(list?.validFrom ?? '');
  const [validTo, setValidTo] = React.useState(list?.validTo ?? '');
  const [rows, setRows] = React.useState<TierRow[]>(() => toTierRows(list?.items ?? []));
  const [submitted, setSubmitted] = React.useState(false);
  const [archiving, setArchiving] = React.useState(false);

  const tierErrors = validateTiers(rows);
  const periodError = validFrom && validTo && validTo < validFrom;
  const nameError = name.trim() === '' ? t('trade.pricing.card.required') : undefined;
  const invalid = Boolean(nameError) || Boolean(periodError) || Object.keys(tierErrors).length > 0;

  const submit = (event: React.FormEvent) => {
    event.preventDefault();
    setSubmitted(true);
    if (invalid) return;
    save.mutate(
      {
        id: list?.id,
        name: name.trim(),
        validFrom: validFrom || null,
        validTo: validTo || null,
        items: toPriceItems(rows),
      },
      {
        onSuccess: saved => {
          toast.success(t('trade.pricing.card.saved', { name: saved.name }));
          if (!list) void navigate({ to: TRADE_PATHS.priceList(saved.id), replace: true });
        },
      }
    );
  };

  const nameTaken = isApiError(save.error) && save.error.code === 'PRICE_LIST_NAME_EXISTS';
  const banner = save.error && !nameTaken ? toError(save.error) : null;
  const archiveError = archive.error ? toError(archive.error) : null;
  const archived = list ? !list.active : false;

  return (
    <>
      <DetailPage
        header={{
          eyebrow: back,
          title: list ? list.name : t('trade.pricing.card.titleNew'),
          status: list ? (
            <StatusChip
              tone={list.active ? 'success' : 'neutral'}
              label={t(`trade.pricing.status.${list.active ? 'ACTIVE' : 'ARCHIVED'}`)}
              size='md'
            />
          ) : undefined,
          subtitle: t('trade.pricing.card.subtitle'),
          actions: canManageSales ? (
            <>
              {list && list.active ? (
                <Button
                  type='button'
                  variant='outline'
                  onClick={() => {
                    archive.reset();
                    setArchiving(true);
                  }}
                >
                  <Archive aria-hidden />
                  {t('trade.pricing.card.archive')}
                </Button>
              ) : null}
              {/* an archived list is not edited: its fields are disabled, so there is nothing to save */}
              {!archived ? (
                <Button type='submit' form='price-list-form' loading={save.isPending}>
                  <Check aria-hidden />
                  {t('trade.pricing.card.save')}
                </Button>
              ) : null}
            </>
          ) : undefined,
        }}
        above={
          <>
            {!canManageSales ? (
              <Notice tone='info' layout='banner' title={t('trade.pricing.card.readOnly.title')}>
                {t('trade.pricing.card.readOnly.text')}
              </Notice>
            ) : null}
            {banner ? (
              <Notice tone='danger' layout='banner' title={banner.title} role='alert'>
                {banner.description}
              </Notice>
            ) : null}
          </>
        }
      >
        <form id='price-list-form' onSubmit={submit} noValidate className='flex min-w-0 flex-col gap-5'>
          <Section title={t('trade.pricing.card.header')}>
            <div className='grid gap-4 sm:grid-cols-3'>
              <Field
                label={t('trade.pricing.card.name')}
                required
                className='sm:col-span-3'
                error={
                  nameTaken ? t('trade.pricing.card.nameTaken') : submitted ? nameError : undefined
                }
              >
                <Input
                  value={name}
                  onChange={e => setName(e.target.value)}
                  maxLength={160}
                  disabled={!canManageSales || archived}
                />
              </Field>
              <Field label={t('trade.pricing.card.validFrom')} hint={t('trade.pricing.card.periodHint')}>
                <DatePicker
                  mode='single'
                  value={validFrom ? fromIsoDay(validFrom) : undefined}
                  onChange={date => setValidFrom(date ? toIsoDay(date) : '')}
                  disabled={!canManageSales || archived}
                  placeholder={t('trade.pricing.card.openDate')}
                />
              </Field>
              <Field
                label={t('trade.pricing.card.validTo')}
                error={submitted && periodError ? t('trade.pricing.editor.errors.validTo') : undefined}
              >
                <DatePicker
                  mode='single'
                  value={validTo ? fromIsoDay(validTo) : undefined}
                  onChange={date => setValidTo(date ? toIsoDay(date) : '')}
                  disabled={!canManageSales || archived}
                  placeholder={t('trade.pricing.card.openDate')}
                />
              </Field>
            </div>
          </Section>
          <Section title={t('trade.pricing.card.tiers')} description={t('trade.pricing.card.tiersHint')}>
            <TierEditor
              rows={rows}
              onChange={setRows}
              errors={submitted ? tierErrors : {}}
              disabled={!canManageSales || archived}
            />
          </Section>
        </form>
      </DetailPage>
      <ConfirmDialog
        open={archiving}
        onOpenChange={next => !next && setArchiving(false)}
        type='destructive'
        title={t('trade.pricing.archive.title', { name: list?.name ?? '' })}
        description={t('trade.pricing.archive.description')}
        confirmLabel={t('trade.pricing.archive.confirm')}
        onConfirm={async () => {
          if (!list) return;
          await archive.mutateAsync(list.id);
          toast.success(t('trade.pricing.archive.done', { name: list.name }));
          setArchiving(false);
          void navigate({ to: TRADE_PATHS.priceLists });
        }}
      >
        {archiveError ? (
          <p role='alert' className='type-caption text-destructive'>
            {`${archiveError.title}. ${archiveError.description}`}
          </p>
        ) : null}
      </ConfirmDialog>
    </>
  );
}
