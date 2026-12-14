import { Link } from '@tanstack/react-router';
import { createColumnHelper } from '@tanstack/react-table';
import {
  Check,
  MapPin,
  MapPinned,
  Pencil,
  Plus,
  Star,
  TriangleAlert,
  Truck,
  Warehouse,
} from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import {
  ADDRESS_WINDOWS,
  useCompanyAddressesQuery,
  useGeocodeAddressMutation,
  useSaveAddressMutation,
  useSetDefaultAddressMutation,
  type CompanyAddress,
} from '@/api/company';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { DataTable } from '@/components/data/DataTable';
import { ActionsCell, TextCell } from '@/components/data/DataTableCells';
import { MapPanel } from '@/components/domain/logistics';
import { EmptyState } from '@/components/feedback/EmptyState';
import { InfoNote, Notice } from '@/components/feedback/Notice';
import { Field } from '@/components/forms';
import { PageHeader } from '@/components/layout/PageHeader';
import { Section } from '@/components/layout/Section';
import { FormDialog } from '@/components/overlays/FormDialog';
import { toast } from '@/components/overlays/toast';
import { useUrlDialog } from '@/components/overlays/useUrlDialog';
import { StatusChip } from '@/components/status';
import { Button } from '@/components/ui/button';
import { buttonVariants } from '@/components/ui/button-variants';
import { Input } from '@/components/ui/input';
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from '@/components/ui/select';
import { useCan } from '@/lib/access';
import { DetailPage } from '@/patterns';

import { CheckRow, companyError } from '../common';

const column = createColumnHelper<CompanyAddress>();
const addressLine = (a: Pick<CompanyAddress, 'street' | 'postalCode' | 'city'>) => `${a.street}, ${a.postalCode} ${a.city}`;

/** SCR-805 Lokalizacje (`/company/locations`, OWN BUY WSV) with DLG-807 Adres dostawy. */
export function LocationsScreen() {
  const { t } = useTranslation();
  const query = useCompanyAddressesQuery();
  const dialog = useUrlDialog('DLG-807');
  const setDefault = useSetDefaultAddressMutation();
  const canOpenWarehouses = useCan('route:/supplier/inventory/map');
  const [editing, setEditing] = React.useState<CompanyAddress | 'new' | null>(null);
  const [selectedId, setSelectedId] = React.useState<string | null>(null);
  const addresses = React.useMemo(() => query.data ?? [], [query.data]);
  const missing = addresses.filter((a) => !a.geo);
  const selected = addresses.find((a) => a.id === selectedId) ?? addresses.find((a) => a.geo) ?? addresses[0];

  const open = React.useCallback(
    (address: CompanyAddress | 'new') => {
      setEditing(address);
      dialog.openDialog();
    },
    [dialog]
  );
  // Deep link `?dialog=DLG-807` opens the address that still needs its pin (the Figma frame), else a new one.
  const dialogAddress = editing === 'new' ? null : (editing ?? missing[0] ?? null);

  const { mutate: makeDefault } = setDefault;
  const columns = React.useMemo<DataTableColumn<CompanyAddress>[]>(
    () => [
      column.accessor('name', {
        header: t('company.locations.columns.name'),
        cell: (info) => <TextCell className='md:max-w-28' title={info.getValue()}>{info.getValue()}</TextCell>,
        enableSorting: false,
        meta: { mobile: 'title' },
      }),
      column.display({
        id: 'address',
        header: t('company.locations.columns.address'),
        cell: (info) => <TextCell className='md:max-w-32' title={addressLine(info.row.original)}>{addressLine(info.row.original)}</TextCell>,
        enableSorting: false,
        meta: { mobile: 'subtitle', label: t('company.locations.columns.address') },
      }),
      column.accessor('window', {
        header: t('company.locations.columns.windows'),
        cell: (info) => <TextCell className='md:max-w-24' title={t(`company.locations.windows.${info.getValue()}`)}>{t(`company.locations.windows.${info.getValue()}`)}</TextCell>,
        enableSorting: false,
      }),
      column.accessor('kind', {
        header: t('company.locations.columns.type'),
        cell: (info) =>
          info.getValue() === 'DEFAULT' ? (
            <StatusChip tone='success' icon={Check} label={t('company.locations.kind.DEFAULT')} />
          ) : (
            <StatusChip tone='neutral' icon={Truck} label={t('company.locations.kind.DELIVERY')} />
          ),
        enableSorting: false,
        meta: { type: 'status', width: '108px' },
      }),
      column.display({
        id: 'geo',
        header: t('company.locations.columns.geocoding'),
        cell: (info) =>
          info.row.original.geo ? (
            <StatusChip tone='success' icon={MapPin} label={t('company.locations.geo.ok')} data-geo='ok' />
          ) : (
            <StatusChip tone='warning' icon={TriangleAlert} label={t('company.locations.geo.missing')} data-geo='missing' />
          ),
        enableSorting: false,
        meta: { type: 'status', mobile: 'trailing', label: t('company.locations.columns.geocoding') },
      }),
      column.display({
        id: 'actions',
        header: () => <span className='sr-only'>{t('components.dataTable.rowActions')}</span>,
        cell: (info) => {
          const address = info.row.original;
          return (
            <ActionsCell
              actions={[
                { label: t('company.locations.actions.edit'), icon: Pencil, onSelect: () => open(address) },
                { label: t('company.locations.actions.showOnMap'), icon: MapPinned, disabled: !address.geo, onSelect: () => setSelectedId(address.id) },
                {
                  label: t('company.locations.actions.setDefault'),
                  icon: Star,
                  disabled: address.kind === 'DEFAULT' || !address.geo,
                  onSelect: () => makeDefault(address.id, { onSuccess: () => toast.success(t('company.locations.defaultSet')) }),
                },
              ]}
            />
          );
        },
        enableSorting: false,
        meta: { type: 'actions', width: '56px', mobile: 'hidden', label: t('components.dataTable.rowActions') },
      }),
    ],
    [makeDefault, open, t]
  );

  const header = {
    title: t('company.locations.title'),
    subtitle: t('company.locations.subtitle'),
    actions: (
      <>
        {canOpenWarehouses ? (
          <Link to='/supplier/inventory/map' search={{} as never} className={buttonVariants({ variant: 'outline' })}>
            <Warehouse aria-hidden />
            {t('company.locations.warehouses')}
          </Link>
        ) : null}
        <Button onClick={() => open('new')}>
          <Plus aria-hidden />
          {t('company.locations.add')}
        </Button>
      </>
    ),
  };
  const addressDialog = <AddressDialog open={dialog.open} onOpenChange={dialog.onOpenChange} address={dialogAddress} />;

  if (query.isSuccess && addresses.length === 0) {
    return (
      <div className='flex min-w-0 flex-col gap-6'>
        <PageHeader type='list' {...header} />
        <EmptyState size='page' title={t('company.locations.emptyTitle')} />
        {addressDialog}
      </div>
    );
  }

  return (
    <>
      <DetailPage
        header={header}
        state={query.isError ? { type: 'error', title: t('company.locations.loadError'), onRetry: () => void query.refetch() } : query.isLoading ? { type: 'loading' } : null}
        above={
          missing.length > 0 ? (
            <Notice
              tone='warning'
              title={t('company.locations.geoAlert.title', { count: missing.length })}
              action={
                <Button variant='outline' size='sm' onClick={() => open(missing[0]!)}>
                  {t('company.locations.geoAlert.action')}
                </Button>
              }
            >
              {t('company.locations.geoAlert.text', { name: missing[0]!.name })}
            </Notice>
          ) : null
        }
        layoutClassName='lg:grid-cols-[minmax(0,1fr)_380px]'
        aside={
          <Section title={t('company.locations.map.title')} description={selected ? `${selected.name} · ${addressLine(selected)}` : undefined}>
            {selected?.geo ? (
              <MapPanel
                mode='single'
                height={300}
                label={t('company.locations.map.label', { name: selected.name })}
                delivery={{
                  path: [],
                  destination: {
                    ...selected.geo,
                    name: selected.name,
                    title: selected.name,
                    eta: t(`company.locations.windows.${selected.window}`),
                    detail: t('company.locations.map.window', { window: t(`company.locations.windows.${selected.window}`) }),
                  },
                }}
              />
            ) : (
              <InfoNote icon={MapPin}>{t('company.locations.map.noGeo')}</InfoNote>
            )}
          </Section>
        }
      >
        <DataTable
          label={t('company.locations.tableLabel')}
          columns={columns}
          data={addresses}
          getRowId={(row) => row.id}
          onRowClick={(row) => (row.geo ? setSelectedId(row.id) : open(row))}
        />
      </DetailPage>
      {addressDialog}
    </>
  );
}

interface AddressForm {
  name: string;
  street: string;
  postalCode: string;
  city: string;
  contact: string;
  window: string;
  liftRequired: boolean;
  geo: CompanyAddress['geo'];
}

const EMPTY_FORM: AddressForm = { name: '', street: '', postalCode: '', city: '', contact: '', window: ADDRESS_WINDOWS[0], liftRequired: false, geo: null };

/** DLG-807 Adres dostawy — create / edit; the pin must be set before saving (422 GEO_MISSING). */
function AddressDialog({ open, onOpenChange, address }: { open: boolean; onOpenChange: (open: boolean) => void; address: CompanyAddress | null }) {
  const { t } = useTranslation();
  const save = useSaveAddressMutation();
  const geocode = useGeocodeAddressMutation();
  const [form, setForm] = React.useState<AddressForm>(EMPTY_FORM);
  const [errors, setErrors] = React.useState<Partial<Record<'name' | 'street' | 'postalCode' | 'city', string>>>({});
  const [pinNotFound, setPinNotFound] = React.useState(false);
  const { reset } = save;

  React.useEffect(() => {
    if (!open) return;
    setForm(address ? { name: address.name, street: address.street, postalCode: address.postalCode, city: address.city, contact: address.contact, window: address.window, liftRequired: address.liftRequired, geo: address.geo } : EMPTY_FORM);
    setErrors({});
    setPinNotFound(false);
    reset();
  }, [open, address, reset]);

  const set = <K extends keyof AddressForm>(key: K, value: AddressForm[K]) => {
    setForm((prev) => ({ ...prev, [key]: value }));
    setErrors((prev) => ({ ...prev, [key]: undefined }));
  };

  const setPin = () => {
    setPinNotFound(false);
    geocode.mutate(
      { city: form.city, street: form.street },
      {
        onSuccess: (geo) => {
          if (!geo) {
            setPinNotFound(true);
            return;
          }
          set('geo', geo);
          if (save.isError) reset();
        },
      }
    );
  };

  const submit = () => {
    const required = t('company.locations.dialog.validation.required');
    const next = {
      name: form.name.trim() ? undefined : required,
      street: form.street.trim() ? undefined : required,
      city: form.city.trim() ? undefined : required,
      postalCode: /^\d{2}-\d{3}$/.test(form.postalCode.trim()) ? undefined : t('company.locations.dialog.validation.postalCode'),
    };
    setErrors(next);
    if (Object.values(next).some(Boolean)) return;
    save.mutate(
      { ...form, id: address?.id },
      {
        onSuccess: () => {
          toast.success(t('company.locations.dialog.saved'));
          onOpenChange(false);
        },
      }
    );
  };

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      size='lg'
      title={t(address ? 'company.locations.dialog.title' : 'company.locations.dialog.titleNew')}
      description={address?.name}
      submitLabel={
        <>
          <Check aria-hidden />
          {t('company.locations.dialog.submit')}
        </>
      }
      submitting={save.isPending}
      error={companyError(t, save.error)}
      onSubmit={submit}
    >
      <div className='grid gap-6 md:grid-cols-[minmax(0,1fr)_300px]'>
        <div className='grid content-start gap-4 sm:grid-cols-2'>
          <Field label={t('company.locations.dialog.name')} required error={errors.name}>
            <Input value={form.name} onChange={(e) => set('name', e.target.value)} />
          </Field>
          <Field label={t('company.locations.dialog.street')} required error={errors.street}>
            <Input value={form.street} autoComplete='address-line1' onChange={(e) => set('street', e.target.value)} />
          </Field>
          <Field label={t('company.locations.dialog.postalCode')} required error={errors.postalCode}>
            <Input value={form.postalCode} inputMode='numeric' autoComplete='postal-code' placeholder='00-000' onChange={(e) => set('postalCode', e.target.value)} />
          </Field>
          <Field label={t('company.locations.dialog.city')} required error={errors.city}>
            <Input value={form.city} autoComplete='address-level2' onChange={(e) => set('city', e.target.value)} />
          </Field>
          <Field label={t('company.locations.dialog.contact')} className='sm:col-span-2'>
            <Input value={form.contact} onChange={(e) => set('contact', e.target.value)} />
          </Field>
          <Field label={t('company.locations.dialog.windows')} className='sm:col-span-2'>
            <Select value={form.window} onValueChange={(value) => set('window', value)}>
              <SelectTrigger className='w-full sm:w-60'>
                <SelectValue />
              </SelectTrigger>
              <SelectContent>
                {ADDRESS_WINDOWS.map((id) => (
                  <SelectItem key={id} value={id}>
                    {t(`company.locations.windows.${id}`)}
                  </SelectItem>
                ))}
              </SelectContent>
            </Select>
          </Field>
          <div className='sm:col-span-2'>
            <CheckRow checked={form.liftRequired} onCheckedChange={(checked) => set('liftRequired', checked)} label={t('company.locations.dialog.lift')} />
          </div>
        </div>
        <div className='flex min-w-0 flex-col gap-3'>
          {form.geo ? (
            <MapPanel
              mode='single'
              height={220}
              label={t('company.locations.dialog.mapLabel')}
              delivery={{
                path: [],
                destination: { ...form.geo, name: form.name || t('company.locations.dialog.title'), title: form.name || t('company.locations.dialog.title'), eta: '', detail: `${form.street}, ${form.city}` },
              }}
            />
          ) : (
            <div data-slot='pin-empty' className='flex h-[220px] flex-col items-center justify-center gap-2 rounded-lg border border-dashed border-border bg-muted px-4 text-center'>
              <MapPin aria-hidden className='size-6 text-muted-foreground' />
              <p className='type-caption text-muted-foreground'>{t('company.locations.dialog.pinEmpty')}</p>
            </div>
          )}
          <InfoNote icon={MapPin}>{t('company.locations.dialog.pinHint')}</InfoNote>
          <Button type='button' variant='outline' size='sm' className='self-start' loading={geocode.isPending} disabled={!form.city.trim() || !form.street.trim()} onClick={setPin}>
            <MapPinned aria-hidden />
            {t(form.geo ? 'company.locations.dialog.pinReset' : 'company.locations.dialog.pinSet')}
          </Button>
          {pinNotFound ? (
            <p role='alert' className='type-caption text-destructive'>
              {t('company.locations.dialog.pinNotFound')}
            </p>
          ) : null}
        </div>
      </div>
    </FormDialog>
  );
}
