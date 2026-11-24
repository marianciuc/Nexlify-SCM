import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { useForm } from 'react-hook-form';
import { afterEach, beforeAll, describe, expect, it, vi } from 'vitest';

import { initTestI18n } from '@/components/data/test-i18n';

import { type PriceTier, priceTiersSchema, TierPriceTable, TierPriceTableField, validateTiers } from '../TierPriceTable';

beforeAll(() => initTestI18n('pl'));
afterEach(cleanup);

const TIERS: PriceTier[] = [
  { minQty: 1, unitPrice: '24.90' },
  { minQty: 50, unitPrice: '23.40' },
  { minQty: 200, unitPrice: '21.90' },
];

describe('validateTiers', () => {
  it('accepts increasing quantities with decreasing prices', () => {
    expect(validateTiers(TIERS)).toEqual([]);
    expect(priceTiersSchema.safeParse(TIERS).success).toBe(true);
  });

  it('flags a price that does not decrease', () => {
    const issues = validateTiers([TIERS[0]!, TIERS[1]!, { minQty: 200, unitPrice: '23,90' }]);
    expect(issues).toEqual([{ index: 2, field: 'unitPrice', code: 'priceNotDecreasing', prevQty: 50 }]);
  });

  it('flags non-increasing quantities, empty and non-positive values', () => {
    const issues = validateTiers([
      { minQty: 0, unitPrice: '10' },
      { minQty: 50, unitPrice: '' },
      { minQty: 50, unitPrice: '-1' },
    ]);
    expect(issues.map(i => `${i.index}.${i.field}.${i.code}`)).toEqual([
      '0.minQty.qtyInvalid',
      '1.unitPrice.priceInvalid',
      '2.minQty.qtyNotIncreasing',
      '2.unitPrice.priceInvalid',
    ]);
    expect(priceTiersSchema.safeParse([{ minQty: 1, unitPrice: '5' }, { minQty: 1, unitPrice: '4' }]).success).toBe(false);
  });
});

function EditHarness({ onSubmit }: { onSubmit: (v: { tiers: PriceTier[] }) => void }) {
  const form = useForm<{ tiers: PriceTier[] }>({ defaultValues: { tiers: TIERS } });
  return (
    <form onSubmit={form.handleSubmit(onSubmit)}>
      <TierPriceTableField control={form.control} name='tiers' />
      <button type='submit'>Zapisz</button>
    </form>
  );
}

describe('TierPriceTable', () => {
  it('read mode lists tiers with formatted quantities and prices', () => {
    render(<TierPriceTable tiers={TIERS} />);
    expect(screen.getByText('od 50 szt.')).toBeTruthy();
    expect(screen.getByText('21,90 zł')).toBeTruthy();
  });

  it('edit mode shows the Error state and blocks submit when a price does not decrease', async () => {
    const onSubmit = vi.fn();
    const { container } = render(<EditHarness onSubmit={onSubmit} />);
    expect(container.querySelector('[data-mode="Edit"]')).not.toBeNull();

    const price3 = screen.getByLabelText('Próg 3: cena netto');
    fireEvent.change(price3, { target: { value: '23,90' } });

    expect(await screen.findByRole('alert')).toBeTruthy();
    expect(screen.getByRole('alert').textContent?.replace(/\u00a0/g, ' ')).toContain('Cena musi maleć wraz z ilością (200 szt. > 50 szt.).');
    expect(container.querySelector('[data-mode="Error"]')).not.toBeNull();
    expect(price3.getAttribute('aria-invalid')).toBe('true');

    fireEvent.click(screen.getByText('Zapisz'));
    await new Promise(r => setTimeout(r, 0));
    expect(onSubmit).not.toHaveBeenCalled();

    fireEvent.change(price3, { target: { value: '21,90' } });
    expect(screen.queryByRole('alert')).toBeNull();
  });

  it('adds and removes tiers (the first tier cannot be removed)', () => {
    render(<EditHarness onSubmit={() => undefined} />);
    expect(screen.queryByLabelText('Usuń próg 1')).toBeNull();
    fireEvent.click(screen.getByText('Dodaj próg'));
    expect(screen.getByLabelText('Próg 4: od ilości')).toBeTruthy();
    fireEvent.click(screen.getByLabelText('Usuń próg 4'));
    expect(screen.queryByLabelText('Próg 4: od ilości')).toBeNull();
  });
});
