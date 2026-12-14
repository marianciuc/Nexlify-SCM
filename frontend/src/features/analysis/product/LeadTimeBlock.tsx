import { Ban, Clock3, Undo2 } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useSaveProductForecastSettings } from '@/api/analytics/forecast';
import type { ReplenishmentDetail } from '@/api/analytics/forecast-types';
import { Field } from '@/components/forms/FormField';
import { FormDialog } from '@/components/overlays/FormDialog';
import { toast } from '@/components/overlays/toast';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';
import { useCan } from '@/lib/access';
import { formatDate, formatNumber } from '@/lib/format';

import { analysisErrorCopy } from '../analysis-errors';
import { qty } from '../analysis-format';

import { Block, Caption } from './Block';

const MIN_DAYS = 1;
const MAX_DAYS = 180;

function OverrideDialog({ detail, open, onOpenChange }: { detail: ReplenishmentDetail; open: boolean; onOpenChange: (open: boolean) => void }) {
  const { t } = useTranslation();
  const settings = detail.productSettings;
  const save = useSaveProductForecastSettings();
  const [value, setValue] = React.useState('');
  const [submitted, setSubmitted] = React.useState(false);
  React.useEffect(() => {
    if (!open) return;
    setValue(settings?.leadTimeDays == null ? '' : String(settings.leadTimeDays));
    setSubmitted(false);
    save.reset();
    // eslint-disable-next-line react-hooks/exhaustive-deps -- restart only when the dialog opens
  }, [open]);

  const days = /^\d+$/.test(value.trim()) ? Number(value.trim()) : null;
  const invalid = days === null || days < MIN_DAYS || days > MAX_DAYS;
  const send = (leadTimeDays: number | null) =>
    save.mutate(
      { productId: detail.item.productId, input: { leadTimeDays, excluded: settings?.excluded ?? false, note: settings?.note ?? null, version: settings?.version ?? null } },
      {
        onSuccess: () => {
          toast.success(t(leadTimeDays === null ? 'analysis.product.leadTime.cleared' : 'analysis.product.leadTime.saved'));
          onOpenChange(false);
        },
      },
    );
  const copy = save.error ? analysisErrorCopy(t, save.error) : null;

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      size='sm'
      title={t('analysis.product.leadTime.dialog.title')}
      description={t('analysis.product.leadTime.dialog.description', { product: detail.item.name })}
      submitLabel={t('analysis.product.leadTime.dialog.save')}
      onSubmit={() => {
        setSubmitted(true);
        if (!invalid) send(days);
      }}
      submitting={save.isPending}
      error={copy ? { title: copy.title, description: copy.description } : null}
      footerStart={
        settings?.leadTimeDays != null ? (
          <Button type='button' variant='ghost' onClick={() => send(null)} disabled={save.isPending}>
            <Undo2 aria-hidden />
            {t('analysis.product.leadTime.dialog.clear')}
          </Button>
        ) : null
      }
    >
      <Field label={t('analysis.product.leadTime.dialog.days')} hint={t('analysis.product.leadTime.dialog.hint', { min: MIN_DAYS, max: MAX_DAYS })} required error={submitted && invalid ? t('analysis.product.leadTime.dialog.invalid', { min: MIN_DAYS, max: MAX_DAYS }) : undefined}>
        <Input inputMode='numeric' value={value} onChange={(e) => setValue(e.target.value)} suffix={t('analysis.product.leadTime.dialog.unit')} />
      </Field>
    </FormDialog>
  );
}

/** "Czas dostawy" (Pro): the observations behind the lead time, its source, the manual override and "Wyłącz z prognozy". */
export function LeadTimeBlock({ detail }: { detail: ReplenishmentDetail }) {
  const { t } = useTranslation();
  const canManage = useCan('analysis.manage');
  const save = useSaveProductForecastSettings();
  const [open, setOpen] = React.useState(false);
  const { leadTime, productSettings: settings, item } = detail;
  const observations = leadTime?.observations ?? [];
  const excluded = settings?.excluded ?? item.status === 'EXCLUDED';

  const toggleExcluded = () =>
    save.mutate(
      { productId: item.productId, input: { leadTimeDays: settings?.leadTimeDays ?? null, excluded: !excluded, note: settings?.note ?? null, version: settings?.version ?? null } },
      { onSuccess: () => toast.success(t(excluded ? 'analysis.product.leadTime.included' : 'analysis.product.leadTime.excluded')) },
    );
  const error = save.error ? analysisErrorCopy(t, save.error) : null;

  const sum = observations.reduce((s, o) => s + o.days, 0);
  const mean = observations.length ? sum / observations.length : null;
  const formulaMatches = mean !== null && leadTime?.days != null && Math.abs(mean - leadTime.days) < 0.05 && (leadTime.source === 'OBSERVED_PRODUCT' || leadTime.source === 'OBSERVED_SUPPLIER');

  return (
    <Block
      id='lead-time'
      title={t('analysis.product.leadTime.title')}
      description={t('analysis.product.leadTime.description')}
      actions={
        canManage ? (
          <>
            <Button size='sm' variant='outline' onClick={() => setOpen(true)}>
              <Clock3 aria-hidden />
              {t('analysis.product.leadTime.change')}
            </Button>
            <Button size='sm' variant='outline' onClick={toggleExcluded} disabled={save.isPending}>
              <Ban aria-hidden />
              {t(excluded ? 'analysis.product.leadTime.include' : 'analysis.product.leadTime.exclude')}
            </Button>
          </>
        ) : null
      }
    >
      {leadTime && leadTime.days !== null ? (
        <p className='type-body-strong' data-testid='lead-time-value'>
          {t('analysis.product.leadTime.value', { days: t('analysis.product.explain.days', { count: leadTime.days, formatted: qty(leadTime.days) }), sd: leadTime.sdDays === null ? '' : ` ± ${qty(leadTime.sdDays)}`, source: t(`analysis.replenishment.leadSource.${leadTime.source}`) })}
        </p>
      ) : (
        <p className='type-body'>—</p>
      )}
      {excluded ? <Caption>{t('analysis.product.leadTime.excludedNote')}</Caption> : null}
      {error ? <p className='type-caption text-status-danger-fg' role='alert'>{error.title}</p> : null}
      {observations.length > 0 ? (
        <>
          <div className='overflow-x-auto'>
            <Table data-testid='lead-observations'>
              <TableHeader>
                <TableRow>
                  <TableHead>{t('analysis.product.leadTime.columns.order')}</TableHead>
                  <TableHead>{t('analysis.product.leadTime.columns.supplier')}</TableHead>
                  <TableHead>{t('analysis.product.leadTime.columns.sent')}</TableHead>
                  <TableHead>{t('analysis.product.leadTime.columns.receipt')}</TableHead>
                  <TableHead className='text-right'>{t('analysis.product.leadTime.columns.days')}</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {observations.map((o) => (
                  <TableRow key={o.documentNumber}>
                    <TableCell className='type-mono'>{o.purchaseOrderNumber}</TableCell>
                    <TableCell>{o.supplierName ?? '—'}</TableCell>
                    <TableCell className='tabular-nums'>{o.sentOn ? formatDate(o.sentOn) : t('analysis.product.leadTime.noSent')}</TableCell>
                    <TableCell className='tabular-nums'>
                      {formatDate(o.firstReceiptOn)} <span className='type-mono text-muted-foreground'>{o.documentNumber}</span>
                    </TableCell>
                    <TableCell className='text-right tabular-nums'>{o.days}</TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </div>
          {formulaMatches ? <Caption>{t('analysis.product.leadTime.formula', { values: observations.map((o) => o.days).join(' + '), n: observations.length, mean: formatNumber(mean, { minimumFractionDigits: 1, maximumFractionDigits: 1 }) })}</Caption> : null}
        </>
      ) : (
        <Caption>{t('analysis.product.leadTime.noObservations')}</Caption>
      )}
      {open ? <OverrideDialog detail={detail} open onOpenChange={setOpen} /> : null}
    </Block>
  );
}
