import { useTranslation } from 'react-i18next';

import { useProductQuery, useProductUnitsQuery } from '@/api/warehouse/products';
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select';
import { formatNumber } from '@/lib/format';

/** The unit fields of an order line (sales and purchase lines alike). */
export interface UnitLine {
  productId: string;
  name: string;
  unit: string;
  unitLabel: string;
  baseUnit: string | null;
  baseUnitLabel: string;
}

/** Base unit of the product of a line: known from the line itself, else asked from the product (a line in a pack unit). */
export function useBaseUnit(line: UnitLine): { code: string; label: string } | null {
  const product = useProductQuery(line.baseUnit ? undefined : line.productId);
  if (line.baseUnit) return { code: line.baseUnit, label: line.baseUnitLabel };
  const p = product.data;
  return p ? { code: p.baseUnit, label: p.baseUnitLabel } : null;
}

/** A quantity counted in base units (issued, received) with its unit, as the line quantity is in the line unit. */
export function BaseQuantity({ line, value, className }: { line: UnitLine; value: number; className?: string }) {
  const base = useBaseUnit(line);
  return (
    <span className={className}>
      {formatNumber(value)}
      {base ? <span className='type-caption ml-1 text-muted-foreground'>{base.label}</span> : null}
    </span>
  );
}

/** The line unit: a select (base unit and the additional units of the product) or just its label. */
export function UnitCell({
  line,
  editable,
  onUnit,
}: {
  line: UnitLine;
  editable: boolean;
  onUnit: (unit: string, label: string, factor: number) => void;
}) {
  const { t } = useTranslation();
  const units = useProductUnitsQuery(editable ? line.productId : undefined);
  const base = useBaseUnit(editable ? line : { ...line, baseUnit: line.unit });
  const extra = units.data ?? [];
  if (!editable || extra.length === 0) return <span className='type-caption text-muted-foreground'>{line.unitLabel}</span>;
  const all = [
    ...(base ? [{ code: base.code, label: base.label, factor: 1 }] : []),
    ...extra.filter(u => u.unitCode !== base?.code).map(u => ({ code: u.unitCode, label: u.label, factor: u.factor })),
  ];
  return (
    <Select
      value={line.unit}
      onValueChange={code => {
        const u = all.find(x => x.code === code);
        if (u && code !== line.unit) onUnit(u.code, u.label, u.factor);
      }}
    >
      <SelectTrigger size='sm' className='w-full min-w-0' aria-label={t('trade.orders.unitOf', { name: line.name })}>
        <SelectValue />
      </SelectTrigger>
      <SelectContent>
        {all.map(u => (
          <SelectItem key={u.code} value={u.code}>
            {u.label}
          </SelectItem>
        ))}
      </SelectContent>
    </Select>
  );
}
