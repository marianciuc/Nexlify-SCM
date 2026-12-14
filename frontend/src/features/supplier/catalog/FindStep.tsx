import { CircleCheck, CircleDashed, Info, Package, ScanBarcode, Search } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import {
  isValidGtin,
  normalizeGtin,
  useCatalogSearchQuery,
  type CatalogMatch,
  type CatalogProduct,
} from '@/api/catalog';
import { fixturesEnabled } from '@/api/fixtures-mode';
import { EmptyState } from '@/components/feedback/EmptyState';
import { ErrorState } from '@/components/feedback/ErrorState';
import { LoadingState } from '@/components/feedback/LoadingState';
import { Notice } from '@/components/feedback/Notice';
import { Field } from '@/components/forms/FormField';
import { PageHeader } from '@/components/layout/PageHeader';
import { Section } from '@/components/layout/Section';
import { BackLink } from '@/components/navigation/BackLink';
import { useUrlDialog } from '@/components/overlays/useUrlDialog';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { formatNumber } from '@/lib/format';


import { ScannerDialog } from './ScannerDialog';

const score = (value: number) => formatNumber(value, { minimumFractionDigits: 2, maximumFractionDigits: 2 });

export function SimilarityChip({ match }: { match: CatalogMatch }) {
  const { t } = useTranslation();
  if (match.exact) return <StatusChip tone='success' icon={CircleCheck} label={t('supplier.sales.find.same')} />;
  if (match.similarity >= 0.9) return <StatusChip tone='info' icon={CircleCheck} label={t('supplier.sales.find.probable')} />;
  return <StatusChip tone='warning' icon={CircleDashed} label={t('supplier.sales.find.similar')} />;
}

/** SCR-206 Nowy produkt — wyszukaj. 84: .01 Szukaj, .02 Skanuj → DLG-207, .03 To mój produkt → SCR-207, .04 zgłoś nowy → SCR-208. */
export function FindStep({
  initialGtin,
  initialName,
  onMine,
  onNew,
}: {
  initialGtin: string;
  initialName: string;
  onMine: (product: CatalogProduct) => void;
  onNew: (query: { gtin: string; name: string; bestSimilarity: number }) => void;
}) {
  const { t } = useTranslation();
  const scanner = useUrlDialog('DLG-207');
  const [gtin, setGtin] = React.useState(initialGtin);
  const [name, setName] = React.useState(initialName);
  const [params, setParams] = React.useState<{ gtin: string; name: string } | null>(null);
  const [touched, setTouched] = React.useState(false);
  const search = useCatalogSearchQuery(params);

  const gtinValue = normalizeGtin(gtin);
  const gtinValid = gtinValue ? isValidGtin(gtinValue) : null;
  const run = (nextGtin = gtinValue, nextName = name.trim()) => {
    setTouched(true);
    if (!nextGtin && !nextName) return;
    setParams({ gtin: nextGtin, name: nextName });
  };

  const result = search.data;
  const matches = result ? [...(result.exact ? [result.exact] : []), ...result.similar] : [];
  const best = result?.similar[0]?.similarity ?? 0;

  return (
    <div className='flex min-w-0 flex-col gap-6'>
      <PageHeader
        type='list'
        eyebrow={<BackLink to='/supplier/offers'>{t('supplier.sales.find.back')}</BackLink>}
        title={t('supplier.sales.find.title')}
        subtitle={t('supplier.sales.find.subtitle')}
      />

      <Section title={t('supplier.sales.find.search')}>
        <form
          className='flex flex-col gap-4'
          onSubmit={(event) => {
            event.preventDefault();
            run();
          }}
        >
          <div className='grid gap-4 md:grid-cols-2'>
            <Field
              label={t('supplier.sales.find.gtin')}
              hint={gtinValid ? t('supplier.sales.find.gtinValid') : undefined}
              error={gtinValid === false ? t('supplier.sales.find.gtinInvalid') : touched && !gtinValue && !name.trim() ? t('supplier.sales.find.required') : undefined}
            >
              <Input
                inputMode='numeric'
                value={gtin}
                prefix={<ScanBarcode aria-hidden />}
                className='font-mono'
                onChange={(event) => setGtin(event.target.value)}
              />
            </Field>
            <Field label={t('supplier.sales.find.name')}>
              <Input value={name} prefix={<Search aria-hidden />} onChange={(event) => setName(event.target.value)} />
            </Field>
          </div>
          <div className='flex flex-wrap gap-2'>
            <Button type='button' variant='outline' onClick={scanner.openDialog}>
              <ScanBarcode aria-hidden />
              {t('supplier.sales.find.scan')}
            </Button>
            <Button type='submit' loading={search.isFetching}>
              <Search aria-hidden />
              {t('supplier.sales.find.submit')}
            </Button>
          </div>
        </form>
      </Section>

      {params && search.isLoading ? <LoadingState preset='row' count={2} /> : null}
      {params && search.isError ? <ErrorState type='error' size='inline' onRetry={() => void search.refetch()} /> : null}

      {result?.exact ? (
        <Notice
          tone='success'
          title={t('supplier.sales.find.foundTitle')}
          action={
            <Button variant='outline' size='sm' onClick={() => onMine(result.exact!.product)}>
              {t('supplier.sales.find.mineLong')}
            </Button>
          }
        >
          {t('supplier.sales.find.foundText', { name: result.exact.product.name, gtin: result.exact.product.gtin, count: result.exact.product.sellers })}
        </Notice>
      ) : null}

      {result && matches.length > 0 ? (
        <Section
          title={t('supplier.sales.find.results', { count: matches.length })}
          description={!result.exact && result.query.gtin ? t('supplier.sales.find.notFoundByGtin', { gtin: result.query.gtin }) : undefined}
        >
          <ul className='flex flex-col divide-y divide-border'>
            {matches.map((match) => (
              <li key={match.product.id} className='flex flex-wrap items-center gap-3 py-3 first:pt-0 last:pb-0'>
                <span className='flex size-8 shrink-0 items-center justify-center rounded-md bg-muted text-muted-foreground'>
                  <Package aria-hidden className='size-4' />
                </span>
                <div className='flex min-w-0 flex-1 flex-col'>
                  <span className='type-body-strong text-foreground'>{match.product.name}</span>
                  <span className='type-caption text-muted-foreground'>
                    {match.exact
                      ? t('supplier.sales.find.resultMetaExact', { gtin: match.product.gtin, sellers: match.product.sellers })
                      : t('supplier.sales.find.resultMeta', { gtin: match.product.gtin, sellers: match.product.sellers, score: score(match.similarity) })}
                  </span>
                </div>
                <SimilarityChip match={match} />
                <Button variant='ghost' size='sm' onClick={() => onMine(match.product)}>
                  {t('supplier.sales.find.mine')}
                </Button>
              </li>
            ))}
          </ul>
        </Section>
      ) : null}

      {result && matches.length === 0 ? (
        <EmptyState size='page' title={t('supplier.sales.find.emptyTitle')} description={t('supplier.sales.find.emptyText')} />
      ) : null}

      <Notice
        tone='info'
        icon={Info}
        title={t('supplier.sales.find.newTitle')}
        action={
          <Button variant='outline' size='sm' onClick={() => onNew({ gtin: gtinValue, name: name.trim(), bestSimilarity: best })}>
            {t('supplier.sales.find.newAction')}
          </Button>
        }
      >
        {t('supplier.sales.find.newText')}
      </Notice>

      <ScannerDialog
        open={scanner.open}
        onOpenChange={scanner.onOpenChange}
        onUse={(code) => {
          setGtin(code);
          run(code, name.trim());
        }}
      />
    </div>
  );
}

/** Fixture mode prefills the PF-03 query; live mode starts empty. */
export const initialFindQuery = () =>
  fixturesEnabled() ? { gtin: '5907712000425', name: 'odtłuszczacz ChemPol 10 l' } : { gtin: '', name: '' };
