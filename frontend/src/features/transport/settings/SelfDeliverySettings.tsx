import { zodResolver } from '@hookform/resolvers/zod';
import { Info } from 'lucide-react';
import * as React from 'react';
import { useForm, useWatch } from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import { z } from 'zod';

import { isApiError } from '@/api/http';
import {
  useDepotsQuery,
  useSaveSelfDeliveryMutation,
  useSelfDeliveryQuery,
  type Depot,
  type SelfDeliveryView,
} from '@/api/logistics';
import { MapPanel, type MapZone } from '@/components/domain/logistics';
import { InfoNote, Notice } from '@/components/feedback/Notice';
import { FormFieldCheckbox, FormFieldNumber, FormFieldSelect } from '@/components/forms/common';
import { Section } from '@/components/layout/Section';
import { toast } from '@/components/overlays';
import { Button } from '@/components/ui/button';
import { Form } from '@/components/ui/form';
import { formatAmount, formatMoney, formatNumber } from '@/lib/format';
import { StateFrame } from '@/patterns';

import { transportErrorCopy } from '../transport-errors';

/** Distance of the worked example under the form (spec §14.1: depot → warehouse → "Sklep Kraków" = 8,4 km). */
export const EXAMPLE_KM = 8.4;

/** Backend limits of `SelfDeliveryInput` (logistic `SelfDeliveryDtos`). */
const LIMITS = {
  radiusKm: { min: 5, max: 300 },
  basePriceNet: { min: 0, max: 9_999_999_999.99 },
  pricePerKmNet: { min: 0, max: 999_999.99 },
  leadDays: { min: 0, max: 14 },
} as const;

/** Net price of a seller delivery, as logistic computes it: base + per km × km, rounded half-up to grosze. */
export function selfDeliveryPriceNet(basePriceNet: number, pricePerKmNet: number, km: number): number {
  const cents = Math.round(basePriceNet * 100) + Math.round(pricePerKmNet * 100) * km;
  return Math.round(cents + 1e-9) / 100;
}

/** `Przykład: 60,00 + 2,20 × 8,4 km = 78,48 zł netto`. */
export function selfDeliveryExample(
  t: (key: string, options?: Record<string, unknown>) => string,
  basePriceNet: number,
  pricePerKmNet: number,
  km = EXAMPLE_KM
): string {
  return t('transport.selfDelivery.example', {
    base: formatAmount(basePriceNet),
    perKm: formatAmount(pricePerKmNet),
    km: formatNumber(km, { maximumFractionDigits: 1 }),
    price: formatMoney(selfDeliveryPriceNet(basePriceNet, pricePerKmNet, km).toFixed(2)),
  });
}

/** The "Dostawa własna" zone of a depot: a circle of `radiusKm` around it (straight line, §5.12). */
export function zoneCircle(depot: Pick<Depot, 'code' | 'lat' | 'lng'>, radiusKm: number, name: string): MapZone {
  return { id: depot.code, lat: depot.lat, lng: depot.lng, radiusMeters: radiusKm * 1000, name };
}

const decimals = (value: number, n: number) => Math.abs(value * 10 ** n - Math.round(value * 10 ** n)) < 1e-6;

function makeSchema(t: (key: string, options?: Record<string, unknown>) => string) {
  const range = (name: keyof typeof LIMITS, n: number) => {
    const { min, max } = LIMITS[name];
    const message = t('transport.selfDelivery.validation.range', { min: formatNumber(min), max: formatNumber(max) });
    return z
      .number({ message: t('transport.selfDelivery.validation.required') })
      .min(min, message)
      .max(max, message)
      .refine(v => decimals(v, n), t('transport.selfDelivery.validation.decimals', { n }));
  };
  return z
    .object({
      enabled: z.boolean(),
      depotCode: z.string(),
      radiusKm: range('radiusKm', 0),
      basePriceNet: range('basePriceNet', 2),
      pricePerKmNet: range('pricePerKmNet', 2),
      leadDays: range('leadDays', 0),
    })
    .refine(v => !v.enabled || v.depotCode.length > 0, {
      path: ['depotCode'],
      message: t('transport.selfDelivery.validation.depot'),
    });
}
type Values = z.infer<ReturnType<typeof makeSchema>>;

const toValues = (s: SelfDeliveryView): Values => ({
  enabled: s.enabled,
  depotCode: s.depotCode ?? '',
  radiusKm: s.radiusKm,
  basePriceNet: Number(s.basePriceNet),
  pricePerKmNet: Number(s.pricePerKmNet),
  leadDays: s.leadDays,
});

const MISSING = ['DEPOT', 'VEHICLE', 'DRIVER'] as const;

/** `missing` of 422 SELF_DELIVERY_NOT_READY (`DEPOT`, `VEHICLE`, `DRIVER`). */
function missingOf(error: unknown): string[] {
  if (!isApiError(error) || error.code !== 'SELF_DELIVERY_NOT_READY' || !Array.isArray(error.extra.missing)) return [];
  return error.extra.missing.filter((m): m is (typeof MISSING)[number] => (MISSING as readonly unknown[]).includes(m));
}

/**
 * "Dostawa własna na rynku" (WS-6 §5.12) on the partner's transport settings: on/off, depot, zone radius, price
 * (base + per km), lead days; the zone circle on the map and a worked price example. Buyers inside the zone see
 * "Transport sprzedawcy" at checkout; outside it the platform fleet delivers.
 */
export function SelfDeliverySettings() {
  const { t } = useTranslation();
  const query = useSelfDeliveryQuery();
  const depots = useDepotsQuery();
  const save = useSaveSelfDeliveryMutation();
  const [error, setError] = React.useState<{ title: string; description: string; missing: string[] } | null>(null);
  const schema = React.useMemo(() => makeSchema(t), [t]);
  const form = useForm<Values>({ resolver: zodResolver(schema) });
  const data = query.data;

  React.useEffect(() => {
    if (data) form.reset(toValues(data));
  }, [data, form]);

  const [depotCode, radiusKm, basePriceNet, pricePerKmNet] = useWatch({
    control: form.control,
    name: ['depotCode', 'radiusKm', 'basePriceNet', 'pricePerKmNet'],
  });
  const depot = depots.data?.find(d => d.code === depotCode);
  const validRadius = typeof radiusKm === 'number' && radiusKm >= LIMITS.radiusKm.min && radiusKm <= LIMITS.radiusKm.max;
  const zones = React.useMemo(
    () => (depot && validRadius ? [zoneCircle(depot, radiusKm, t('transport.selfDelivery.zoneName', { km: radiusKm }))] : []),
    [depot, validRadius, radiusKm, t]
  );
  const mapDepots = React.useMemo(
    () => (depot ? [{ id: depot.code, name: depot.name, detail: depot.address, lat: depot.lat, lng: depot.lng }] : []),
    [depot]
  );
  const priced = Number.isFinite(basePriceNet) && Number.isFinite(pricePerKmNet);

  const submit = form.handleSubmit(async values => {
    setError(null);
    try {
      await save.mutateAsync({
        enabled: values.enabled,
        depotCode: values.depotCode || undefined,
        radiusKm: values.radiusKm,
        basePriceNet: values.basePriceNet.toFixed(2),
        pricePerKmNet: values.pricePerKmNet.toFixed(2),
        leadDays: values.leadDays,
        version: data?.version,
      });
      toast.success(t('transport.selfDelivery.toast'));
    } catch (e) {
      const copy = transportErrorCopy(t, e);
      setError({ title: copy.title, description: copy.description, missing: missingOf(e) });
    }
  });

  return (
    <Form {...form}>
      <form noValidate onSubmit={e => void submit(e)} data-testid='self-delivery-settings'>
        <Section
          title={t('transport.selfDelivery.title')}
          description={t('transport.selfDelivery.description')}
          footer={
            data ? (
              <div className='flex w-full justify-end'>
                <Button type='submit' loading={save.isPending} disabled={save.isPending}>
                  {t('transport.selfDelivery.submit')}
                </Button>
              </div>
            ) : undefined
          }
        >
          {query.isLoading ? (
            <StateFrame type='loading' size='section' loadingPreset='row' loadingCount={3} />
          ) : query.isError || !data ? (
            <StateFrame
              type='error'
              size='section'
              title={t('transport.selfDelivery.loadError')}
              onRetry={() => void query.refetch()}
            />
          ) : (
            <div className='flex flex-col gap-4'>
              {error ? (
                <Notice
                  tone='danger'
                  title={error.title}
                  description={
                    error.missing.length > 0
                      ? `${error.description} ${t('transport.selfDelivery.missing', {
                          items: error.missing.map(m => t(`transport.selfDelivery.missingItem.${m}`)).join(', '),
                        })}`
                      : error.description
                  }
                />
              ) : null}
              <FormFieldCheckbox
                control={form.control}
                name='enabled'
                label={t('transport.selfDelivery.enabled')}
                description={t('transport.selfDelivery.enabledHint')}
              />
              <div className='grid gap-4 sm:grid-cols-2 lg:grid-cols-3'>
                <FormFieldSelect
                  control={form.control}
                  name='depotCode'
                  label={t('transport.selfDelivery.depot')}
                  placeholder={t('transport.selfDelivery.depotPlaceholder')}
                  options={(depots.data ?? []).map(d => ({ value: d.code, label: d.name }))}
                />
                <FormFieldNumber
                  control={form.control}
                  name='radiusKm'
                  label={t('transport.selfDelivery.radius')}
                  description={t('transport.selfDelivery.radiusHint')}
                  suffix='km'
                  step='1'
                  min={LIMITS.radiusKm.min}
                  max={LIMITS.radiusKm.max}
                />
                <FormFieldNumber
                  control={form.control}
                  name='leadDays'
                  label={t('transport.selfDelivery.leadDays')}
                  description={t('transport.selfDelivery.leadDaysHint')}
                  suffix={t('transport.selfDelivery.days')}
                  step='1'
                  min={LIMITS.leadDays.min}
                  max={LIMITS.leadDays.max}
                />
                <FormFieldNumber
                  control={form.control}
                  name='basePriceNet'
                  label={t('transport.selfDelivery.basePrice')}
                  suffix='zł'
                  step='0.01'
                  min={LIMITS.basePriceNet.min}
                />
                <FormFieldNumber
                  control={form.control}
                  name='pricePerKmNet'
                  label={t('transport.selfDelivery.perKm')}
                  suffix={t('transport.selfDelivery.perKmSuffix')}
                  step='0.01'
                  min={LIMITS.pricePerKmNet.min}
                />
              </div>
              {priced ? (
                <InfoNote icon={Info}>
                  <span data-testid='self-delivery-example'>
                    {selfDeliveryExample(t, basePriceNet, pricePerKmNet)}
                  </span>
                </InfoNote>
              ) : null}
              <MapPanel
                mode={depots.isLoading ? 'loading' : 'routes'}
                label={t('transport.selfDelivery.mapLabel')}
                height={320}
                depots={mapDepots}
                zones={zones}
              />
            </div>
          )}
        </Section>
      </form>
    </Form>
  );
}
