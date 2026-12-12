import { MapPin } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useGeocodeAddressMutation, useSubscription } from '@/api/company';
import type { CounterpartyView } from '@/api/trade';
import { DatePicker } from '@/components/forms/DatePicker';
import { Field } from '@/components/forms/FormField';
import { Section } from '@/components/layout/Section';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { RadioGroup, RadioGroupItem } from '@/components/ui/radio-group';
import { Textarea } from '@/components/ui/textarea';
import { fromIsoDay, toIsoDay } from '@/lib/format';

import { type DeliveryDraft, deliveryBlocksConfirm } from './delivery-draft';

/** The Transport module is on. Unknown (not loaded) hides the section: the order form works without it. */
export function useDeliveryAvailable(): boolean {
  const subscription = useSubscription();
  return Array.isArray(subscription.data?.modules) && subscription.data.modules.includes('TRANSPORT');
}

interface Props {
  draft: DeliveryDraft;
  onChange: (next: DeliveryDraft) => void;
  counterparty?: Pick<CounterpartyView, 'street' | 'postalCode' | 'city'> | null;
  /** Server-flagged fields of 422 DELIVERY_ADDRESS_REQUIRED. */
  flagged?: string[];
  disabled?: boolean;
}

export function DeliverySection({ draft, onChange, counterparty, flagged = [], disabled }: Props) {
  const { t } = useTranslation();
  const geocode = useGeocodeAddressMutation();
  const [notFound, setNotFound] = React.useState(false);
  const own = draft.mode === 'OWN_FLEET';
  const missingCoords = own && (draft.lat === null || draft.lng === null);
  const flag = (field: string) => (flagged.includes(field) ? t('trade.delivery.required') : undefined);

  const setMode = (mode: string) => {
    if (mode !== 'PICKUP' && mode !== 'OWN_FLEET') return;
    if (mode === 'PICKUP') return onChange({ ...draft, mode });
    const empty = !draft.street && !draft.postalCode && !draft.city;
    onChange({
      ...draft,
      mode,
      ...(empty && counterparty
        ? { street: counterparty.street ?? '', postalCode: counterparty.postalCode ?? '', city: counterparty.city ?? '', lat: null, lng: null }
        : {}),
    });
  };
  // a changed address no longer stands where the pin was
  const setAddress = (patch: Partial<DeliveryDraft>) => {
    setNotFound(false);
    onChange({ ...draft, ...patch, lat: null, lng: null });
  };
  const locate = async () => {
    setNotFound(false);
    const found = await geocode.mutateAsync({ city: draft.city.trim(), street: draft.street.trim() }).catch(() => null);
    if (!found) return setNotFound(true);
    onChange({ ...draft, lat: found.lat, lng: found.lng });
  };

  return (
    <Section title={t('trade.delivery.title')}>
      <div className='flex flex-col gap-4'>
        <RadioGroup value={draft.mode} onValueChange={setMode} aria-label={t('trade.delivery.title')} disabled={disabled}>
          {(['PICKUP', 'OWN_FLEET'] as const).map(mode => (
            <label key={mode} className='flex items-center gap-2 type-body'>
              <RadioGroupItem value={mode} aria-label={t(`trade.delivery.mode.${mode}`)} />
              {t(`trade.delivery.mode.${mode}`)}
            </label>
          ))}
        </RadioGroup>
        {own ? (
          <div className='grid gap-4 sm:grid-cols-2'>
            <Field label={t('trade.delivery.street')} required error={flag('street')} className='sm:col-span-2'>
              <Input
                value={draft.street}
                disabled={disabled}
                onChange={e => setAddress({ street: e.target.value })}
                aria-label={t('trade.delivery.street')}
              />
            </Field>
            <Field label={t('trade.delivery.postalCode')} required error={flag('postalCode')}>
              <Input
                value={draft.postalCode}
                disabled={disabled}
                onChange={e => setAddress({ postalCode: e.target.value })}
                aria-label={t('trade.delivery.postalCode')}
              />
            </Field>
            <Field label={t('trade.delivery.city')} required error={flag('city')}>
              <Input
                value={draft.city}
                disabled={disabled}
                onChange={e => setAddress({ city: e.target.value })}
                aria-label={t('trade.delivery.city')}
              />
            </Field>
            <div className='flex flex-wrap items-center gap-3 sm:col-span-2'>
              <Button
                type='button'
                variant='outline'
                loading={geocode.isPending}
                disabled={disabled || !draft.city.trim() || !draft.street.trim()}
                onClick={() => void locate()}
              >
                <MapPin aria-hidden />
                {t('trade.delivery.locate')}
              </Button>
              {draft.lat !== null && draft.lng !== null ? (
                <span className='type-caption tabular-nums text-muted-foreground' data-testid='delivery-coords'>
                  {draft.lat.toFixed(5)}, {draft.lng.toFixed(5)}
                </span>
              ) : null}
            </div>
            {missingCoords && !notFound ? (
              <p className='type-caption text-muted-foreground sm:col-span-2' data-testid='delivery-coords-hint'>
                {t('trade.delivery.coordsHint')}
              </p>
            ) : null}
            {notFound ? (
              <p role='alert' className='type-caption text-destructive sm:col-span-2'>
                {t('trade.delivery.notFound')}
              </p>
            ) : null}
            <Field label={t('trade.delivery.date')}>
              <DatePicker
                mode='single'
                value={draft.date ? fromIsoDay(draft.date) : undefined}
                onChange={date => onChange({ ...draft, date: date ? toIsoDay(date) : '' })}
                placeholder={t('trade.delivery.noDate')}
                aria-label={t('trade.delivery.date')}
              />
            </Field>
            <div className='grid grid-cols-2 gap-3'>
              <Field label={t('trade.delivery.windowFrom')}>
                <Input
                  type='time'
                  value={draft.windowFrom}
                  disabled={disabled}
                  onChange={e => onChange({ ...draft, windowFrom: e.target.value })}
                  aria-label={t('trade.delivery.windowFrom')}
                />
              </Field>
              <Field label={t('trade.delivery.windowTo')}>
                <Input
                  type='time'
                  value={draft.windowTo}
                  disabled={disabled}
                  onChange={e => onChange({ ...draft, windowTo: e.target.value })}
                  aria-label={t('trade.delivery.windowTo')}
                />
              </Field>
            </div>
            <Field label={t('trade.delivery.note')} className='sm:col-span-2'>
              <Textarea
                value={draft.note}
                disabled={disabled}
                maxLength={500}
                rows={2}
                onChange={e => onChange({ ...draft, note: e.target.value })}
                aria-label={t('trade.delivery.note')}
              />
            </Field>
          </div>
        ) : null}
      </div>
    </Section>
  );
}

export { deliveryBlocksConfirm };
