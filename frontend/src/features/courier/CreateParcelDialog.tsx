import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { usePoolListQuery } from '@/api/logistics';
import { useCourierConfigQuery, useCreateCourierMutation, PARCEL_DIMENSIONS_CM, WEIGHT_GRAMS, type CourierView, type ParcelSize } from '@/api/logistics/courier';
import { useSalesOrdersQuery } from '@/api/trade';
import { Field } from '@/components/forms/FormField';
import { FormDialog } from '@/components/overlays/FormDialog';
import { Input } from '@/components/ui/input';
import { RadioGroup, RadioGroupItem } from '@/components/ui/radio-group';
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select';
import { Textarea } from '@/components/ui/textarea';
import { formatMoney } from '@/lib/format';

import { courierErrorCopy, courierFieldErrors } from './courier-errors';
import { draftToRequest, EMPTY_DRAFT, serverFieldToDraft, validateDraft, type CourierDraft } from './courier-form';
import { providerLabel } from './courier-meta';

interface Props {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  /** Prefill (from a sales order, a pool shipment); a prefilled ORDER / SALES_ORDER source is fixed. */
  initial?: Partial<CourierDraft>;
  /** Shown instead of the source picker when the source is fixed ("Zamówienie sprzedaży ZS/2026/12/0007"). */
  sourceLabel?: string;
  onCreated?: (parcel: CourierView) => void;
}

const SOURCES = ['SALES_ORDER', 'ORDER', 'MANUAL'] as const;
const SIZES: ParcelSize[] = ['A', 'B', 'C'];
const NO_CANDIDATES = '__none';

interface PickerProps {
  draft: CourierDraft;
  setDraft: React.Dispatch<React.SetStateAction<CourierDraft>>;
  error?: string;
}

/** Sales orders a parcel can be tied to: confirmed or later, not cancelled. Mounted only while that source is chosen. */
function SalesOrderPicker({ draft, setDraft, error }: PickerProps) {
  const { t } = useTranslation();
  const query = useSalesOrdersQuery({ size: 50 });
  const rows = (query.data?.content ?? []).filter(o => o.status !== 'DRAFT' && o.status !== 'CANCELLED');
  return (
    <Field label={t('courier.form.salesOrder')} required error={error}>
      <Select
        value={draft.salesOrderId}
        onValueChange={id => {
          const row = rows.find(o => o.id === id);
          setDraft(d => ({ ...d, salesOrderId: row?.id ?? '', sourceNumber: row?.number ?? '' }));
        }}
      >
        <SelectTrigger className='w-full min-w-0' aria-label={t('courier.form.salesOrder')}>
          <SelectValue placeholder={query.isLoading ? t('courier.form.loading') : t('courier.form.pickSalesOrder')} />
        </SelectTrigger>
        <SelectContent>
          {rows.length === 0 ? (
            <SelectItem value={NO_CANDIDATES} disabled>
              {t('courier.form.noSalesOrders')}
            </SelectItem>
          ) : null}
          {rows.map(o => (
            <SelectItem key={o.id} value={o.id}>
              {o.number ?? o.id} · {o.counterpartyName}
            </SelectItem>
          ))}
        </SelectContent>
      </Select>
    </Field>
  );
}

/**
 * Seller-carried marketplace shipments waiting in the pool ("dostawa własna", READY_FOR_PLANNING). Mounted only while
 * that source is chosen: the pool belongs to the TRANSPORT module, a courier-only company must not call it.
 */
function PoolShipmentPicker({ draft, setDraft, error }: PickerProps) {
  const { t } = useTranslation();
  const query = usePoolListQuery();
  const rows = (query.data ?? []).filter(s => s.kind === 'ORDER' && s.status === 'READY_FOR_PLANNING');
  return (
    <Field label={t('courier.form.poolShipment')} required error={error}>
      <Select value={draft.shipmentId} onValueChange={id => setDraft(d => ({ ...d, shipmentId: id }))}>
        <SelectTrigger className='w-full min-w-0' aria-label={t('courier.form.poolShipment')}>
          <SelectValue placeholder={query.isLoading ? t('courier.form.loading') : t('courier.form.pickPoolShipment')} />
        </SelectTrigger>
        <SelectContent>
          {rows.length === 0 ? (
            <SelectItem value={NO_CANDIDATES} disabled>
              {t('courier.form.noPoolShipments')}
            </SelectItem>
          ) : null}
          {rows.map(s => (
            <SelectItem key={s.id} value={s.id}>
              {s.number} · {s.receiver}
            </SelectItem>
          ))}
        </SelectContent>
      </Select>
    </Field>
  );
}

/**
 * "Nowa przesyłka kurierska": source, service (Paczkomat / Kurier), parcel size, weight, receiver and the place of
 * delivery. Validation mirrors the server limits; what the server still refuses is shown under its field, or as a
 * Polish banner (never the raw code).
 */
export function CreateParcelDialog({ open, onOpenChange, initial, sourceLabel, onCreated }: Props) {
  const { t } = useTranslation();
  const create = useCreateCourierMutation();
  const config = useCourierConfigQuery(open);
  const [draft, setDraft] = React.useState<CourierDraft>({ ...EMPTY_DRAFT, ...initial });
  const [submitted, setSubmitted] = React.useState(false);

  // a fresh form (and a fresh prefill) every time the dialog opens
  React.useEffect(() => {
    if (!open) return;
    setDraft({ ...EMPTY_DRAFT, ...initial });
    setSubmitted(false);
    create.reset();
  }, [open]); // eslint-disable-line react-hooks/exhaustive-deps

  const fixedSource = Boolean(initial && (initial.shipmentId || initial.salesOrderId));

  const set = <K extends keyof CourierDraft>(key: K, value: CourierDraft[K]) => setDraft(d => ({ ...d, [key]: value }));
  const errors = validateDraft(draft);
  const serverErrors = courierFieldErrors(create.error);
  const serverByDraft: Partial<Record<keyof CourierDraft, string>> = {};
  for (const [field, message] of Object.entries(serverErrors)) {
    const key = serverFieldToDraft(field);
    if (key) serverByDraft[key] = message;
  }
  const err = (field: keyof CourierDraft, key = field as string): string | undefined => {
    if (serverByDraft[field]) return serverByDraft[field];
    return submitted && errors[key] ? t(`courier.form.errors.${errors[key]}`) : undefined;
  };

  const banner = create.error && Object.keys(serverByDraft).length === 0 ? courierErrorCopy(t, create.error) : null;
  const price = config.data ? formatMoney(config.data.pricePerLabel, { currency: config.data.currency }) : null;

  const submit = async () => {
    setSubmitted(true);
    if (Object.keys(errors).length > 0) return;
    try {
      const parcel = await create.mutateAsync(draftToRequest(draft));
      onOpenChange(false);
      onCreated?.(parcel);
    } catch {
      // shown in the dialog
    }
  };

  const pickSource = (type: CourierDraft['sourceType']) =>
    setDraft(d => ({ ...d, sourceType: type, shipmentId: '', salesOrderId: '', sourceNumber: '' }));

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      size='lg'
      title={t('courier.form.title')}
      description={
        config.data
          ? t('courier.form.description', { provider: providerLabel(t, config.data.provider), price: price ?? '' })
          : t('courier.form.descriptionPlain')
      }
      submitLabel={t('courier.form.submit')}
      onSubmit={() => void submit()}
      submitting={create.isPending}
      error={banner ? { title: banner.title, description: banner.description } : null}
    >
      <fieldset className='grid gap-2' data-testid='courier-source'>
        <legend className='type-body-strong'>{t('courier.form.source')}</legend>
        {fixedSource ? (
          <p className='type-body' data-testid='courier-source-fixed'>
            {sourceLabel ?? t(`courier.source.${draft.sourceType}`)}
          </p>
        ) : (
          <>
            <RadioGroup value={draft.sourceType} onValueChange={v => pickSource(v as CourierDraft['sourceType'])} aria-label={t('courier.form.source')}>
              {SOURCES.map(source => (
                <label key={source} className='type-body flex items-center gap-2'>
                  <RadioGroupItem value={source} aria-label={t(`courier.source.${source}`)} />
                  {t(`courier.source.${source}`)}
                </label>
              ))}
            </RadioGroup>
            {draft.sourceType === 'SALES_ORDER' ? (
              <SalesOrderPicker draft={draft} setDraft={setDraft} error={submitted && errors.source ? t('courier.form.errors.sourceMissing') : undefined} />
            ) : null}
            {draft.sourceType === 'ORDER' ? (
              <PoolShipmentPicker draft={draft} setDraft={setDraft} error={submitted && errors.source ? t('courier.form.errors.sourceMissing') : undefined} />
            ) : null}
          </>
        )}
      </fieldset>

      <fieldset className='grid gap-2'>
        <legend className='type-body-strong'>{t('courier.form.service')}</legend>
        <RadioGroup
          value={draft.service}
          onValueChange={v => set('service', v as CourierDraft['service'])}
          aria-label={t('courier.form.service')}
          className='grid-cols-2'
        >
          {(['LOCKER', 'COURIER'] as const).map(service => (
            <label key={service} className='type-body flex items-center gap-2'>
              <RadioGroupItem value={service} aria-label={t(`courier.service.${service}`)} />
              {t(`courier.service.${service}`)}
            </label>
          ))}
        </RadioGroup>
      </fieldset>

      <div className='grid gap-4 sm:grid-cols-2'>
        <fieldset className='grid gap-2'>
          <legend className='type-body-strong'>{t('courier.form.size')}</legend>
          <RadioGroup value={draft.parcelSize} onValueChange={v => set('parcelSize', v as ParcelSize)} aria-label={t('courier.form.size')}>
            {SIZES.map(size => (
              <label key={size} className='type-body flex items-center gap-2'>
                <RadioGroupItem value={size} aria-label={t('courier.form.sizeOption', { size, dims: PARCEL_DIMENSIONS_CM[size] })} />
                {t('courier.form.sizeOption', { size, dims: PARCEL_DIMENSIONS_CM[size] })}
              </label>
            ))}
          </RadioGroup>
          {err('parcelSize') ? <p className='type-caption text-destructive'>{err('parcelSize')}</p> : null}
        </fieldset>
        <Field
          label={t('courier.form.weight')}
          required
          hint={t('courier.form.weightHint', { min: WEIGHT_GRAMS.min / 1000, max: WEIGHT_GRAMS.max / 1000 })}
          error={err('weightKg')}
        >
          <Input value={draft.weightKg} onChange={e => set('weightKg', e.target.value)} inputMode='decimal' suffix='kg' className='text-right tabular-nums' />
        </Field>
      </div>

      <fieldset className='grid gap-4 sm:grid-cols-2'>
        <legend className='type-body-strong mb-2'>{t('courier.form.receiver')}</legend>
        <Field label={t('courier.form.firstName')} required error={err('firstName')}>
          <Input value={draft.firstName} onChange={e => set('firstName', e.target.value)} maxLength={60} autoComplete='off' />
        </Field>
        <Field label={t('courier.form.lastName')} required error={err('lastName')}>
          <Input value={draft.lastName} onChange={e => set('lastName', e.target.value)} maxLength={60} autoComplete='off' />
        </Field>
        <Field label={t('courier.form.companyName')} error={err('companyName')} className='sm:col-span-2'>
          <Input value={draft.companyName} onChange={e => set('companyName', e.target.value)} maxLength={100} autoComplete='off' />
        </Field>
        <Field label={t('courier.form.email')} required error={err('email')}>
          <Input type='email' value={draft.email} onChange={e => set('email', e.target.value)} maxLength={120} autoComplete='off' />
        </Field>
        <Field label={t('courier.form.phone')} required hint={t('courier.form.phoneHint')} error={err('phone')}>
          <Input type='tel' value={draft.phone} onChange={e => set('phone', e.target.value)} maxLength={20} autoComplete='off' />
        </Field>
      </fieldset>

      {draft.service === 'LOCKER' ? (
        <Field label={t('courier.form.lockerCode')} required hint={t('courier.form.lockerHint')} error={err('lockerCode')}>
          <Input
            value={draft.lockerCode}
            onChange={e => set('lockerCode', e.target.value.toUpperCase().replace(/\s/g, ''))}
            maxLength={16}
            autoComplete='off'
            className='uppercase'
          />
        </Field>
      ) : (
        <fieldset className='grid gap-4 sm:grid-cols-2'>
          <legend className='type-body-strong mb-2'>{t('courier.form.address')}</legend>
          <Field label={t('courier.form.street')} required error={err('street')}>
            <Input value={draft.street} onChange={e => set('street', e.target.value)} maxLength={120} autoComplete='off' />
          </Field>
          <Field label={t('courier.form.buildingNumber')} required error={err('buildingNumber')}>
            <Input value={draft.buildingNumber} onChange={e => set('buildingNumber', e.target.value)} maxLength={20} autoComplete='off' />
          </Field>
          <Field label={t('courier.form.postCode')} required hint={t('courier.form.postCodeHint')} error={err('postCode')}>
            <Input value={draft.postCode} onChange={e => set('postCode', e.target.value)} maxLength={6} autoComplete='off' />
          </Field>
          <Field label={t('courier.form.city')} required error={err('city')}>
            <Input value={draft.city} onChange={e => set('city', e.target.value)} maxLength={80} autoComplete='off' />
          </Field>
        </fieldset>
      )}

      <div className='grid gap-4 sm:grid-cols-2'>
        <Field label={t('courier.form.reference')} hint={t('courier.form.referenceHint')} error={err('reference')}>
          <Input value={draft.reference} onChange={e => set('reference', e.target.value)} maxLength={100} autoComplete='off' />
        </Field>
        <Field label={t('courier.form.comments')} error={err('comments')}>
          <Textarea value={draft.comments} onChange={e => set('comments', e.target.value)} maxLength={200} rows={2} />
        </Field>
      </div>
    </FormDialog>
  );
}
