import { Plus, ScanBarcode } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import {
  OFFER_OPTIONS,
  offerFor,
  suggestBatchNo,
  useIssuableBatchesQuery,
  type StockDocFormType,
  type StockDocLineInput,
} from '@/api/warehouse/documents';
import { DatePicker } from '@/components/forms/DatePicker';
import { Field } from '@/components/forms/FormField';
import { FormDialog } from '@/components/overlays/FormDialog';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select';
import { formatMoney, formatNumber } from '@/lib/format';

import { ScanDialog } from '../shared/ScanDialog';

import { parseDecimal, toIsoDate } from './form-model';

export interface DocumentLineDialogProps {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  docType: Exclude<StockDocFormType, 'PZK'>;
  warehouseCode: string;
  /** Document date (ISO) — seeds the batch number suggestion. */
  date: string;
  /** Line being edited; `null` = new line. */
  line: StockDocLineInput | null;
  /** Batch numbers already used on the document. */
  takenBatchNos: string[];
  onSubmit: (line: StockDocLineInput) => void;
}

const isGtin = (code: string) => /^\d{8,14}$/.test(code.trim());

/**
 * DLG-305 Pozycja PZ (84 DLG-305.01 Skanuj → DLG-207, .02 Dodaj, .03 Anuluj). Receipts (PZ / PW) enter
 * an offer with price, batch and expiry; issues (RW / MM, SCR-308.02) pick an existing batch.
 */
export function DocumentLineDialog({
  open,
  onOpenChange,
  docType,
  warehouseCode,
  date,
  line,
  takenBatchNos,
  onSubmit,
}: DocumentLineDialogProps) {
  const { t } = useTranslation();
  const receipt = docType === 'PZ' || docType === 'PW';
  const batches = useIssuableBatchesQuery(warehouseCode, open && !receipt);
  const [productName, setProductName] = React.useState('');
  const [quantity, setQuantity] = React.useState('');
  const [price, setPrice] = React.useState('');
  const [batchNo, setBatchNo] = React.useState('');
  const [expiresAt, setExpiresAt] = React.useState<Date | undefined>(undefined);
  const [touched, setTouched] = React.useState(false);
  const [scanOpen, setScanOpen] = React.useState(false);

  React.useEffect(() => {
    if (!open) return;
    setProductName(line?.productName ?? '');
    setQuantity(line ? formatNumber(line.quantity) : '');
    setPrice(line ? line.price.replace('.', ',') : '');
    setBatchNo(line?.batchNo ?? '');
    setExpiresAt(line?.expiresAt ? new Date(`${line.expiresAt}T12:00:00`) : undefined);
    setTouched(false);
    // eslint-disable-next-line react-hooks/exhaustive-deps -- reset only when the dialog opens
  }, [open, line?.id]);

  const offer = offerFor(productName);
  const batch = batches.data?.find(b => b.batchNo === batchNo);
  const available = batch ? batch.onHand - batch.blocked : undefined;
  const qty = parseDecimal(quantity);
  const unitPrice = parseDecimal(price);

  const pickOffer = (name: string) => {
    const next = offerFor(name);
    setProductName(name);
    if (!next || !receipt) return;
    if (!price) setPrice(next.lastPrice.replace('.', ','));
    if (!batchNo || !line) {
      setBatchNo(suggestBatchNo(next.batchPrefix, date, takenBatchNos));
    }
  };
  const pickBatch = (no: string) => {
    const next = batches.data?.find(b => b.batchNo === no);
    setBatchNo(no);
    if (next) {
      setProductName(next.productName);
      setPrice(next.unitCost.replace('.', ','));
    }
  };

  const errors = {
    product: receipt && !offer,
    batch: !batchNo.trim() || (!receipt && !batch && !line),
    quantity: qty === null || qty <= 0 || !Number.isInteger(qty),
    price: receipt && (unitPrice === null || unitPrice <= 0),
  };
  const invalid = Object.values(errors).some(Boolean);
  const required = t('warehouse.stockDocs.line.required');

  const submit = () => {
    setTouched(true);
    if (invalid) return;
    const source = offer ?? offerFor(batch?.productName ?? line?.productName ?? '');
    onSubmit({
      id: line?.id ?? `l-${Date.now().toString(36)}`,
      productName: receipt ? offer!.productName : (batch?.productName ?? line!.productName),
      shortName: source?.shortName ?? batch?.productName ?? line?.shortName ?? '',
      gtin: source?.gtin ?? batch?.gtin,
      unit: source?.unit ?? line?.unit ?? 'szt.',
      batchNo: batchNo.trim(),
      expiresAt: receipt ? (expiresAt ? toIsoDate(expiresAt) : null) : (batch?.expiresAt ?? line?.expiresAt ?? null),
      quantity: qty!,
      price: receipt ? unitPrice!.toFixed(2) : (batch?.unitCost ?? line!.price),
      weightKgPerUnit: source?.weightKgPerUnit ?? line?.weightKgPerUnit ?? 1,
    });
    onOpenChange(false);
  };

  return (
    <>
      <FormDialog
        open={open}
        onOpenChange={onOpenChange}
        title={t('warehouse.stockDocs.line.title', { type: docType })}
        description={t(`warehouse.stockDocs.line.${receipt ? 'descriptionReceipt' : 'descriptionIssue'}`)}
        submitLabel={
          line ? (
            t('warehouse.stockDocs.line.save')
          ) : (
            <>
              <Plus aria-hidden />
              {t('warehouse.stockDocs.line.add')}
            </>
          )
        }
        onSubmit={submit}
        footerStart={
          receipt ? (
            <Button type='button' variant='outline' onClick={() => setScanOpen(true)}>
              <ScanBarcode aria-hidden />
              {t('warehouse.stockDocs.line.scan')}
            </Button>
          ) : undefined
        }
      >
        <div className='grid gap-4 sm:grid-cols-2'>
          {receipt ? (
            <Field
              label={t('warehouse.stockDocs.line.offer')}
              required
              hint={offer ? `GTIN ${offer.gtin}` : undefined}
              error={touched && errors.product ? required : undefined}
            >
              <Select value={offer?.productName ?? ''} onValueChange={pickOffer}>
                <SelectTrigger className='w-full min-w-0' aria-invalid={touched && errors.product}>
                  <SelectValue placeholder={t('warehouse.stockDocs.line.offerPlaceholder')} />
                </SelectTrigger>
                <SelectContent>
                  {OFFER_OPTIONS.map(o => (
                    <SelectItem key={o.gtin} value={o.productName}>
                      {o.productName}
                    </SelectItem>
                  ))}
                </SelectContent>
              </Select>
            </Field>
          ) : (
            <Field
              label={t('warehouse.stockDocs.line.batchSelect')}
              required
              hint={batch ? batch.productName : undefined}
              error={touched && errors.batch ? required : undefined}
            >
              <Select value={batchNo} onValueChange={pickBatch}>
                <SelectTrigger className='w-full min-w-0' aria-invalid={touched && errors.batch}>
                  <SelectValue placeholder={t('warehouse.stockDocs.line.batchPlaceholder')} />
                </SelectTrigger>
                <SelectContent>
                  {line && !batches.data?.some(b => b.batchNo === line.batchNo) ? (
                    <SelectItem value={line.batchNo}>{line.batchNo}</SelectItem>
                  ) : null}
                  {(batches.data ?? []).map(b => (
                    <SelectItem key={b.id} value={b.batchNo} disabled={b.onHand - b.blocked <= 0}>
                      <span className='type-mono'>{b.batchNo}</span>
                      <span className='text-muted-foreground'>
                        {t('warehouse.stockDocs.line.batchOption', {
                          product: b.productName,
                          qty: formatNumber(b.onHand - b.blocked),
                        })}
                      </span>
                    </SelectItem>
                  ))}
                </SelectContent>
              </Select>
            </Field>
          )}
          <Field
            label={t('warehouse.stockDocs.line.quantity')}
            required
            hint={
              available !== undefined
                ? t('warehouse.stockDocs.line.available', { qty: formatNumber(available), unit: offer?.unit ?? 'szt.' })
                : (offer?.unit ?? 'szt.')
            }
            error={touched && errors.quantity ? t('warehouse.stockDocs.line.quantityInvalid') : undefined}
          >
            <Input
              inputMode='numeric'
              value={quantity}
              onChange={e => setQuantity(e.target.value)}
              aria-invalid={touched && errors.quantity}
            />
          </Field>
          {receipt ? (
            <>
              <Field
                label={t('warehouse.stockDocs.line.price')}
                required
                error={touched && errors.price ? t('warehouse.stockDocs.line.priceInvalid') : undefined}
              >
                <Input
                  inputMode='decimal'
                  value={price}
                  onChange={e => setPrice(e.target.value)}
                  suffix='zł'
                  aria-invalid={touched && errors.price}
                />
              </Field>
              <Field
                label={t('warehouse.stockDocs.line.batchNo')}
                required
                error={touched && errors.batch ? required : undefined}
              >
                <Input
                  className='font-mono'
                  value={batchNo}
                  onChange={e => setBatchNo(e.target.value)}
                  aria-invalid={touched && errors.batch}
                />
              </Field>
            </>
          ) : (
            <Field label={t('warehouse.stockDocs.line.unitCost')}>
              <Input readOnly value={batch || line ? formatMoney(batch?.unitCost ?? line!.price) : ''} />
            </Field>
          )}
        </div>
        {receipt ? (
          <Field label={t('warehouse.stockDocs.line.expiresAt')}>
            <DatePicker
              mode='single'
              value={expiresAt}
              onChange={setExpiresAt}
              placeholder={t('warehouse.stockDocs.line.noExpiry')}
            />
          </Field>
        ) : null}
        <p className='type-caption flex items-start gap-2 rounded-md bg-muted px-3 py-2.5 text-muted-foreground'>
          <ScanBarcode aria-hidden className='size-4 shrink-0' />
          {t(`warehouse.stockDocs.line.${receipt ? 'hintReceipt' : 'hintIssue'}`)}
        </p>
      </FormDialog>
      <ScanDialog
        open={scanOpen}
        onOpenChange={setScanOpen}
        title={t('warehouse.stockDocs.line.scanTitle')}
        description={t('warehouse.stockDocs.line.scanDescription')}
        isValidFormat={isGtin}
        validate={code =>
          OFFER_OPTIONS.some(o => o.gtin === code.trim()) ? null : t('warehouse.stockDocs.line.scanUnknown')
        }
        onDetected={code => {
          const found = OFFER_OPTIONS.find(o => o.gtin === code.trim());
          if (found) pickOffer(found.productName);
          setScanOpen(false);
        }}
      />
    </>
  );
}
