import { DEMO_PROPOSAL_DRAFT, type NewProductDraft } from '@/api/catalog';
import { fixturesEnabled } from '@/api/fixtures-mode';
import type { WizardStep } from '@/components/wizard/WizardStepper';

/** `?step=` values of `/supplier/catalog/new` (82: SCR-206…211). */
export const NEW_PRODUCT_STEPS = ['find', 'offer', 'proposal', 'price', 'stock', 'review'] as const;
export type NewProductStep = (typeof NEW_PRODUCT_STEPS)[number];

export const isNewProductStep = (value: unknown): value is NewProductStep =>
  typeof value === 'string' && (NEW_PRODUCT_STEPS as readonly string[]).includes(value);

export function emptyDraft(): NewProductDraft {
  return {
    mode: 'proposal',
    masterProduct: null,
    product: {
      name: '',
      brand: '',
      gtin: '',
      category: '',
      unit: '',
      attributes: { capacity: '', ph: '', adrClass: 'none', sds: 'missing' },
      grossWeightKg: '',
      dimensionsMm: '',
      perPallet: 1,
      photos: [],
    },
    offer: { sku: '', batchPolicy: 'FIFO', moq: 1, multiple: 1, warehouseId: '' },
    price: { mode: 'manual', netPrice: '', unitCost: '', markupPct: '', tiers: [{ minQty: 1, unitPrice: '' }] },
    stock: { later: false, warehouseId: '', quantity: 0, batch: '', expiry: '', location: '' },
    bestSimilarity: 0,
  };
}

/** Fixture mode starts from the PF-03 demo product so the flow is clickable end to end. */
export const initialDraft = (): NewProductDraft => (fixturesEnabled() ? DEMO_PROPOSAL_DRAFT() : emptyDraft());

/** Wizard stepper (Produkt → Ceny → Stany → Podsumowanie) for the current step. */
export function wizardSteps(step: NewProductStep, labels: Record<'product' | 'price' | 'stock' | 'review', string>): WizardStep[] {
  const order = ['product', 'price', 'stock', 'review'] as const;
  const current = step === 'offer' || step === 'proposal' || step === 'find' ? 0 : order.indexOf(step as 'price' | 'stock' | 'review');
  return order.map((id, index) => ({
    id,
    label: labels[id],
    state: index < current ? 'done' : index === current ? 'current' : 'todo',
  }));
}

/** Step index (1-based) shown in "Krok 2 z 4". */
export const stepNumber = (step: NewProductStep) => ({ find: 1, offer: 1, proposal: 1, price: 2, stock: 3, review: 4 })[step];

export const CATEGORY_OPTIONS = ['Chemia › Środki czyszczące', 'Chemia › Odtłuszczacze', 'Opakowania › Folie', 'Opakowania › Taśmy', 'BHP › Rękawice'];
export const UNIT_OPTIONS = ['szt.', 'szt. (kanister 5 l)', 'szt. (kanister 10 l)', 'szt. (butelka 750 ml)', 'rolka', 'opak.'];
