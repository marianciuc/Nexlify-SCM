import { Save } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { applyMarkup, marginPct, MIN_MARGIN_PCT, ruleFor } from '@/api/catalog/seller-pricing-math';
import { useMarkupRulesQuery, useSaveMarkupRuleMutation } from '@/api/catalog/seller-pricing-queries';
import type { MarkupRule, MarkupRounding, MarkupScope } from '@/api/catalog/seller-pricing-types';
import { useSellerOffersQuery } from '@/api/catalog/seller-queries';
import { Field } from '@/components/forms/FormField';
import { NumberStepper } from '@/components/forms/NumberStepper';
import { KeyValueList } from '@/components/layout/KeyValueList';
import { FormDialog, type OperationError } from '@/components/overlays/FormDialog';
import { toast } from '@/components/overlays/toast';
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select';
import { formatMoney } from '@/lib/format';

import { pct, sellerErrorCopy } from '../common/sales';

import { ruleScopeLabel } from './format';

const ROUNDINGS: MarkupRounding[] = ['0.01', '0.05', '0.10', '1.00'];
const encode = (scope: MarkupScope, target: string | null) => (scope === 'all' ? 'all' : `${scope}:${target}`);
const decode = (value: string): { scope: MarkupScope; target: string | null } => {
  if (value === 'all') return { scope: 'all', target: null };
  const [scope, ...rest] = value.split(':');
  return { scope: scope as MarkupScope, target: rest.join(':') };
};

/** DLG-205 Reguła narzutu: scope, markup, minimum margin (≥ 5 %, X1), rounding, live example and affected offers. */
export function MarkupRuleDialog({
  open,
  onOpenChange,
  rule,
}: {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  rule: MarkupRule | null;
  offersCount?: Record<string, number>;
}) {
  const { t } = useTranslation();
  const offersQuery = useSellerOffersQuery();
  const rulesQuery = useMarkupRulesQuery();
  const save = useSaveMarkupRuleMutation();
  const offers = React.useMemo(() => (offersQuery.data ?? []).filter((o) => o.status !== 'ARCHIVED'), [offersQuery.data]);
  const [scope, setScope] = React.useState('all');
  const [markup, setMarkup] = React.useState(20);
  const [minMargin, setMinMargin] = React.useState(MIN_MARGIN_PCT);
  const [rounding, setRounding] = React.useState<MarkupRounding>('0.10');
  const [error, setError] = React.useState<OperationError | null>(null);

  React.useEffect(() => {
    if (!open) return;
    setError(null);
    setScope(rule ? encode(rule.scope, rule.target) : 'all');
    setMarkup(rule?.markupPct ?? 20);
    setMinMargin(rule?.minMarginPct ?? MIN_MARGIN_PCT);
    setRounding(rule?.rounding ?? '0.10');
  }, [open, rule]);

  const categories = React.useMemo(() => [...new Set(offers.map((o) => o.category.split(' › ')[0]!))].sort(), [offers]);
  const decoded = decode(scope);
  const draft: MarkupRule = { id: rule?.id ?? 'draft', ...decoded, markupPct: markup, minMarginPct: minMargin, rounding, exampleCost: rule?.exampleCost ?? '14.80' };
  const preview = React.useMemo(() => {
    const others = (rulesQuery.data ?? []).filter((r) => r.id !== draft.id);
    const covered = offers.filter((o) => ruleFor(o, [...others, draft])?.id === draft.id);
    const cost = decoded.scope === 'product' ? offers.find((o) => o.id === decoded.target)?.unitCost : covered[0]?.unitCost;
    const exampleCost = cost ?? draft.exampleCost;
    const price = applyMarkup(exampleCost, markup, rounding);
    return { covered: covered.length, cost: exampleCost, price, margin: marginPct(price, exampleCost) };
    // `draft` is rebuilt every render; its fields are the dependencies.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [rulesQuery.data, offers, scope, markup, minMargin, rounding, rule]);

  const minError = minMargin < MIN_MARGIN_PCT ? t('supplier.sales.markupRule.minError', { min: MIN_MARGIN_PCT }) : undefined;

  const onSubmit = async () => {
    if (minError) return;
    try {
      await save.mutateAsync({ id: rule?.id, ...decoded, markupPct: markup, minMarginPct: minMargin, rounding, exampleCost: preview.cost });
      onOpenChange(false);
      toast.success(t('supplier.sales.markupRule.toast'));
    } catch (e) {
      setError(sellerErrorCopy(t, e, { margin: pct(minMargin) }));
    }
  };

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      title={t('supplier.sales.markupRule.title')}
      description={ruleScopeLabel(draft, t, offers)}
      submitLabel={
        <>
          <Save aria-hidden />
          {t('supplier.sales.markupRule.submit')}
        </>
      }
      submitting={save.isPending}
      error={error}
      onSubmit={() => void onSubmit()}
    >
      <div className='grid gap-4 sm:grid-cols-2'>
        <Field id='dlg205-scope' label={t('supplier.sales.markupRule.scope')}>
          <Select value={scope} onValueChange={setScope}>
            <SelectTrigger id='dlg205-scope' className='w-full'>
              <SelectValue />
            </SelectTrigger>
            <SelectContent>
              <SelectItem value='all'>{t('supplier.sales.markup.scope.all')}</SelectItem>
              {categories.map((c) => (
                <SelectItem key={c} value={`category:${c}`}>
                  {t('supplier.sales.markup.scope.category', { name: c })}
                </SelectItem>
              ))}
              {offers.map((o) => (
                <SelectItem key={o.id} value={`product:${o.id}`}>
                  {t('supplier.sales.markup.scope.product', { name: o.productName })}
                </SelectItem>
              ))}
            </SelectContent>
          </Select>
        </Field>
        <Field label={t('supplier.sales.markupRule.markup')}>
          <NumberStepper value={markup} onValueChange={setMarkup} min={0} max={300} unit='%' hint='%' />
        </Field>
        <Field label={t('supplier.sales.markupRule.minMargin')} error={minError}>
          <NumberStepper value={minMargin} onValueChange={setMinMargin} min={0} max={90} unit='%' hint={minError ? null : '%'} />
        </Field>
        <Field id='dlg205-rounding' label={t('supplier.sales.markupRule.rounding')}>
          <Select value={rounding} onValueChange={(v) => setRounding(v as MarkupRounding)}>
            <SelectTrigger id='dlg205-rounding' className='w-full'>
              <SelectValue />
            </SelectTrigger>
            <SelectContent>
              {ROUNDINGS.map((r) => (
                <SelectItem key={r} value={r}>
                  {t('supplier.sales.markup.roundingTo', { step: formatMoney(r) })}
                </SelectItem>
              ))}
            </SelectContent>
          </Select>
        </Field>
      </div>
      <section aria-labelledby='dlg205-preview' className='flex flex-col gap-2 rounded-lg bg-muted p-4'>
        <h3 id='dlg205-preview' className='type-heading-3 text-foreground'>
          {t('supplier.sales.markupRule.preview')}
        </h3>
        <KeyValueList
          items={[
            { id: 'cost', label: t('supplier.sales.markupRule.cost'), value: formatMoney(preview.cost) },
            { id: 'price', label: t('supplier.sales.markupRule.price'), value: <span className='type-heading-3 tabular-nums'>{formatMoney(preview.price)}</span> },
            { id: 'margin', label: t('supplier.sales.markupRule.margin'), value: pct(preview.margin) },
            { id: 'offers', label: t('supplier.sales.markupRule.offers'), value: preview.covered },
          ]}
        />
      </section>
    </FormDialog>
  );
}
