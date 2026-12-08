import { useQueryClient } from '@tanstack/react-query';
import { Clock } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { forecastKeys, useForecastAudit, useForecastSettings, useSaveForecastSettings } from '@/api/analytics/forecast';
import type { AuditView, SettingsView } from '@/api/analytics/forecast-types';
import { isApiError } from '@/api/http';
import { useTenantId } from '@/api/tenant';
import { Notice } from '@/components/feedback/Notice';
import { Field } from '@/components/forms/FormField';
import { FormDialog } from '@/components/overlays/FormDialog';
import { toast } from '@/components/overlays/toast';
import { Input } from '@/components/ui/input';
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select';
import { formatDateTime, formatTime } from '@/lib/format';

import { analysisErrorCopy } from '../analysis-errors';

/** The four service levels the server knows (z table in `ForecastMath`); the value is the decimal string it stores. */
export const SERVICE_LEVELS = ['0.900', '0.950', '0.975', '0.990'] as const;

type NumberField = 'reviewWeeks' | 'overstockWeeks' | 'deadStockDays' | 'defaultLeadTimeDays';
export const FIELD_RANGES: Record<NumberField, [number, number]> = {
  reviewWeeks: [1, 8],
  overstockWeeks: [4, 52],
  deadStockDays: [30, 365],
  defaultLeadTimeDays: [1, 180],
};
const NUMBER_FIELDS = Object.keys(FIELD_RANGES) as NumberField[];

const levelLabel = (value: string): string => `${(Number(value) * 100).toLocaleString('pl-PL', { maximumFractionDigits: 1 })} %`;

const asObject = (value: unknown): Record<string, unknown> => (value && typeof value === 'object' ? (value as Record<string, unknown>) : {});

/** Fields of a `SETTINGS_UPDATED` entry that changed: the server stores `{before: {…}, after: {…}}`. */
export function changesOf(entry: AuditView): { field: string; before: unknown; after: unknown }[] {
  const before = asObject(entry.details.before);
  const after = asObject(entry.details.after);
  return Object.keys({ ...before, ...after })
    .filter((field) => String(before[field] ?? '') !== String(after[field] ?? ''))
    .map((field) => ({ field, before: before[field] ?? null, after: after[field] ?? null }));
}

export function ForecastSettingsDialog({ open, onOpenChange }: { open: boolean; onOpenChange: (open: boolean) => void }) {
  const { t } = useTranslation();
  const query = useForecastSettings({ enabled: open });
  const audit = useForecastAudit({}, { enabled: open });
  const mutation = useSaveForecastSettings();
  const queryClient = useQueryClient();
  const tenant = useTenantId();
  const settings: SettingsView | undefined = query.data;
  const [level, setLevel] = React.useState('0.950');
  const [values, setValues] = React.useState<Record<NumberField, string>>({ reviewWeeks: '', overstockWeeks: '', deadStockDays: '', defaultLeadTimeDays: '' });
  const [submitted, setSubmitted] = React.useState(false);
  const [deferredUntil, setDeferredUntil] = React.useState<string | null>(null);
  const [saved, setSaved] = React.useState(false);

  React.useEffect(() => {
    if (!open || !settings) return;
    setLevel(settings.serviceLevel);
    setValues({
      reviewWeeks: String(settings.reviewWeeks),
      overstockWeeks: String(settings.overstockWeeks),
      deadStockDays: String(settings.deadStockDays),
      defaultLeadTimeDays: String(settings.defaultLeadTimeDays),
    });
    // eslint-disable-next-line react-hooks/exhaustive-deps -- reload only when it opens or the stored version changes
  }, [open, settings?.version]);

  React.useEffect(() => {
    if (open) {
      setSubmitted(false);
      setSaved(false);
      setDeferredUntil(null);
      mutation.reset();
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps -- reset only when the dialog opens
  }, [open]);

  const parsed = (field: NumberField): number | undefined => (/^\d+$/.test(values[field].trim()) ? Number(values[field]) : undefined);
  const error = (field: NumberField): string | undefined => {
    const n = parsed(field);
    const [lo, hi] = FIELD_RANGES[field];
    return n === undefined || n < lo || n > hi ? t('analysis.settings.range', { min: lo, max: hi }) : undefined;
  };

  const submit = () => {
    setSubmitted(true);
    if (!settings || NUMBER_FIELDS.some((f) => error(f))) return;
    mutation.mutate(
      {
        serviceLevel: level,
        reviewWeeks: parsed('reviewWeeks'),
        overstockWeeks: parsed('overstockWeeks'),
        deadStockDays: parsed('deadStockDays'),
        defaultLeadTimeDays: parsed('defaultLeadTimeDays'),
        version: settings.version,
      },
      {
        // Someone saved first: re-read the stored version (and values), so the next save is not refused again.
        onError: (error) => {
          if (isApiError(error) && error.status === 409) void queryClient.invalidateQueries({ queryKey: forecastKeys.all(tenant) });
        },
        onSuccess: (result) => {
          setSaved(true);
          if (result.runDeferred) {
            setDeferredUntil(result.nextAllowedAt ?? '');
            return;
          }
          toast.success(t('analysis.settings.savedAndRun'));
          onOpenChange(false);
        },
      },
    );
  };

  const failure = mutation.error ? analysisErrorCopy(t, mutation.error) : null;
  const history = (audit.data ?? []).filter((a) => a.action === 'SETTINGS_UPDATED');
  const fieldValue = (field: string, value: unknown): string => {
    if (value === null || value === undefined || value === '') return '—';
    return field === 'serviceLevel' ? levelLabel(String(value)) : String(value);
  };

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      size='lg'
      title={t('analysis.settings.title')}
      description={t('analysis.settings.description')}
      submitLabel={t('analysis.settings.save')}
      cancelLabel={saved ? t('analysis.replenishment.close') : undefined}
      onSubmit={submit}
      submitting={mutation.isPending}
      submitDisabled={!settings}
      error={failure ? { title: failure.title, description: failure.description } : null}
    >
      {deferredUntil !== null ? (
        <Notice
          tone='info'
          icon={Clock}
          title={t('analysis.settings.deferred.title')}
          description={deferredUntil ? t('analysis.settings.deferred.textAt', { time: formatTime(deferredUntil) }) : t('analysis.settings.deferred.text')}
          data-testid='run-deferred'
        />
      ) : null}
      <div className='grid gap-4 sm:grid-cols-2'>
        <Field label={t('analysis.settings.serviceLevel')} hint={t('analysis.settings.serviceLevelHint')}>
          <Select value={level} onValueChange={setLevel}>
            <SelectTrigger aria-label={t('analysis.settings.serviceLevel')}>
              <SelectValue />
            </SelectTrigger>
            <SelectContent>
              {SERVICE_LEVELS.map((value) => (
                <SelectItem key={value} value={value}>
                  {levelLabel(value)}
                </SelectItem>
              ))}
            </SelectContent>
          </Select>
        </Field>
        {NUMBER_FIELDS.map((field) => (
          <Field key={field} label={t(`analysis.settings.${field}`)} hint={t(`analysis.settings.${field}Hint`, { min: FIELD_RANGES[field][0], max: FIELD_RANGES[field][1] })} error={submitted ? error(field) : undefined}>
            <Input inputMode='numeric' value={values[field]} onChange={(e) => setValues((prev) => ({ ...prev, [field]: e.target.value }))} />
          </Field>
        ))}
      </div>
      <section aria-label={t('analysis.settings.history.title')} className='flex flex-col gap-2'>
        <h3 className='type-body-strong'>{t('analysis.settings.history.title')}</h3>
        {history.length === 0 ? (
          <p className='type-caption text-muted-foreground'>{t('analysis.settings.history.empty')}</p>
        ) : (
          <ul className='flex max-h-48 flex-col divide-y divide-border overflow-y-auto rounded-md border border-border'>
            {history.map((entry) => (
              <li key={entry.id} className='flex flex-col gap-0.5 px-3 py-2' data-testid='settings-history-row'>
                <span className='type-caption text-muted-foreground'>
                  {formatDateTime(entry.at)} · {entry.actorEmail ?? t('analysis.settings.history.system')}
                </span>
                {changesOf(entry).map((c) => (
                  <span key={c.field} className='type-body'>
                    {t(`analysis.settings.${c.field}`, { defaultValue: c.field })}: {fieldValue(c.field, c.before)} → {fieldValue(c.field, c.after)}
                  </span>
                ))}
              </li>
            ))}
          </ul>
        )}
      </section>
    </FormDialog>
  );
}
