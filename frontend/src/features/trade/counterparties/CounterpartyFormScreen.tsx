import { Link, useNavigate } from '@tanstack/react-router';
import { Check, DatabaseZap, Search } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { isApiError } from '@/api/http';
import {
  normalizeNip,
  useCounterpartyQuery,
  usePriceListQuery,
  usePriceListsQuery,
  useRegistryLookup,
  useSaveCounterparty,
  type CounterpartyInput,
  type CounterpartyView,
  type RegistryLookupView,
} from '@/api/trade';
import { Notice } from '@/components/feedback/Notice';
import { Field } from '@/components/forms/FormField';
import { Section } from '@/components/layout/Section';
import { BackLink } from '@/components/navigation/BackLink';
import { toast } from '@/components/overlays/toast';
import { Button } from '@/components/ui/button';
import { Checkbox } from '@/components/ui/checkbox';
import { Input } from '@/components/ui/input';
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select';
import { Textarea } from '@/components/ui/textarea';
import { DetailPage } from '@/patterns/DetailPage';

import { parseDecimal } from '../../warehouse/documents/form-model';
import { useTradeError } from '../trade-errors';
import { TRADE_PATHS, useTradeAccess } from '../TradeAccess';

export interface CounterpartyFormScreenProps {
  /** Edit this counterparty; absent = a new one. */
  counterpartyId?: string;
  /** Called with the saved counterparty instead of opening its card. */
  onSaved?: (saved: CounterpartyView) => void;
  /** Called by "Anuluj" of an embedded form (the card); the standalone screen goes back to the list. */
  onCancel?: () => void;
}

interface FormState {
  name: string;
  shortName: string;
  nip: string;
  regon: string;
  krs: string;
  street: string;
  postalCode: string;
  city: string;
  country: string;
  email: string;
  phone: string;
  isCustomer: boolean;
  isSupplier: boolean;
  paymentTermDays: string;
  discountPct: string;
  priceListId: string;
  note: string;
}

const EMPTY: FormState = {
  name: '',
  shortName: '',
  nip: '',
  regon: '',
  krs: '',
  street: '',
  postalCode: '',
  city: '',
  country: 'PL',
  email: '',
  phone: '',
  isCustomer: true,
  isSupplier: false,
  paymentTermDays: '14',
  discountPct: '',
  priceListId: '',
  note: '',
};

const NO_LIST = '__none__';

const fromView = (c: CounterpartyView): FormState => ({
  name: c.name,
  shortName: c.shortName ?? '',
  nip: c.nip ?? '',
  regon: c.regon ?? '',
  krs: c.krs ?? '',
  street: c.street ?? '',
  postalCode: c.postalCode ?? '',
  city: c.city ?? '',
  country: c.country ?? 'PL',
  email: c.email ?? '',
  phone: c.phone ?? '',
  isCustomer: c.isCustomer,
  isSupplier: c.isSupplier,
  paymentTermDays: String(c.paymentTermDays),
  discountPct: c.discountPct == null ? '' : String(c.discountPct).replace('.', ','),
  priceListId: c.priceListId ?? '',
  note: c.note ?? '',
});

/** SCR-T02 Kontrahent — formularz (new, or the edit mode of the card). */
export function CounterpartyFormScreen({ counterpartyId, onSaved, onCancel }: CounterpartyFormScreenProps) {
  const { t } = useTranslation();
  const query = useCounterpartyQuery(counterpartyId);
  const back = (
    <BackLink to={TRADE_PATHS.counterparties} variant='link'>
      {t('trade.counterparties.back')}
    </BackLink>
  );

  if (counterpartyId && !query.data) {
    return (
      <DetailPage
        header={{ eyebrow: back, title: t('trade.counterparties.form.titleEdit') }}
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
  return (
    <CounterpartyForm
      key={counterpartyId ?? 'new'}
      counterparty={query.data ?? null}
      back={back}
      onSaved={onSaved}
      onCancel={onCancel}
    />
  );
}

function CounterpartyForm({
  counterparty,
  back,
  onSaved,
  onCancel,
}: {
  counterparty: CounterpartyView | null;
  back: React.ReactNode;
  onSaved?: (saved: CounterpartyView) => void;
  onCancel?: () => void;
}) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const { canManageCounterparties, canSeePrices } = useTradeAccess();
  const save = useSaveCounterparty();
  const lookup = useRegistryLookup();
  const toError = useTradeError();
  const priceLists = usePriceListsQuery({ status: 'ACTIVE', size: 100 }, { enabled: canSeePrices });
  const [form, setForm] = React.useState<FormState>(counterparty ? fromView(counterparty) : EMPTY);
  // The list the counterparty has stays selectable by NAME even when it left the active ones.
  const listIsActive = (priceLists.data?.content ?? []).some(l => l.id === form.priceListId);
  const keptList = usePriceListQuery(canSeePrices && form.priceListId && !listIsActive ? form.priceListId : undefined);
  const [submitted, setSubmitted] = React.useState(false);
  const [result, setResult] = React.useState<RegistryLookupView | null>(null);

  const set = <K extends keyof FormState>(key: K, value: FormState[K]) =>
    setForm(prev => ({ ...prev, [key]: value }));

  // A supplier-only counterparty has no discount and no price list: the fields are not shown and not sent.
  const customer = form.isCustomer;
  const required = t('trade.counterparties.form.required');
  const clientErrors = {
    name: form.name.trim() === '' ? required : undefined,
    kind: !form.isCustomer && !form.isSupplier ? t('trade.counterparties.form.kindRequired') : undefined,
    paymentTermDays:
      form.paymentTermDays.trim() !== '' && !/^\d{1,4}$/.test(form.paymentTermDays.trim())
        ? t('trade.counterparties.form.daysInvalid')
        : undefined,
    discountPct: (() => {
      if (!customer || form.discountPct.trim() === '') return undefined;
      const value = parseDecimal(form.discountPct);
      return value === null || value < 0 || value > 100
        ? t('trade.counterparties.form.discountInvalid')
        : undefined;
    })(),
  };

  // 422 COUNTERPARTY_NIP_INVALID / 409 COUNTERPARTY_NIP_EXISTS decorate the NIP field, from a save or a lookup.
  const nipCode = [save.error, lookup.error].map(e => (isApiError(e) ? e.code : null)).find(
    code => code === 'COUNTERPARTY_NIP_INVALID' || code === 'COUNTERPARTY_NIP_EXISTS'
  );
  const nipError =
    nipCode === 'COUNTERPARTY_NIP_INVALID'
      ? t('trade.counterparties.form.nipInvalid')
      : nipCode === 'COUNTERPARTY_NIP_EXISTS'
        ? t('trade.counterparties.form.nipExists')
        : undefined;
  const operationError = [save.error, lookup.error].find(
    e => e && !(isApiError(e) && (e.code === 'COUNTERPARTY_NIP_INVALID' || e.code === 'COUNTERPARTY_NIP_EXISTS'))
  );
  const banner = operationError ? toError(operationError) : null;

  const runLookup = () => {
    save.reset();
    lookup.mutate(form.nip, {
      onSuccess: found => {
        setResult(found);
        if (found.result !== 'FOUND') return;
        setForm(prev => ({
          ...prev,
          nip: normalizeNip(prev.nip) ?? prev.nip,
          name: found.name ?? prev.name,
          street: found.street ?? prev.street,
          postalCode: found.postalCode ?? prev.postalCode,
          city: found.city ?? prev.city,
          regon: found.regon ?? prev.regon,
          krs: found.krs ?? prev.krs,
        }));
      },
    });
  };

  const text = (value: string) => value.trim() || null;
  const submit = (event: React.FormEvent) => {
    event.preventDefault();
    setSubmitted(true);
    lookup.reset();
    if (Object.values(clientErrors).some(Boolean)) return;
    const body: CounterpartyInput & { id?: string } = {
      id: counterparty?.id,
      name: form.name.trim(),
      shortName: text(form.shortName),
      nip: text(form.nip),
      regon: text(form.regon),
      krs: text(form.krs),
      street: text(form.street),
      postalCode: text(form.postalCode),
      city: text(form.city),
      country: form.country.trim().toUpperCase() || 'PL',
      email: text(form.email),
      phone: text(form.phone),
      isCustomer: form.isCustomer,
      isSupplier: form.isSupplier,
      paymentTermDays: form.paymentTermDays.trim() === '' ? null : Number(form.paymentTermDays),
      discountPct: customer && form.discountPct.trim() !== '' ? parseDecimal(form.discountPct) : null,
      priceListId: customer ? form.priceListId || null : null,
      note: text(form.note),
    };
    save.mutate(body, {
      onSuccess: saved => {
        toast.success(t('trade.counterparties.form.saved', { name: saved.name }));
        if (onSaved) onSaved(saved);
        else void navigate({ to: TRADE_PATHS.counterparty(saved.id) });
      },
    });
  };

  const shown = (key: keyof typeof clientErrors) => (submitted ? clientErrors[key] : undefined);
  const lookupBusy = lookup.isPending;

  return (
    <DetailPage
      header={{
        eyebrow: back,
        title: counterparty
          ? t('trade.counterparties.form.titleEdit')
          : t('trade.counterparties.form.titleNew'),
        subtitle: counterparty
          ? counterparty.name
          : t('trade.counterparties.form.subtitleNew'),
        actions: canManageCounterparties ? (
          <>
            <Button
              type='button'
              variant='outline'
              onClick={onCancel ?? (() => void navigate({ to: TRADE_PATHS.counterparties }))}
            >
              {t('trade.counterparties.form.cancel')}
            </Button>
            <Button type='submit' form='counterparty-form' loading={save.isPending}>
              <Check aria-hidden />
              {t('trade.counterparties.form.save')}
            </Button>
          </>
        ) : undefined,
      }}
      above={
        <>
          {!canManageCounterparties ? (
            <Notice tone='warning' layout='banner' title={t('trade.counterparties.form.noAccess.title')}>
              {t('trade.counterparties.form.noAccess.text')}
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
      <form id='counterparty-form' onSubmit={submit} noValidate className='flex min-w-0 flex-col gap-5'>
        <Section
          title={t('trade.counterparties.form.registry.title')}
          description={t('trade.counterparties.form.registry.description')}
        >
          <div className='grid gap-4 sm:grid-cols-[minmax(0,16rem)_auto] sm:items-end'>
            <Field
              label={t('trade.counterparties.form.nip')}
              error={nipError}
              hint={t('trade.counterparties.form.nipHint')}
            >
              <Input
                value={form.nip}
                onChange={e => {
                  set('nip', e.target.value);
                  // an error about the NIP belongs to the value that was typed: editing it clears the error
                  if (nipCode) {
                    save.reset();
                    lookup.reset();
                  }
                }}
                inputMode='numeric'
                className='font-mono'
                maxLength={20}
              />
            </Field>
            <Button
              type='button'
              variant='outline'
              onClick={runLookup}
              loading={lookupBusy}
              disabled={form.nip.trim() === '' || !canManageCounterparties}
              className='sm:mb-[1.375rem]'
            >
              <Search aria-hidden />
              {t('trade.counterparties.form.registry.fetch')}
            </Button>
          </div>
          {result ? <RegistryNotice result={result} /> : null}
        </Section>

        <Section title={t('trade.counterparties.form.company')}>
          <div className='grid gap-4 sm:grid-cols-2'>
            <Field label={t('trade.counterparties.form.name')} required error={shown('name')} className='sm:col-span-2'>
              <Input value={form.name} onChange={e => set('name', e.target.value)} maxLength={255} />
            </Field>
            <Field label={t('trade.counterparties.form.shortName')}>
              <Input value={form.shortName} onChange={e => set('shortName', e.target.value)} maxLength={120} />
            </Field>
            <div className='grid grid-cols-2 gap-4'>
              <Field label={t('trade.counterparties.form.regon')}>
                <Input
                  value={form.regon}
                  onChange={e => set('regon', e.target.value)}
                  inputMode='numeric'
                  className='font-mono'
                  maxLength={14}
                />
              </Field>
              <Field label={t('trade.counterparties.form.krs')}>
                <Input
                  value={form.krs}
                  onChange={e => set('krs', e.target.value)}
                  inputMode='numeric'
                  className='font-mono'
                  maxLength={10}
                />
              </Field>
            </div>
            <Field label={t('trade.counterparties.form.street')} className='sm:col-span-2'>
              <Input value={form.street} onChange={e => set('street', e.target.value)} maxLength={255} />
            </Field>
            <div className='grid grid-cols-[8rem_minmax(0,1fr)] gap-4 sm:col-span-2'>
              <Field label={t('trade.counterparties.form.postalCode')}>
                <Input value={form.postalCode} onChange={e => set('postalCode', e.target.value)} maxLength={16} />
              </Field>
              <Field label={t('trade.counterparties.form.city')}>
                <Input value={form.city} onChange={e => set('city', e.target.value)} maxLength={120} />
              </Field>
            </div>
            <Field label={t('trade.counterparties.form.country')} hint={t('trade.counterparties.form.countryHint')}>
              <Input
                value={form.country}
                onChange={e => set('country', e.target.value.toUpperCase())}
                maxLength={2}
                className='w-20 font-mono'
              />
            </Field>
            <div className='grid gap-4 sm:grid-cols-2'>
              <Field label={t('trade.counterparties.form.email')}>
                <Input type='email' value={form.email} onChange={e => set('email', e.target.value)} maxLength={255} />
              </Field>
              <Field label={t('trade.counterparties.form.phone')}>
                <Input value={form.phone} onChange={e => set('phone', e.target.value)} maxLength={40} />
              </Field>
            </div>
          </div>
        </Section>

        <Section title={t('trade.counterparties.form.terms')}>
          <div className='grid gap-4 sm:grid-cols-2'>
            <fieldset className='grid gap-2 sm:col-span-2'>
              <legend className='type-body-strong mb-1'>{t('trade.counterparties.form.roles')}</legend>
              <RoleCheckbox
                label={t('trade.kind.CUSTOMER')}
                checked={form.isCustomer}
                onChange={checked => set('isCustomer', checked)}
              />
              <RoleCheckbox
                label={t('trade.kind.SUPPLIER')}
                checked={form.isSupplier}
                onChange={checked => set('isSupplier', checked)}
              />
              {shown('kind') ? (
                <p role='alert' className='type-caption text-destructive'>
                  {shown('kind')}
                </p>
              ) : null}
            </fieldset>
            <Field label={t('trade.counterparties.form.paymentTermDays')} error={shown('paymentTermDays')}>
              <Input
                value={form.paymentTermDays}
                onChange={e => set('paymentTermDays', e.target.value)}
                inputMode='numeric'
                suffix={t('trade.counterparties.form.daysSuffix')}
              />
            </Field>
            {customer ? (
              <Field
                label={t('trade.counterparties.form.discountPct')}
                error={shown('discountPct')}
                hint={t('trade.counterparties.form.discountHint')}
              >
                <Input
                  value={form.discountPct}
                  onChange={e => set('discountPct', e.target.value)}
                  inputMode='decimal'
                  suffix='%'
                />
              </Field>
            ) : null}
            {customer && canSeePrices ? (
              <Field label={t('trade.counterparties.form.priceList')} hint={t('trade.counterparties.form.priceListHint')}>
                <Select
                  value={form.priceListId || NO_LIST}
                  onValueChange={value => set('priceListId', value === NO_LIST ? '' : value)}
                >
                  <SelectTrigger className='w-full min-w-0' aria-label={t('trade.counterparties.form.priceList')}>
                    <SelectValue />
                  </SelectTrigger>
                  <SelectContent>
                    <SelectItem value={NO_LIST}>{t('trade.counterparties.form.noPriceList')}</SelectItem>
                    {/* the list the counterparty has stays selectable even when it left the active ones */}
                    {form.priceListId && !listIsActive ? (
                      <SelectItem value={form.priceListId}>
                        {keptList.data
                          ? t('trade.counterparties.form.archivedList', { name: keptList.data.name })
                          : '…'}
                      </SelectItem>
                    ) : null}
                    {(priceLists.data?.content ?? []).map(l => (
                      <SelectItem key={l.id} value={l.id}>
                        {l.name}
                      </SelectItem>
                    ))}
                  </SelectContent>
                </Select>
              </Field>
            ) : null}
            <Field label={t('trade.counterparties.form.note')} className='sm:col-span-2'>
              <Textarea value={form.note} onChange={e => set('note', e.target.value)} rows={3} maxLength={2000} />
            </Field>
          </div>
        </Section>
      </form>
    </DetailPage>
  );
}

function RoleCheckbox({
  label,
  checked,
  onChange,
}: {
  label: string;
  checked: boolean;
  onChange: (checked: boolean) => void;
}) {
  const id = React.useId();
  return (
    <div className='flex items-center gap-2'>
      <Checkbox id={id} checked={checked} onCheckedChange={value => onChange(value === true)} />
      <label htmlFor={id} className='type-body'>
        {label}
      </label>
    </div>
  );
}

/**
 * The three situations of a registry lookup, each said differently: no registry answered (type the data by hand),
 * the entity is closed (warn, saving stays allowed), and test data (MOCK mode of the server). Plus "nothing found"
 * and "already in the directory".
 */
export function RegistryNotice({ result }: { result: RegistryLookupView }) {
  const { t } = useTranslation();
  return (
    <div className='mt-4 flex flex-col gap-3' data-testid='registry-result'>
      {result.warning === 'REGISTRY_UNAVAILABLE' ? (
        <Notice tone='warning' title={t('trade.counterparties.form.registry.unavailable.title')} role='status'>
          {t('trade.counterparties.form.registry.unavailable.text')}
        </Notice>
      ) : null}
      {result.warning === 'ENTITY_INACTIVE' ? (
        <Notice tone='warning' title={t('trade.counterparties.form.registry.inactive.title')} role='status'>
          {t('trade.counterparties.form.registry.inactive.text')}
        </Notice>
      ) : null}
      {result.result === 'NOT_FOUND' ? (
        <Notice tone='info' title={t('trade.counterparties.form.registry.notFound.title')} role='status'>
          {t('trade.counterparties.form.registry.notFound.text')}
        </Notice>
      ) : null}
      {result.alreadyInDirectory && result.existingCounterpartyId ? (
        <Notice tone='info' title={t('trade.counterparties.form.registry.inDirectory.title')} role='status'>
          {t('trade.counterparties.form.registry.inDirectory.text')}{' '}
          <Link to={TRADE_PATHS.counterparty(result.existingCounterpartyId)} className='font-medium text-primary hover:underline'>
            {t('trade.counterparties.actions.open')}
          </Link>
        </Notice>
      ) : null}
      {result.result === 'FOUND' ? (
        <p className='type-caption flex items-center gap-1.5 text-muted-foreground' role='status'>
          <DatabaseZap aria-hidden className='size-3.5' />
          {t('trade.counterparties.form.registry.filled')}
          {result.mode === 'MOCK' ? (
            <span data-testid='registry-mock' className='rounded-sm bg-muted px-1.5 py-0.5'>
              {t('trade.counterparties.form.registry.mock')}
            </span>
          ) : null}
        </p>
      ) : null}
    </div>
  );
}
