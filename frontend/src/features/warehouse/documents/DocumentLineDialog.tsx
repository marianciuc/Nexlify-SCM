import { Plus, ScanBarcode } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import {
  suggestBatchNo,
  useIssuableBatchesQuery,
  type StockDocFormType,
  type StockDocLineInput,
} from '@/api/warehouse/documents';
import {
  findProductByGtin,
  useProductQuery,
  useProductUnitsQuery,
  type ProductView,
} from '@/api/warehouse/products';
import { InfoNote } from '@/components/feedback/Notice';
import { DatePicker } from '@/components/forms/DatePicker';
import { Field } from '@/components/forms/FormField';
import { FormDialog } from '@/components/overlays/FormDialog';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from '@/components/ui/select';
import { useCan } from '@/lib/access';
import { formatMoney, formatNumber, toIsoDay } from '@/lib/format';

import { ProductPicker } from '../products/ProductPicker';
import { ScanDialog } from '../shared/ScanDialog';

import { parseDecimal } from './form-model';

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
/** Base unit sentinel of the unit select (the product's own base unit). */
const BASE = '__base__';
/** Largest quantity the API takes (Java `int`). */
export const MAX_INT = 2_147_483_647;

interface UnitChoice {
  /** `BASE` = the base unit, otherwise the unit code. */
  value: string;
  label: string;
  factor: number;
}

/**
 * DLG-305 Pozycja PZ (84 DLG-305.01 Skanuj → DLG-207, .02 Dodaj, .03 Anuluj). Receipts (PZ / PW) pick a company
 * product (searched through the API, or created in place) and enter quantity and price in the base unit or in one
 * of its additional units; issues (RW / MM, SCR-308.02) pick an existing batch.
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
  const canCreateProduct = useCan('product.create');
  const batches = useIssuableBatchesQuery(warehouseCode, open && !receipt);
  // A line of an order line issues THAT product: the batches of other products would be refused by the server.
  const issuable = (batches.data ?? []).filter(b => !line?.orderLineId || b.productName === line.productName);
  // `undefined` = the user has not touched the picker: the line's own product (when editing) applies.
  const [picked, setPicked] = React.useState<ProductView | null | undefined>(undefined);
  const lineProduct = useProductQuery(open && receipt ? line?.productId : undefined);
  const product = picked !== undefined ? picked : (lineProduct.data ?? null);
  const productUnits = useProductUnitsQuery(open && receipt ? product?.id : undefined);
  const [unit, setUnit] = React.useState(BASE);
  const [quantity, setQuantity] = React.useState('');
  const [price, setPrice] = React.useState('');
  const [priceTouched, setPriceTouched] = React.useState(false);
  const [batchNo, setBatchNo] = React.useState('');
  const [expiresAt, setExpiresAt] = React.useState<Date | undefined>(undefined);
  const [touched, setTouched] = React.useState(false);
  const [scanOpen, setScanOpen] = React.useState(false);
  const [scanMiss, setScanMiss] = React.useState<string | null>(null);

  React.useEffect(() => {
    if (!open) return;
    const entered = Boolean(line?.enteredUnit && line.enteredQuantity != null);
    setPicked(undefined);
    setUnit(entered ? line!.enteredUnit! : BASE);
    // a line split from an order line starts without a quantity (0): the user types the quantity of the new batch
    setQuantity(line && line.quantity > 0 ? formatNumber(entered ? line.enteredQuantity! : line.quantity) : '');
    // a price the server did not send (no cost right) is not 0,00: the field stays empty and says so
    setPrice(
      line && !line.priceHidden
        ? (entered && line.enteredPrice ? line.enteredPrice : line.price).replace('.', ',')
        : ''
    );
    setPriceTouched(Boolean(line));
    setBatchNo(line?.batchNo ?? '');
    setExpiresAt(line?.expiresAt ? new Date(`${line.expiresAt}T12:00:00`) : undefined);
    setTouched(false);
    setScanMiss(null);
    // eslint-disable-next-line react-hooks/exhaustive-deps -- reset only when the dialog opens
  }, [open, line?.id]);

  const unitChoices = React.useMemo<UnitChoice[]>(
    () =>
      product
        ? [
            { value: BASE, label: product.baseUnitLabel, factor: 1 },
            ...(productUnits.data ?? []).map(u => ({
              value: u.unitCode,
              label: u.label,
              factor: u.factor,
            })),
          ]
        : [],
    [product, productUnits.data]
  );
  const chosen = unitChoices.find(u => u.value === unit) ?? unitChoices[0];
  const factor = chosen?.factor ?? 1;
  const batch = batches.data?.find(b => b.batchNo === batchNo);
  const available = batch ? batch.onHand - batch.blocked : undefined;
  const qty = parseDecimal(quantity);
  const unitPrice = parseDecimal(price);
  const baseUnitLabel = product?.baseUnitLabel ?? line?.unit ?? 'szt.';
  // A saved line no product was resolved for (no productId) shows its name read-only until a product is picked again.
  const legacyLine = receipt && Boolean(line) && !line?.productId && picked === undefined;

  const defaultPrice = (p: ProductView, f: number) =>
    p.unitCost ? (p.unitCost * f).toFixed(2).replace('.', ',') : '';
  const pickProduct = (next: ProductView | null) => {
    setPicked(next);
    setUnit(BASE);
    setScanMiss(null);
    if (!next || !receipt) return;
    // Quantity stays as typed; price and batch number are only suggested when empty.
    if (!priceTouched || !price) {
      setPrice(defaultPrice(next, 1));
      setPriceTouched(false);
    }
    if (!batchNo || !line) {
      const prefix = next.sku.trim().charAt(0).toUpperCase() || 'P';
      setBatchNo(suggestBatchNo(prefix, date, takenBatchNos));
    }
  };
  const pickUnit = (value: string) => {
    setUnit(value);
    const next = unitChoices.find(u => u.value === value);
    if (product && next && !priceTouched) setPrice(defaultPrice(product, next.factor));
  };
  const pickBatch = (no: string) => {
    const next = batches.data?.find(b => b.batchNo === no);
    setBatchNo(no);
    if (next) setPrice(next.unitCost.replace('.', ','));
  };

  // A line whose price the server hid from this role keeps it there: saving sends no price and the server keeps the
  // stored one, as long as the product and the unit stay the same (otherwise the price is asked for, like for a new line).
  const sameProduct = !line?.productId || !product || product.id === line.productId;
  const sameUnit = unit === (line?.enteredUnit && line.enteredQuantity != null ? line.enteredUnit : BASE);
  const keepHiddenPrice = Boolean(line?.priceHidden) && sameProduct && sameUnit;

  const errors = {
    product: receipt && !product,
    batch: !batchNo.trim() || (!receipt && !batch && !line),
    quantity: qty === null || qty <= 0 || !Number.isInteger(qty),
    quantityTooBig: qty !== null && Number.isInteger(qty) && qty * factor > MAX_INT,
    price: receipt && !keepHiddenPrice && (unitPrice === null || unitPrice <= 0),
  };
  const invalid = Object.values(errors).some(Boolean);
  const quantityError = errors.quantity
    ? t('warehouse.stockDocs.line.quantityInvalid')
    : errors.quantityTooBig
      ? t('warehouse.stockDocs.line.quantityTooBig', { max: formatNumber(MAX_INT) })
      : undefined;
  const required = t('warehouse.stockDocs.line.required');

  const submit = () => {
    setTouched(true);
    if (invalid) return;
    const inBase = factor === 1;
    if (receipt) {
      const p = product!;
      const basePrice = unitPrice! / factor;
      onSubmit({
        id: line?.id ?? `l-${Date.now().toString(36)}`,
        productId: p.id,
        productName: p.name,
        shortName: p.name,
        gtin: p.gtin ?? undefined,
        unit: p.baseUnitLabel,
        batchNo: batchNo.trim(),
        expiresAt: expiresAt ? toIsoDay(expiresAt) : null,
        quantity: qty! * factor,
        price: keepHiddenPrice ? line!.price : basePrice.toFixed(inBase ? 2 : 4),
        priceHidden: keepHiddenPrice ? true : undefined,
        weightKgPerUnit: p.weightKg ?? 1,
        enteredQuantity: inBase ? null : qty!,
        enteredUnit: inBase ? null : chosen!.value,
        enteredUnitLabel: inBase ? null : chosen!.label,
        enteredPrice: keepHiddenPrice ? null : inBase ? null : unitPrice!.toFixed(2),
        // the line of the order this line fulfils survives an edit (a document of an order matches it by this id)
        ...(line?.orderLineId ? { orderLineId: line.orderLineId } : {}),
      });
    } else {
      onSubmit({
        id: line?.id ?? `l-${Date.now().toString(36)}`,
        productId: line?.productId,
        productName: batch?.productName ?? line!.productName,
        shortName: batch?.productName ?? line?.shortName ?? '',
        gtin: batch?.gtin ?? line?.gtin,
        unit: line?.unit ?? 'szt.',
        batchNo: batchNo.trim(),
        expiresAt: batch?.expiresAt ?? line?.expiresAt ?? null,
        quantity: qty!,
        price: batch?.unitCost ?? line!.price,
        priceHidden: line?.priceHidden && !batch ? true : undefined,
        weightKgPerUnit: line?.weightKgPerUnit ?? 1,
        ...(line?.orderLineId ? { orderLineId: line.orderLineId } : {}),
      });
    }
    onOpenChange(false);
  };

  const equivalent =
    receipt && chosen && factor > 1 && qty !== null && qty > 0
      ? t('warehouse.stockDocs.line.baseEquivalent', {
          qty: formatNumber(qty),
          unit: chosen.label,
          base: formatNumber(qty * factor),
          baseUnit: baseUnitLabel,
        })
      : null;

  return (
    <>
      <FormDialog
        open={open}
        onOpenChange={onOpenChange}
        title={t('warehouse.stockDocs.line.title', { type: docType })}
        description={t(
          `warehouse.stockDocs.line.${receipt ? 'descriptionReceipt' : 'descriptionIssue'}`
        )}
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
              label={t('warehouse.stockDocs.line.product')}
              required
              hint={
                legacyLine
                  ? t('warehouse.stockDocs.line.productRepickHint')
                  : product?.gtin
                    ? `GTIN ${product.gtin}`
                    : undefined
              }
              error={
                scanMiss ??
                (touched && errors.product
                  ? legacyLine
                    ? t('warehouse.stockDocs.line.productRepickHint')
                    : required
                  : undefined)
              }
              className='sm:col-span-2'
            >
              {legacyLine ? (
                <div className='flex flex-wrap items-center gap-2'>
                  <Input
                    readOnly
                    value={line?.productName ?? ''}
                    aria-label={t('warehouse.stockDocs.line.product')}
                    className='min-w-0 flex-1'
                  />
                  <Button type='button' variant='outline' onClick={() => pickProduct(null)}>
                    {t('warehouse.stockDocs.line.productRepick')}
                  </Button>
                </div>
              ) : (
                <ProductPicker
                  value={product}
                  onChange={pickProduct}
                  allowCreate={canCreateProduct}
                />
              )}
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
                  {issuable.map(b => (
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
          {receipt && unitChoices.length > 1 ? (
            <Field label={t('warehouse.stockDocs.line.unit')}>
              <Select value={chosen?.value ?? BASE} onValueChange={pickUnit}>
                <SelectTrigger
                  className='w-full min-w-0'
                  aria-label={t('warehouse.stockDocs.line.unit')}
                >
                  <SelectValue />
                </SelectTrigger>
                <SelectContent>
                  {unitChoices.map(u => (
                    <SelectItem key={u.value} value={u.value}>
                      {u.factor === 1
                        ? t('warehouse.stockDocs.line.unitBase', { unit: u.label })
                        : t('warehouse.stockDocs.line.unitOption', {
                            unit: u.label,
                            factor: formatNumber(u.factor),
                            baseUnit: baseUnitLabel,
                          })}
                    </SelectItem>
                  ))}
                </SelectContent>
              </Select>
            </Field>
          ) : null}
          <Field
            label={t('warehouse.stockDocs.line.quantity')}
            required
            hint={
              equivalent ??
              (available !== undefined
                ? t('warehouse.stockDocs.line.available', {
                    qty: formatNumber(available),
                    unit: baseUnitLabel,
                  })
                : (chosen?.label ?? baseUnitLabel))
            }
            error={touched ? quantityError : undefined}
          >
            <Input
              inputMode='numeric'
              value={quantity}
              onChange={e => setQuantity(e.target.value)}
              aria-invalid={touched && Boolean(quantityError)}
            />
          </Field>
          {receipt ? (
            <>
              {keepHiddenPrice ? (
                <Field label={t('warehouse.stockDocs.line.price')} hint={t('warehouse.stockDocs.line.priceKept')}>
                  <Input readOnly value={t('warehouse.stockDocs.lines.priceHiddenShort')} data-testid='price-kept' />
                </Field>
              ) : (
              <Field
                label={t('warehouse.stockDocs.line.price')}
                required
                hint={
                  line?.priceHidden
                    ? t('warehouse.stockDocs.line.priceHidden')
                    : factor > 1 && chosen
                      ? t('warehouse.stockDocs.line.pricePer', { unit: chosen.label })
                      : undefined
                }
                error={
                  touched && errors.price ? t('warehouse.stockDocs.line.priceInvalid') : undefined
                }
              >
                <Input
                  inputMode='decimal'
                  value={price}
                  onChange={e => {
                    setPrice(e.target.value);
                    setPriceTouched(true);
                  }}
                  suffix='zł'
                  placeholder={line?.priceHidden ? t('warehouse.stockDocs.line.priceHiddenPlaceholder') : undefined}
                  aria-invalid={touched && errors.price}
                />
              </Field>
              )}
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
              <Input
                readOnly
                value={batch || line ? formatMoney(batch?.unitCost ?? line!.price) : ''}
              />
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
        <InfoNote icon={ScanBarcode} iconClassName='mt-0'>
          {t(`warehouse.stockDocs.line.${receipt ? 'hintReceipt' : 'hintIssue'}`)}
        </InfoNote>
      </FormDialog>
      <ScanDialog
        open={scanOpen}
        onOpenChange={setScanOpen}
        title={t('warehouse.stockDocs.line.scanTitle')}
        description={t('warehouse.stockDocs.line.scanDescription')}
        isValidFormat={isGtin}
        onDetected={code => {
          setScanOpen(false);
          void findProductByGtin(code).then(
            found =>
              found ? pickProduct(found) : setScanMiss(t('warehouse.stockDocs.line.scanUnknown')),
            () => setScanMiss(t('warehouse.stockDocs.line.scanUnknown'))
          );
        }}
      />
    </>
  );
}
