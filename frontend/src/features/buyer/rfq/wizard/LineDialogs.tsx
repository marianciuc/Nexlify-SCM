import { CircleCheck, CircleX, Download, FileText, Info, Upload } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { activeOffers } from '@/api/catalog/offers-pricing';
import { useCatalogQuery } from '@/api/catalog/offers-queries';
import type { MasterProduct } from '@/api/catalog/offers-types';
import { fixtureId } from '@/api/fixture-store';
import { catalogLine, marketOf, parseDecimalInput, type BuyerRfqLine } from '@/api/rfq';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { DataTable } from '@/components/data/DataTable';
import { FileUpload, type UploadItem } from '@/components/forms/FileUpload';
import { Field } from '@/components/forms/FormField';
import { NumberStepper } from '@/components/forms/NumberStepper';
import { KeyValueList } from '@/components/layout/KeyValueList';
import { FormDialog } from '@/components/overlays/FormDialog';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { Command, CommandEmpty, CommandGroup, CommandInput, CommandItem, CommandList } from '@/components/ui/command';
import { Input } from '@/components/ui/input';
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select';
import { CountedTextarea, InfoNote } from '@/features/supplier/common';
import { downloadCsv } from '@/lib/csv';
import { EMPTY_VALUE, formatMoney, formatNumber } from '@/lib/format';
import { cn } from '@/lib/utils';

import { CSV_TEMPLATE_HEADER, CSV_TEMPLATE_ROWS, importableRows, parseRfqCsv, type CsvImportRow } from './csv-import';

const priceInput = (value: string | null) => (value ? value.replace('.', ',') : '');

interface LineDialogProps {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  /** Line being edited (null = new line). */
  line: BuyerRfqLine | null;
  onSubmit: (line: BuyerRfqLine) => void;
}

/** DLG-110 Dodaj z katalogu. 84: .01 Dodaj pozycję, .02 Nie ma w katalogu? → DLG-111, .03 Anuluj. E: nothing found. */
export function AddFromCatalogDialog({ open, onOpenChange, line, onSubmit, onDescriptive }: LineDialogProps & { onDescriptive: () => void }) {
  const { t } = useTranslation();
  const [query, setQuery] = React.useState('');
  const catalog = useCatalogQuery({ q: query || undefined });
  const [product, setProduct] = React.useState<MasterProduct | null>(null);
  const [quantity, setQuantity] = React.useState<number | undefined>(undefined);
  const [price, setPrice] = React.useState('');
  const [touched, setTouched] = React.useState(false);
  const products = React.useMemo(() => (catalog.data?.items ?? []).filter((p) => p.status !== 'MERGED'), [catalog.data]);

  React.useEffect(() => {
    if (!open) return;
    setQuery('');
    setTouched(false);
    setQuantity(line?.quantity);
    setPrice(priceInput(line?.targetPrice ?? null));
    setProduct(null);
  }, [open, line]);

  // Editing: resolve the product of the line once the catalog is loaded.
  React.useEffect(() => {
    if (open && line?.masterProductId && !product) setProduct(products.find((p) => p.id === line.masterProductId) ?? null);
  }, [open, line, product, products]);

  const market = product ? marketOf(product) : null;
  const moq = product ? Math.min(...activeOffers(product).map((o) => o.moq), Number.POSITIVE_INFINITY) : Number.POSITIVE_INFINITY;
  const parsedPrice = price.trim() ? parseDecimalInput(price) : null;
  const priceError = touched && price.trim() && !parsedPrice ? t('buyer.rfq.lineDialog.priceInvalid') : undefined;
  const productError = touched && !product ? t('buyer.rfq.catalogDialog.productRequired') : undefined;
  const quantityError = touched && !(quantity && quantity > 0) ? t('buyer.rfq.lineDialog.quantityRequired') : undefined;

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      title={t(line ? 'buyer.rfq.catalogDialog.editTitle' : 'buyer.rfq.catalogDialog.title')}
      description={t('buyer.rfq.catalogDialog.description')}
      submitLabel={t(line ? 'buyer.rfq.lineDialog.save' : 'buyer.rfq.lineDialog.add')}
      onSubmit={() => {
        setTouched(true);
        if (!product || !quantity || quantity <= 0 || (price.trim() && !parsedPrice)) return;
        onSubmit({ ...catalogLine(product, quantity, parsedPrice, line?.id), unit: activeOffers(product)[0]?.unit ?? 'szt.' });
      }}
    >
      {product ? (
        <div className='flex flex-col gap-2 rounded-md bg-muted px-4 py-3'>
          <KeyValueList
            items={[
              { label: t('buyer.rfq.catalogDialog.product'), value: product.name },
              { label: t('buyer.rfq.catalogDialog.gtin'), value: product.gtin, mono: true },
              {
                label: t('buyer.rfq.catalogDialog.offers'),
                value: market?.best ? t('buyer.rfq.catalogDialog.offersValue', { count: market.offers, price: formatMoney(market.best) }) : t('buyer.rfq.lines.noMarket'),
              },
            ]}
          />
          <Button type='button' variant='link' size='sm' className='h-auto w-fit p-0' onClick={() => setProduct(null)}>
            {t('buyer.rfq.catalogDialog.change')}
          </Button>
        </div>
      ) : (
        // Inline search list (not a popover): a popover's search field cannot take focus inside the modal dialog.
        <div className='flex flex-col gap-1'>
          <Command shouldFilter={false} label={t('buyer.rfq.catalogDialog.product')} className={cn('rounded-md border', productError ? 'border-destructive' : 'border-input')}>
            <CommandInput value={query} onValueChange={setQuery} placeholder={t('buyer.rfq.catalogDialog.search')} />
            <CommandList className='max-h-52'>
              <CommandEmpty className='grid gap-0.5 px-4 py-6 text-center'>
                <span className='type-body-strong text-foreground'>{t('buyer.rfq.catalogDialog.emptyTitle')}</span>
                <span className='type-caption text-muted-foreground'>{t('buyer.rfq.catalogDialog.emptyHint')}</span>
              </CommandEmpty>
              {products.length ? (
                <CommandGroup>
                  {products.map((p) => (
                    <CommandItem key={p.id} value={p.id} onSelect={() => setProduct(p)} className='gap-2'>
                      <span className='min-w-0 flex-1 truncate'>{p.name}</span>
                      <span className='shrink-0 type-caption text-muted-foreground'>{t('buyer.rfq.common.bids', { count: marketOf(p).offers })}</span>
                    </CommandItem>
                  ))}
                </CommandGroup>
              ) : null}
            </CommandList>
          </Command>
          {productError ? <p className='type-caption text-destructive'>{productError}</p> : null}
        </div>
      )}
      <div className='grid gap-4 sm:grid-cols-2'>
        <Field label={t('buyer.rfq.lineDialog.quantityUnit', { unit: 'szt.' })}>
          <NumberStepper
            value={quantity}
            onValueChange={setQuantity}
            min={1}
            hint={Number.isFinite(moq) ? t('buyer.rfq.catalogDialog.moq', { moq: formatNumber(moq) }) : null}
            error={quantityError}
          />
        </Field>
        <Field label={t('buyer.rfq.lineDialog.target')} error={priceError}>
          <Input inputMode='decimal' value={price} onChange={(e) => setPrice(e.target.value)} suffix={t('buyer.rfq.lineDialog.perUnit', { unit: 'szt.' })} />
        </Field>
      </div>
      <Button type='button' variant='link' className='w-fit px-0' onClick={onDescriptive}>
        <FileText aria-hidden />
        {t('buyer.rfq.catalogDialog.descriptive')}
      </Button>
    </FormDialog>
  );
}

const UNITS = ['szt.', 'opak.', 'kg', 'm', 'l'];

/** DLG-111 Pozycja opisowa. 84: .01 Dodaj pozycję, .02 Anuluj. X: category not chosen. */
export function DescriptiveLineDialog({ open, onOpenChange, line, onSubmit, categories }: LineDialogProps & { categories: string[] }) {
  const { t } = useTranslation();
  const [name, setName] = React.useState('');
  const [specification, setSpecification] = React.useState('');
  const [category, setCategory] = React.useState('');
  const [unit, setUnit] = React.useState('szt.');
  const [quantity, setQuantity] = React.useState<number | undefined>(undefined);
  const [price, setPrice] = React.useState('');
  const [touched, setTouched] = React.useState(false);

  React.useEffect(() => {
    if (!open) return;
    setName(line?.name ?? '');
    setSpecification(line?.specification ?? '');
    setCategory(line?.category ?? '');
    setUnit(line?.unit ?? 'szt.');
    setQuantity(line?.quantity);
    setPrice(priceInput(line?.targetPrice ?? null));
    setTouched(false);
  }, [open, line]);

  const parsedPrice = price.trim() ? parseDecimalInput(price) : null;
  const nameError = touched && !name.trim() ? t('buyer.rfq.descriptiveDialog.nameRequired') : undefined;
  const categoryError = touched && !category ? t('buyer.rfq.descriptiveDialog.categoryRequired') : undefined;
  const quantityError = touched && !(quantity && quantity > 0) ? t('buyer.rfq.lineDialog.quantityRequired') : undefined;
  const priceError = touched && price.trim() && !parsedPrice ? t('buyer.rfq.lineDialog.priceInvalid') : undefined;
  const options = React.useMemo(() => [...new Set([...categories, ...(line?.category ? [line.category] : [])])].sort(), [categories, line]);

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      title={t(line ? 'buyer.rfq.descriptiveDialog.editTitle' : 'buyer.rfq.descriptiveDialog.title')}
      description={t('buyer.rfq.descriptiveDialog.description')}
      submitLabel={t(line ? 'buyer.rfq.lineDialog.save' : 'buyer.rfq.lineDialog.add')}
      error={categoryError ? { title: t('buyer.rfq.descriptiveDialog.categoryErrorTitle'), description: t('buyer.rfq.descriptiveDialog.categoryErrorText') } : null}
      onSubmit={() => {
        setTouched(true);
        if (!name.trim() || !category || !quantity || quantity <= 0 || (price.trim() && !parsedPrice)) return;
        onSubmit({
          id: line?.id ?? fixtureId('ln'),
          name: name.trim(),
          source: 'DESCRIPTIVE',
          masterProductId: null,
          gtin: null,
          specification: specification.trim(),
          category,
          unit,
          quantity,
          targetPrice: parsedPrice,
          market: null,
        });
      }}
    >
      <Field label={t('buyer.rfq.descriptiveDialog.name')} required error={nameError}>
        <Input value={name} maxLength={160} onChange={(e) => setName(e.target.value)} />
      </Field>
      <Field label={t('buyer.rfq.descriptiveDialog.specification')}>
        <CountedTextarea maxLength={500} value={specification} onChange={(e) => setSpecification(e.target.value)} />
      </Field>
      <div className='grid gap-4 sm:grid-cols-2'>
        <Field label={t('buyer.rfq.descriptiveDialog.category')} required error={categoryError}>
          <Select value={category} onValueChange={setCategory}>
            <SelectTrigger className='w-full'>
              <SelectValue placeholder={t('buyer.rfq.descriptiveDialog.categoryPlaceholder')} />
            </SelectTrigger>
            <SelectContent>
              {options.map((option) => (
                <SelectItem key={option} value={option}>
                  {option}
                </SelectItem>
              ))}
            </SelectContent>
          </Select>
        </Field>
        <Field label={t('buyer.rfq.descriptiveDialog.unit')}>
          <Select value={unit} onValueChange={setUnit}>
            <SelectTrigger className='w-full'>
              <SelectValue />
            </SelectTrigger>
            <SelectContent>
              {UNITS.map((option) => (
                <SelectItem key={option} value={option}>
                  {option}
                </SelectItem>
              ))}
            </SelectContent>
          </Select>
        </Field>
        <Field label={t('buyer.rfq.lineDialog.quantity')}>
          <NumberStepper value={quantity} onValueChange={setQuantity} min={1} unit={unit} hint={null} error={quantityError} />
        </Field>
        <Field label={t('buyer.rfq.lineDialog.target')} error={priceError}>
          <Input inputMode='decimal' value={price} onChange={(e) => setPrice(e.target.value)} suffix={t('buyer.rfq.lineDialog.perUnit', { unit })} />
        </Field>
      </div>
    </FormDialog>
  );
}

const CSV_STATUS = {
  MATCHED: { tone: 'success', icon: CircleCheck },
  DESCRIPTIVE: { tone: 'info', icon: FileText },
  NO_QUANTITY: { tone: 'danger', icon: CircleX },
  NO_NAME: { tone: 'danger', icon: CircleX },
} as const;

/** DLG-112 Import pozycji z CSV. 84: .01 Pobierz szablon, .02 Importuj, .03 Anuluj. X: row errors (table). */
export function ImportCsvDialog({
  open,
  onOpenChange,
  rfqTitle,
  onImport,
}: {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  rfqTitle: string;
  onImport: (lines: BuyerRfqLine[]) => void;
}) {
  const { t } = useTranslation();
  const catalog = useCatalogQuery({});
  const [file, setFile] = React.useState<UploadItem | null>(null);
  const [text, setText] = React.useState<string | null>(null);

  React.useEffect(() => {
    if (open) {
      setFile(null);
      setText(null);
    }
  }, [open]);

  const rows = React.useMemo(() => (text === null ? [] : parseRfqCsv(text, catalog.data?.items ?? [])), [text, catalog.data]);
  const valid = importableRows(rows);
  const errors = rows.filter((row) => row.status === 'NO_QUANTITY' || row.status === 'NO_NAME');

  const columns = React.useMemo<DataTableColumn<CsvImportRow>[]>(
    () => [
      { id: 'row', header: t('buyer.rfq.csvDialog.table.row'), meta: { label: t('buyer.rfq.csvDialog.table.row'), width: '64px' }, cell: ({ row }) => row.original.row },
      {
        id: 'name',
        header: t('buyer.rfq.csvDialog.table.fromFile'),
        meta: { label: t('buyer.rfq.csvDialog.table.fromFile'), mobile: 'title' },
        cell: ({ row }) => <span className='block max-w-[180px] truncate'>{row.original.name || EMPTY_VALUE}</span>,
      },
      {
        id: 'match',
        header: t('buyer.rfq.csvDialog.table.match'),
        meta: { label: t('buyer.rfq.csvDialog.table.match') },
        cell: ({ row }) => (
          <span className='block max-w-[180px] truncate'>
            {row.original.product?.name ?? (row.original.status === 'DESCRIPTIVE' ? t('buyer.rfq.csvDialog.descriptive') : EMPTY_VALUE)}
          </span>
        ),
      },
      {
        id: 'quantity',
        header: t('buyer.rfq.csvDialog.table.quantity'),
        meta: { label: t('buyer.rfq.csvDialog.table.quantity'), width: '80px', type: 'number' },
        cell: ({ row }) => (row.original.quantity !== null ? formatNumber(row.original.quantity) : row.original.rawQuantity || '?'),
      },
      {
        id: 'status',
        header: t('buyer.rfq.csvDialog.table.status'),
        meta: { label: t('buyer.rfq.csvDialog.table.status'), width: '140px', type: 'status', mobile: 'trailing' },
        cell: ({ row }) => (
          <StatusChip tone={CSV_STATUS[row.original.status].tone} icon={CSV_STATUS[row.original.status].icon} label={t(`buyer.rfq.csvDialog.status.${row.original.status}`)} />
        ),
      },
    ],
    [t],
  );

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      size='lg'
      title={t('buyer.rfq.csvDialog.title')}
      description={rfqTitle ? t('buyer.rfq.csvDialog.description', { title: rfqTitle }) : undefined}
      submitLabel={
        <>
          <Upload aria-hidden />
          {t('buyer.rfq.csvDialog.submit', { count: valid.length })}
        </>
      }
      submitDisabled={!valid.length}
      error={
        errors.length
          ? {
              title: t('buyer.rfq.csvDialog.errorTitle', { count: errors.length }),
              description: t('buyer.rfq.csvDialog.errorText', {
                rows: errors.map((row) => t(`buyer.rfq.csvDialog.rowError.${row.status}`, { row: row.row })).join(' '),
                count: valid.length,
              }),
            }
          : null
      }
      footerStart={
        <Button type='button' variant='ghost' onClick={() => downloadCsv('zapytanie-pozycje-szablon.csv', [...CSV_TEMPLATE_HEADER], CSV_TEMPLATE_ROWS.map((row) => [...row]))}>
          <Download aria-hidden />
          {t('buyer.rfq.csvDialog.template')}
        </Button>
      }
      onSubmit={() => {
        if (!valid.length) return;
        onImport(
          valid.map((row) =>
            row.product
              ? catalogLine(row.product, row.quantity!, row.targetPrice)
              : {
                  id: fixtureId('ln'),
                  name: row.name,
                  source: 'DESCRIPTIVE' as const,
                  masterProductId: null,
                  gtin: null,
                  specification: '',
                  category: 'Opakowania',
                  unit: 'szt.',
                  quantity: row.quantity!,
                  targetPrice: row.targetPrice,
                  market: null,
                },
          ),
        );
      }}
    >
      <FileUpload
        accept={['text/csv']}
        maxBytes={1024 * 1024}
        label={t('buyer.rfq.csvDialog.upload')}
        items={file ? [file] : []}
        onRemove={() => {
          setFile(null);
          setText(null);
        }}
        onFilesSelected={(files) => {
          const selected = files[0]!;
          setFile({ id: selected.name, name: selected.name, size: selected.size, status: 'uploading', progress: 50 });
          void selected.text().then((content) => {
            setText(content);
            setFile({ id: selected.name, name: selected.name, size: selected.size, status: 'done' });
          });
        }}
      />
      {text !== null ? (
        <>
          <DataTable label={t('buyer.rfq.csvDialog.table.label')} columns={columns} data={rows} getRowId={(row) => String(row.row)} density='compact' empty={t('buyer.rfq.csvDialog.empty')} />
          <InfoNote icon={Info}>{t('buyer.rfq.csvDialog.note')}</InfoNote>
        </>
      ) : (
        <InfoNote icon={Info}>{t('buyer.rfq.csvDialog.hint')}</InfoNote>
      )}
    </FormDialog>
  );
}
