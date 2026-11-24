/* Dev gallery — Phase 1B: status, money, forms, overlays and wizard components with Figma demo data. */
import { zodResolver } from '@hookform/resolvers/zod';
import { Building2, Plus, Trash2, Truck, Warehouse, Zap } from 'lucide-react';
import * as React from 'react';
import type { DateRange } from 'react-day-picker';
import { useForm } from 'react-hook-form';
import { z } from 'zod';

import { Combobox, type ComboboxOption } from '@/components/forms/Combobox';
import { FormFieldInput, FormFieldNumber } from '@/components/forms/common';
import { DatePicker } from '@/components/forms/DatePicker';
import { FileUpload, type UploadItem } from '@/components/forms/FileUpload';
import { Field } from '@/components/forms/FormField';
import { NumberStepper } from '@/components/forms/NumberStepper';
import { RadioCard, RadioCardGroup } from '@/components/forms/RadioCard';
import { SliderField } from '@/components/forms/SliderField';
import { SwitchField } from '@/components/forms/SwitchField';
import { DocumentNumber, type DocumentType } from '@/components/money/DocumentNumber';
import { Money } from '@/components/money/Money';
import { PriceSourceTag, type PriceSource } from '@/components/money/PriceSourceTag';
import { QuantityDisplay } from '@/components/money/QuantityDisplay';
import { ConfirmDialog } from '@/components/overlays/ConfirmDialog';
import { DetailSheet, type DetailSheetWidth } from '@/components/overlays/DetailSheet';
import { FormDialog, type DialogSize } from '@/components/overlays/FormDialog';
import { MobileDrawer } from '@/components/overlays/MobileDrawer';
import { toast } from '@/components/overlays/toast';
import { useUrlDialog } from '@/components/overlays/useUrlDialog';
import { STATUS_MACHINES, STATUS_TONES, statusCodes } from '@/components/status/status-meta';
import { StatusChip } from '@/components/status/StatusChip';
import { TierBadge, type TierLevel, type TierScale } from '@/components/status/TierBadge';
import { Button } from '@/components/ui/button';
import { Form } from '@/components/ui/form';
import { Input } from '@/components/ui/input';
import { Spinner } from '@/components/ui/spinner';
import { WizardFooter } from '@/components/wizard/WizardFooter';
import { WizardStepper, type WizardStep } from '@/components/wizard/WizardStepper';

// ------------------------------------------------------------------------------------------- helpers

function Block({ title, note, children }: { title: string; note?: string; children: React.ReactNode }) {
  return (
    <div className='flex flex-col gap-4'>
      <div>
        <h3 className='type-heading-3'>{title}</h3>
        {note ? <p className='type-caption text-muted-foreground'>{note}</p> : null}
      </div>
      {children}
    </div>
  );
}

const Row = ({ children, className = '' }: { children: React.ReactNode; className?: string }) => (
  <div className={`flex flex-wrap items-start gap-4 ${className}`}>{children}</div>
);

const Caption = ({ children }: { children: React.ReactNode }) => (
  <span className='type-caption text-muted-foreground'>{children}</span>
);

// ---------------------------------------------------------------------------------------------- status

const FIGMA_CHIPS = [
  ['neutral', 'Szkic'],
  ['info', 'Złożone'],
  ['progress', 'W realizacji'],
  ['warning', 'Oczekuje na płatność'],
  ['success', 'Opłacone'],
  ['danger', 'Płatność nieudana'],
  ['muted', 'Anulowane'],
] as const;

function StatusSection() {
  const [machine, setMachine] = React.useState<(typeof STATUS_MACHINES)[number]>('order');
  return (
    <>
      <Block title='StatusChip' note='Figma 11:558 — Tone (7) × Size sm 20 / md 24; icon + text always.'>
        {(['sm', 'md'] as const).map(size => (
          <Row key={size}>
            {FIGMA_CHIPS.map(([tone, label]) => (
              <StatusChip key={tone} tone={tone} label={label} size={size} />
            ))}
          </Row>
        ))}
        <Caption>Tones: {STATUS_TONES.join(' · ')}</Caption>
      </Block>
      <Block title='status-meta registry' note='Every state machine from vault 81 §3 — pick a machine.'>
        <div className='flex flex-wrap gap-1.5' role='group' aria-label='Automat'>
          {STATUS_MACHINES.map(m => (
            <Button key={m} size='xs' variant={m === machine ? 'default' : 'outline'} onClick={() => setMachine(m)}>
              {m}
            </Button>
          ))}
        </div>
        <Row>
          {statusCodes(machine).map(code => (
            <StatusChip key={code} machine={machine} status={code} />
          ))}
        </Row>
      </Block>
      <Block title='TierBadge' note='Figma 18:2329 — Scale × Level; ⓘ opens the explanation popover.'>
        {(['Good', 'Mid', 'Bad'] as TierLevel[]).map(level => (
          <Row key={level}>
            {(
              [
                ['buyer', undefined],
                ['kyb', undefined],
                ['delivery', undefined],
                ['seller', level === 'Good' ? '92' : '48'],
                ['margin', level === 'Good' ? '14,2 %' : level === 'Mid' ? '7,1 %' : '3,4 %'],
              ] as Array<[TierScale, string | undefined]>
            ).map(([scale, value]) => (
              <TierBadge
                key={scale}
                scale={scale}
                level={level}
                value={value}
                explanation={
                  <div className='grid gap-1'>
                    <p className='type-body-strong'>Czynniki oceny</p>
                    <p className='type-caption text-muted-foreground'>Terminowość płatności 40 %, wiek firmy 25 %, limit kredytu 35 %.</p>
                  </div>
                }
              />
            ))}
          </Row>
        ))}
      </Block>
    </>
  );
}

// ----------------------------------------------------------------------------------------------- money

const DOCS: Array<[DocumentType, string]> = [
  ['ZAM', 'ZAM/2026/11/0142'],
  ['PZ', 'PZ/2026/11/0031'],
  ['WZ', 'WZ/2026/11/0188'],
  ['MM', 'MM/2026/11/0007'],
  ['FV', 'FV/2026/11/1024'],
  ['CMR', 'CMR/PL/2026/004512'],
];

function MoneySection() {
  return (
    <>
      <Block title='Money' note='Figma 18:2154 — Net / Gross / Breakdown / DeltaUp / DeltaDown / Hidden. Hidden renders nothing by default.'>
        <Row className='gap-10'>
          <Money amount='12480.00' format='Net' />
          <Money amount='12480.00' format='Gross' />
          <Money amount='12480.00' format='Breakdown' />
          <Money amount='23.40' format='DeltaUp' delta='4.5' deltaReference='umowa' />
          <Money amount='21.90' format='DeltaDown' delta='-2.2' deltaReference='umowa' />
          <Money amount='12480.00' format='Hidden' showHiddenPlaceholder />
          <span className='inline-flex items-center gap-2 rounded-md border border-dashed px-2 py-1'>
            <Caption>Hidden (default):</Caption>
            <Money amount='12480.00' format='Hidden' />
            <Caption>∅</Caption>
          </span>
        </Row>
        <Row className='gap-8'>
          <QuantityDisplay amount='1240' unit='szt.' />
          <QuantityDisplay amount='12.4' unit='LDM' />
          <QuantityDisplay amount='850' unit='kg' />
        </Row>
      </Block>
      <Block title='DocumentNumber' note='Figma 18:2993 — mono, type icon, copy with toast.'>
        <Row className='gap-6'>
          {DOCS.map(([type, value]) => (
            <DocumentNumber key={type} type={type} value={value} />
          ))}
        </Row>
      </Block>
      <Block title='PriceSourceTag' note='Figma 18:2190 — umowa / cennik / próg / bazowa / przetarg.'>
        <Row>
          {(['umowa', 'cennik', 'prog', 'bazowa', 'przetarg'] as PriceSource[]).map(source => (
            <PriceSourceTag
              key={source}
              source={source}
              detail={source === 'umowa' ? 'Umowa UR/2026/014 · ważna do 31.12.2026' : undefined}
            />
          ))}
        </Row>
      </Block>
    </>
  );
}

// ---------------------------------------------------------------------------------------------- inputs

const VARIANTS = ['default', 'secondary', 'outline', 'ghost', 'destructive', 'link'] as const;

const WAREHOUSES: ComboboxOption[] = [
  { value: 'MAG-WAW-01', label: 'MAG-WAW-01 · Warszawa Okęcie', chip: 'Warszawa' },
  { value: 'MAG-WAW-02', label: 'MAG-WAW-02 · Warszawa Targówek', chip: 'Targówek' },
  { value: 'MAG-WRO-01', label: 'MAG-WRO-01 · Wrocław Bielany', chip: 'Wrocław' },
  { value: 'MAG-LDZ-01', label: 'MAG-LDZ-01 · Łódź Teofilów', chip: 'Łódź' },
];

const nipSchema = z.object({
  nip: z.string().regex(/^\d{10}$/, 'NIP ma nieprawidłową sumę kontrolną.'),
  price: z.number({ invalid_type_error: 'Podaj cenę' }).positive('Cena musi być większa od 0'),
});

function RhfDemo() {
  const form = useForm<z.infer<typeof nipSchema>>({
    resolver: zodResolver(nipSchema),
    defaultValues: { nip: '85123', price: undefined },
    mode: 'onTouched',
  });
  React.useEffect(() => {
    void form.trigger('nip');
  }, [form]);
  return (
    <Form {...form}>
      <form className='grid max-w-3xl gap-6 sm:grid-cols-3' onSubmit={form.handleSubmit(() => toast.success('Zapisano dane'))}>
        <FormFieldInput control={form.control} name='nip' label='NIP kontrahenta' required description='10 cyfr, bez myślników.' placeholder='Wpisz wartość…' />
        <FormFieldNumber control={form.control} name='price' label='Cena netto' required suffix='zł' description='Za 1 szt.' placeholder='0,00' />
        <FormFieldInput control={form.control} name='nip' label='NIP kontrahenta' required disabled description='10 cyfr, bez myślników.' />
      </form>
    </Form>
  );
}

function InputsSection() {
  const [qty, setQty] = React.useState<number | undefined>(25);
  const [single, setSingle] = React.useState<string | undefined>('MAG-WAW-01');
  const [multi, setMulti] = React.useState<string[]>(['MAG-WAW-01', 'MAG-LDZ-01']);
  const [asyncOptions, setAsyncOptions] = React.useState<ComboboxOption[]>(WAREHOUSES);
  const [asyncLoading, setAsyncLoading] = React.useState(false);
  const [asyncValue, setAsyncValue] = React.useState<string | undefined>();
  const [date, setDate] = React.useState<Date | undefined>(new Date(2026, 10, 20));
  const [range, setRange] = React.useState<DateRange | undefined>({ from: new Date(2026, 10, 18), to: new Date(2026, 10, 24) });
  const [deadline, setDeadline] = React.useState<Date | undefined>(new Date(2026, 10, 20, 14, 0));
  const [delivery, setDelivery] = React.useState('pallet');
  const [sms, setSms] = React.useState(true);
  const [margin, setMargin] = React.useState([12]);
  const [band, setBand] = React.useState([8, 18]);
  const [uploads, setUploads] = React.useState<UploadItem[]>([
    { id: 'u1', name: 'KRS_odpis_2026.pdf', size: 3.4 * 1024 * 1024, status: 'uploading', progress: 35 },
    { id: 'u2', name: 'Biala_lista_2026.pdf', size: 3.4 * 1024 * 1024, status: 'done' },
  ]);

  const search = (q: string) => {
    setAsyncLoading(true);
    window.setTimeout(() => {
      setAsyncOptions(WAREHOUSES.filter(o => o.label.toLowerCase().includes(q.toLowerCase())));
      setAsyncLoading(false);
    }, 600);
  };

  return (
    <>
      <Block title='Button' note='Figma 7:279 — Variant × State incl. Loading (spinner, label kept); IconButton Driver 48.'>
        {VARIANTS.map(variant => (
          <Row key={variant} className='items-center'>
            <Button variant={variant}>Przycisk</Button>
            <Button variant={variant} disabled>
              Przycisk
            </Button>
            <Button variant={variant} loading>
              Przycisk
            </Button>
            <Button variant={variant} size='sm' loading>
              Przycisk
            </Button>
            <Button variant={variant} size='lg'>
              Przycisk
            </Button>
          </Row>
        ))}
        <Row className='items-center'>
          <Button size='icon-sm' variant='outline' aria-label='Dodaj pozycję'>
            <Plus />
          </Button>
          <Button size='icon' variant='secondary' aria-label='Dodaj pozycję'>
            <Plus />
          </Button>
          <Button size='icon-lg' aria-label='Rozpocznij kurs'>
            <Truck />
          </Button>
          <Button size='icon-lg' variant='destructive' aria-label='Usuń pozycję'>
            <Trash2 />
          </Button>
          <Spinner label='Ładowanie…' />
          <Spinner size='24' label='Ładowanie…' />
        </Row>
      </Block>

      <Block title='Input' note='Figma 9:329 — Default / Filled / Disabled / ReadOnly / Error; prefix & suffix; size lg (driver).'>
        <div className='grid max-w-4xl gap-4 sm:grid-cols-3'>
          <Input placeholder='Wpisz wartość…' aria-label='Domyślne' />
          <Input defaultValue='Wpisz wartość…' aria-label='Wypełnione' />
          <Input placeholder='Wpisz wartość…' disabled aria-label='Wyłączone' />
          <Input defaultValue='Wpisz wartość…' readOnly aria-label='Tylko do odczytu' />
          <Input defaultValue='Wpisz wartość…' aria-invalid errorIcon aria-label='Błąd' />
          <Input defaultValue='17,20' suffix='zł' aria-label='Cena' className='tabular-nums' />
          <Input defaultValue='40' suffix='szt.' aria-label='Ilość' />
          <Input placeholder='Szukaj w katalogu…' prefix={<Building2 />} type='search' aria-label='Szukaj' />
          <Input size='lg' placeholder='Wpisz kod HU' aria-label='Kod HU (kierowca)' />
        </div>
      </Block>

      <Block title='FormField' note='Figma 9:633 — label + required mark, hint, error (icon + text) via aria-describedby; react-hook-form + zod.'>
        <RhfDemo />
        <div className='grid max-w-3xl gap-6 sm:grid-cols-3'>
          <Field label='Magazyn' hint='Bez react-hook-form (Field).'>
            <Input placeholder='Wpisz wartość…' />
          </Field>
          <Field label='Kod pocztowy' required error='Format 00-000.'>
            <Input defaultValue='70001' errorIcon />
          </Field>
        </div>
      </Block>

      <Block title='NumberStepper' note='Figma 9:749 — MOQ 10 · krotność 5 · max 480; Default / Min / Max / Error × Default / Driver.'>
        {(['default', 'driver'] as const).map(size => (
          <Row key={size} className='gap-8'>
            <NumberStepper aria-label='Ilość' size={size} value={qty} onValueChange={setQty} min={10} max={480} step={5} />
            <NumberStepper aria-label='Ilość (min)' size={size} value={10} onValueChange={() => undefined} min={10} max={480} step={5} />
            <NumberStepper aria-label='Ilość (max)' size={size} value={480} onValueChange={() => undefined} min={10} max={480} step={5} />
            <NumberStepper aria-label='Ilość (błąd)' size={size} value={12} onValueChange={() => undefined} min={10} max={480} step={5} />
          </Row>
        ))}
      </Block>

      <Block title='FileUpload' note='Figma 10:908 — Empty / DragOver (drag a file) / Uploading / Done / Error; PDF, JPG, PNG ≤ 10 MB.'>
        <div className='grid max-w-3xl gap-6 sm:grid-cols-2'>
          <Field label='Odpis KRS' required hint='Aktualny, nie starszy niż 3 miesiące.'>
            <FileUpload
              onFilesSelected={files =>
                setUploads(prev => [
                  ...prev,
                  ...files.map(f => ({ id: `${f.name}-${Date.now()}`, name: f.name, size: f.size, status: 'done' as const })),
                ])
              }
            />
          </Field>
          <FileUpload
            multiple
            items={uploads}
            onFilesSelected={files =>
              setUploads(prev => [...prev, ...files.map(f => ({ id: f.name, name: f.name, size: f.size, status: 'done' as const }))])
            }
            onCancel={id => setUploads(prev => prev.filter(u => u.id !== id))}
            onRemove={id => setUploads(prev => prev.filter(u => u.id !== id))}
          />
          <FileUpload
            items={[{ id: 'e', name: 'KRS_odpis_2026.pdf', size: 14 * 1024 * 1024, status: 'error', error: 'Plik ma 14 MB — limit to 10 MB.' }]}
            onFilesSelected={() => undefined}
            onRetry={() => toast.info('Wybierz plik ponownie')}
          />
        </div>
      </Block>

      <Block title='DatePicker' note='Figma 10:844 — Single / Range / DateTime × Default / Filled / Error; pl locale.'>
        <div className='grid max-w-4xl gap-4 sm:grid-cols-3'>
          <DatePicker mode='single' value={undefined} onChange={() => undefined} aria-label='Data dostawy' />
          <DatePicker mode='single' value={date} onChange={setDate} aria-label='Data dostawy' />
          <DatePicker mode='single' value={date} onChange={setDate} aria-invalid aria-label='Data dostawy' />
          <DatePicker mode='range' value={undefined} onChange={() => undefined} aria-label='Okres' />
          <DatePicker mode='range' value={range} onChange={setRange} aria-label='Okres' />
          <DatePicker mode='range' value={range} onChange={setRange} aria-invalid aria-label='Okres' />
          <DatePicker mode='datetime' value={undefined} onChange={() => undefined} aria-label='Termin składania ofert' />
          <DatePicker mode='datetime' value={deadline} onChange={setDeadline} aria-label='Termin składania ofert' />
          <DatePicker mode='datetime' value={deadline} onChange={setDeadline} aria-invalid aria-label='Termin składania ofert' />
        </div>
      </Block>

      <Block title='Combobox' note='Figma 9:591 — Single / Multi (chips) × Closed / Open / Loading (async) / Empty.'>
        <div className='grid max-w-4xl gap-4 sm:grid-cols-3'>
          <Combobox options={WAREHOUSES} value={single} onChange={setSingle} placeholder='Wybierz magazyn…' aria-label='Magazyn' />
          <Combobox multiple options={WAREHOUSES} value={multi} onChange={setMulti} placeholder='Wybierz magazyn…' aria-label='Magazyny' />
          <Combobox
            options={asyncOptions}
            value={asyncValue}
            onChange={setAsyncValue}
            onSearch={search}
            loading={asyncLoading}
            placeholder='Wybierz magazyn… (async)'
            emptyHint='Sprawdź pisownię lub dodaj nowy adres.'
            aria-label='Magazyn (wyszukiwanie)'
          />
        </div>
      </Block>

      <Block title='RadioCard' note='Figma 10:467 — Off / On / Disabled.'>
        <RadioCardGroup value={delivery} onValueChange={setDelivery} className='max-w-4xl sm:grid-cols-3' aria-label='Sposób dostawy'>
          <RadioCard value='pallet' icon={Truck} title='Kurier paletowy' description='Jutro 8–16 · 189,00 zł netto' />
          <RadioCard value='own' icon={Warehouse} title='Odbiór własny' description='Magazyn Szczecin · 0,00 zł' />
          <RadioCard value='express' icon={Zap} title='Ekspres' description='Dziś do 18:00 · niedostępne' disabled />
        </RadioCardGroup>
      </Block>

      <Block title='Switch' note='Figma 10:509 — sm / default × Off / On / Disabled / Locked (lock + tooltip reason).'>
        {(['sm', 'default'] as const).map(size => (
          <Row key={size} className='gap-8'>
            <SwitchField size={size} label='Powiadomienia SMS' checked={false} onCheckedChange={() => undefined} />
            <SwitchField size={size} label='Powiadomienia SMS' checked={sms} onCheckedChange={setSms} />
            <SwitchField size={size} label='Powiadomienia SMS' checked={false} disabled />
            <SwitchField size={size} label='Powiadomienia SMS' checked lockedReason='Wymagane przez politykę platformy (2FA dla płatności).' />
          </Row>
        ))}
      </Block>

      <Block title='Slider' note='Figma 10:564 — Single / Range × Default / Disabled.'>
        <div className='grid max-w-4xl gap-8 sm:grid-cols-2'>
          <SliderField label='Marża minimalna' value={margin} onValueChange={setMargin} max={30} unit='%' />
          <SliderField label='Marża minimalna' value={band} onValueChange={setBand} max={30} unit='%' />
          <SliderField label='Marża minimalna' value={[12]} onValueChange={() => undefined} max={30} disabled unit='%' />
          <SliderField label='Marża minimalna' value={[8, 18]} onValueChange={() => undefined} max={30} disabled unit='%' />
        </div>
      </Block>
    </>
  );
}

// -------------------------------------------------------------------------------------------- overlays

const addressSchema = z.object({
  name: z.string().min(1, 'Podaj nazwę punktu'),
  postal: z.string().regex(/^\d{2}-\d{3}$/, 'Format 00-000.'),
});

function AddressDialog({ size, open, onOpenChange }: { size: DialogSize; open: boolean; onOpenChange: (o: boolean) => void }) {
  const form = useForm<z.infer<typeof addressSchema>>({ resolver: zodResolver(addressSchema), defaultValues: { name: '', postal: '' } });
  const [submitting, setSubmitting] = React.useState(false);
  const [error, setError] = React.useState<{ title: string; description: string } | null>(null);
  const submit = form.handleSubmit(async values => {
    setSubmitting(true);
    setError(null);
    await new Promise(r => setTimeout(r, 900));
    setSubmitting(false);
    if (values.name.toLowerCase().includes('błąd')) {
      setError({ title: 'Usługa chwilowo niedostępna', description: 'Spróbuj ponownie za chwilę. Identyfikator zgłoszenia: 7f3a-91c2.' });
      return;
    }
    onOpenChange(false);
    toast.success('Zapisano adres', { description: values.name });
  });
  const wide = size === 'lg' || size === 'xl';
  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      size={size}
      title='Dodaj adres dostawy'
      description='Adres pojawi się na liście przy składaniu zamówień.'
      submitLabel='Zapisz adres'
      onSubmit={submit}
      submitting={submitting}
      error={error}
    >
      <Form {...form}>
        <div className={wide ? 'grid gap-4 sm:grid-cols-2' : 'grid gap-4'}>
          <FormFieldInput control={form.control} name='name' label='Nazwa punktu' required placeholder='Wpisz wartość…' description='Np. „Magazyn główny — rampa 2”. Wpisz „błąd”, aby zobaczyć Alert.' />
          <FormFieldInput control={form.control} name='postal' label='Kod pocztowy' required placeholder='Wpisz wartość…' description='Format 00-000.' />
        </div>
      </Form>
    </FormDialog>
  );
}

function OverlaysSection() {
  const [dialogSize, setDialogSize] = React.useState<DialogSize | null>(null);
  const [confirm, setConfirm] = React.useState<'default' | 'destructive' | null>(null);
  const [sheetWidth, setSheetWidth] = React.useState<DetailSheetWidth | null>(null);
  const [drawer, setDrawer] = React.useState(false);
  const [reason, setReason] = React.useState('absent');
  const urlDialog = useUrlDialog('DLG-000');

  return (
    <>
      <Block title='FormDialog' note='Figma 16:1127 — sm 400 / md 560 / lg 720 / xl 960; Enter submits; operation-error Alert; submit loading.'>
        <Row>
          {(['sm', 'md', 'lg', 'xl'] as DialogSize[]).map(size => (
            <Button key={size} variant='outline' onClick={() => setDialogSize(size)}>
              Dialog {size}
            </Button>
          ))}
          <Button variant='outline' onClick={urlDialog.openDialog}>
            URL dialog (?dialog=DLG-000)
          </Button>
        </Row>
        {dialogSize ? <AddressDialog size={dialogSize} open onOpenChange={o => !o && setDialogSize(null)} /> : null}
        <AddressDialog size='md' open={urlDialog.open} onOpenChange={urlDialog.onOpenChange} />
      </Block>

      <Block title='ConfirmDialog' note='Figma 16:1184 — Default / Destructive; question-title, consequences, verb-repeating actions.'>
        <Row>
          <Button variant='outline' onClick={() => setConfirm('default')}>
            Złóż zamówienie
          </Button>
          <Button variant='destructive' onClick={() => setConfirm('destructive')}>
            Anuluj zamówienie
          </Button>
        </Row>
        <ConfirmDialog
          open={confirm === 'default'}
          onOpenChange={o => !o && setConfirm(null)}
          title='Złożyć zamówienie?'
          description='Zamówienie trafi do 3 sprzedawców. Na płatność masz 48 godzin.'
          confirmLabel='Złóż zamówienie'
          cancelLabel='Anuluj'
          onConfirm={() => new Promise(r => setTimeout(r, 800)).then(() => toast.success('Zamówienie ZAM/2026/11/0142 złożone'))}
        />
        <ConfirmDialog
          open={confirm === 'destructive'}
          onOpenChange={o => !o && setConfirm(null)}
          type='destructive'
          title='Anulować zamówienie ZAM/2026/11/0142?'
          description='Rezerwacja towaru zostanie zwolniona, a sprzedawca dostanie powiadomienie. Tej operacji nie można cofnąć.'
          confirmLabel='Anuluj zamówienie'
          onConfirm={() => {
            toast.info('Anulowano zamówienie ZAM/2026/11/0142');
          }}
        />
      </Block>

      <Block title='DetailSheet' note='Figma 16:1338 — right, 400 / 560 / 720; header with status, scroll body, sticky footer.'>
        <Row>
          {([400, 560, 720] as DetailSheetWidth[]).map(width => (
            <Button key={width} variant='outline' onClick={() => setSheetWidth(width)}>
              Sheet {width}
            </Button>
          ))}
        </Row>
        <DetailSheet
          open={sheetWidth !== null}
          onOpenChange={o => !o && setSheetWidth(null)}
          width={sheetWidth ?? 560}
          title='Szczegóły dostawy'
          description='DST/2026/11/0087 · Warszawa → Łódź'
          status={<StatusChip machine='shipment' status='PLANNED' size='md' />}
          footer={
            <>
              <Button variant='outline' onClick={() => setSheetWidth(null)}>
                Zamknij
              </Button>
              <Button>Edytuj</Button>
            </>
          }
        >
          <div className='grid gap-4'>
            <DocumentNumber value='ZAM/2026/11/0142' />
            <Money amount='12480.00' format='Breakdown' align='start' />
            {Array.from({ length: 24 }, (_, i) => (
              <p key={i} className='type-body text-muted-foreground'>
                Przystanek {i + 1}: Hurtownia Bracia Nowak, ul. Portowa {i + 3}, 70-001 Szczecin
              </p>
            ))}
          </div>
        </DetailSheet>
      </Block>

      <Block title='MobileDrawer' note='Figma 16:1459 — vaul bottom drawer for the driver app (DLG-5xx).'>
        <Row>
          <Button variant='outline' onClick={() => setDrawer(true)}>
            Nie można doręczyć
          </Button>
        </Row>
        <MobileDrawer
          open={drawer}
          onOpenChange={setDrawer}
          title='Nie można doręczyć'
          description='Wybierz powód — dyspozytor dostanie powiadomienie.'
          footer={
            <Button variant='destructive' size='lg' className='h-12 w-full' onClick={() => setDrawer(false)}>
              Zgłoś niedoręczenie
            </Button>
          }
        >
          <RadioCardGroup value={reason} onValueChange={setReason} aria-label='Powód'>
            <RadioCard value='absent' title='Odbiorca nieobecny' description='Zdjęcie wymagane' />
            <RadioCard value='refused' title='Odmowa przyjęcia' description='Zdjęcie wymagane' />
            <RadioCard value='gate' title='Brak dojazdu / zamknięta brama' description='Zdjęcie wymagane' />
          </RadioCardGroup>
        </MobileDrawer>
      </Block>

      <Block title='Toast' note='Figma 11:857 — neutral / success / warning / danger; "Cofnij" persists until dismissed; danger never auto-hides.'>
        <Row>
          <Button variant='outline' onClick={() => toast.info('Zapisano szkic zamówienia', { description: 'Przed chwilą' })}>
            Neutral
          </Button>
          <Button variant='outline' onClick={() => toast.success('Zamówienie ZAM/2026/11/0142 złożone', { description: 'Przed chwilą' })}>
            Success
          </Button>
          <Button variant='outline' onClick={() => toast.warning('Część pozycji ma zmienioną cenę', { description: 'Przed chwilą' })}>
            Warning
          </Button>
          <Button
            variant='outline'
            onClick={() => toast.error('Nie udało się zapisać zmian', { description: 'Sprawdź połączenie i spróbuj ponownie.', onRetry: () => toast.info('Ponawiam…') })}
          >
            Danger + Ponów
          </Button>
          <Button variant='outline' onClick={() => toast.undo('Usunięto z koszyka', { onUndo: () => toast.success('Przywrócono pozycję') })}>
            Cofnij
          </Button>
        </Row>
      </Block>
    </>
  );
}

// ---------------------------------------------------------------------------------------------- wizard

const STEP_SETS: Record<3 | 4 | 5, string[]> = {
  3: ['Pozycje', 'Dostawa', 'Podsumowanie'],
  4: ['Dane firmy', 'Adresy', 'Dokumenty', 'Weryfikacja'],
  5: ['Pozycje', 'Warunki', 'Dostawcy', 'Termin', 'Publikacja'],
};

function WizardSection() {
  const [current, setCurrent] = React.useState(1);
  const labels = STEP_SETS[4];
  const steps: WizardStep[] = labels.map((label, i) => ({
    id: label,
    label,
    state: i < current ? 'done' : i === current ? 'current' : 'todo',
  }));
  return (
    <Block title='WizardStepper + WizardFooter' note='Figma 17:2956 / 17:2865 — 3 / 4 / 5 steps, Done / Current / Todo / Error; done steps clickable; sticky footer.'>
      {([3, 5] as const).map(n => (
        <WizardStepper
          key={n}
          aria-label={`Kreator (${n} kroki)`}
          steps={STEP_SETS[n].map((label, i) => ({ id: label, label, state: i === 0 ? 'done' : i === 1 ? 'current' : 'todo' }))}
        />
      ))}
      <WizardStepper
        aria-label='Kreator z błędem'
        steps={[
          { id: 'a', label: 'Adres dostawy', state: 'done' },
          { id: 'b', label: 'Adres dostawy', state: 'current' },
          { id: 'c', label: 'Adres dostawy', state: 'todo' },
          { id: 'd', label: 'Adres dostawy', state: 'error', hint: 'Uzupełnij 2 pola' },
        ]}
      />
      <div className='overflow-hidden rounded-lg border'>
        <div className='grid gap-6 p-6'>
          <WizardStepper aria-label='Weryfikacja firmy' steps={steps} onStepSelect={setCurrent} />
          <p className='type-body text-muted-foreground'>
            Krok {current + 1}: {labels[current]} — kliknij ukończony krok, aby wrócić.
          </p>
        </div>
        <WizardFooter
          sticky={false}
          onBack={current > 0 ? () => setCurrent(c => c - 1) : undefined}
          onSaveDraft={() => toast.success('Zapisano szkic')}
          onNext={() => (current < labels.length - 1 ? setCurrent(c => c + 1) : toast.success('Wysłano do weryfikacji'))}
          nextLabel={current === labels.length - 1 ? 'Wyślij do weryfikacji' : undefined}
        />
      </div>
    </Block>
  );
}

// ------------------------------------------------------------------------------------------------ page

function FormsStatusOverlaysGallery() {
  return (
    <div className='flex flex-col gap-12'>
      <StatusSection />
      <MoneySection />
      <InputsSection />
      <OverlaysSection />
      <WizardSection />
    </div>
  );
}

export default { title: 'Forms, status & overlays', Component: FormsStatusOverlaysGallery };
