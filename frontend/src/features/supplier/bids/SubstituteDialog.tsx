import { Plus } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import type { SellerOffer } from '@/api/catalog';
import type { BidSubstitute } from '@/api/rfq';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { DataTable } from '@/components/data/DataTable';
import { CountedTextarea } from '@/components/forms/CountedTextarea';
import { Field } from '@/components/forms/FormField';
import { FormDialog } from '@/components/overlays/FormDialog';
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from '@/components/ui/select';
import { formatMoney, formatQuantity } from '@/lib/format';


interface CompareRow {
  key: string;
  label: string;
  requested: string;
  replacement: string;
}

export interface SubstituteTarget {
  lineName: string;
  quantity: number;
  /** Offer currently used for the line (attributes of the requested product). */
  offer: SellerOffer | null;
  unitPrice: string;
}

/** DLG-212 Zamiennik (84 DLG-212.01 Dodaj zamiennik → toast, .02 Anuluj). */
export function SubstituteDialog({
  open,
  onOpenChange,
  target,
  offers,
  onAdd,
}: {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  target: SubstituteTarget | null;
  offers: SellerOffer[];
  onAdd: (substitute: BidSubstitute) => void;
}) {
  const { t } = useTranslation();
  const candidates = React.useMemo(
    () => offers.filter((o) => o.status === 'ACTIVE' && o.id !== target?.offer?.id),
    [offers, target?.offer?.id],
  );
  const [offerId, setOfferId] = React.useState('');
  const [reason, setReason] = React.useState('');
  const [touched, setTouched] = React.useState(false);

  React.useEffect(() => {
    if (!open) return;
    setOfferId('');
    setReason('');
    setTouched(false);
  }, [open]);

  // Suggest an offer from the same category until the seller picks one (also when opened from the URL before data).
  const suggested = candidates.find((o) => o.category === target?.offer?.category)?.id ?? '';
  const selectedId = offerId || suggested;
  const replacement = candidates.find((o) => o.id === selectedId) ?? null;
  const rows = React.useMemo<CompareRow[]>(() => {
    const keys = [...new Set([...Object.keys(target?.offer?.attributes ?? {}), ...Object.keys(replacement?.attributes ?? {})])];
    const attrRows = keys.map((key) => ({
      key,
      label: t(`supplier.sales.substitute.attributes.${key}`, { defaultValue: key }),
      requested: target?.offer?.attributes[key] ?? '—',
      replacement: replacement?.attributes[key] ?? '—',
    }));
    return [
      ...attrRows,
      {
        key: 'price',
        label: t('supplier.sales.substitute.price'),
        requested: target ? formatMoney(target.unitPrice) : '—',
        replacement: replacement ? formatMoney(replacement.netPrice) : '—',
      },
    ];
  }, [replacement, target, t]);

  const columns = React.useMemo<DataTableColumn<CompareRow>[]>(
    () => [
      { id: 'label', header: t('supplier.sales.substitute.attribute'), meta: { label: t('supplier.sales.substitute.attribute') }, cell: ({ row }) => row.original.label },
      {
        id: 'requested',
        header: t('supplier.sales.substitute.requested'),
        meta: { label: t('supplier.sales.substitute.requested'), width: '30%' },
        cell: ({ row }) => row.original.requested,
      },
      {
        id: 'replacement',
        header: t('supplier.sales.substitute.replacement'),
        meta: { label: t('supplier.sales.substitute.replacement'), width: '30%', cellClassName: 'font-semibold' },
        cell: ({ row }) => row.original.replacement,
      },
    ],
    [t],
  );

  const productError = touched && !replacement ? t('supplier.sales.substitute.productRequired') : undefined;
  const reasonError = touched && !reason.trim() ? t('supplier.sales.substitute.reasonRequired') : undefined;

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      size='lg'
      title={t('supplier.sales.substitute.title')}
      description={
        target
          ? t('supplier.sales.substitute.description', { line: target.lineName, quantity: formatQuantity(target.quantity, 'szt.') })
          : undefined
      }
      submitLabel={
        <>
          <Plus aria-hidden />
          {t('supplier.sales.substitute.submit')}
        </>
      }
      onSubmit={(event) => {
        event.preventDefault();
        setTouched(true);
        if (!replacement || !reason.trim()) return;
        onAdd({ offerId: replacement.id, name: replacement.productName, sku: replacement.sku, reason: reason.trim(), unitPrice: replacement.netPrice });
      }}
    >
      <Field label={t('supplier.sales.substitute.product')} required error={productError}>
        <Select value={selectedId} onValueChange={setOfferId}>
          <SelectTrigger className='w-full sm:w-60'>
            <SelectValue placeholder={t('supplier.sales.substitute.productPlaceholder')} />
          </SelectTrigger>
          <SelectContent>
            {candidates.map((o) => (
              <SelectItem key={o.id} value={o.id}>
                {o.productName}
              </SelectItem>
            ))}
          </SelectContent>
        </Select>
      </Field>
      <Field label={t('supplier.sales.substitute.reason')} required error={reasonError}>
        <CountedTextarea
          maxLength={500}
          value={reason}
          placeholder={t('supplier.sales.substitute.reasonPlaceholder')}
          onChange={(event) => setReason(event.target.value)}
        />
      </Field>
      <DataTable label={t('supplier.sales.substitute.table')} columns={columns} data={rows} getRowId={(r) => r.key} density='compact' />
    </FormDialog>
  );
}
