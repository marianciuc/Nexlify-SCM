import { create } from 'zustand';
import { persist } from 'zustand/middleware';

import type { PriceSource } from '@/components/money/PriceSourceTag';

/**
 * One cart line = one seller offer of a master product (SCR-104). Prices are display-only snapshots;
 * the order price is resolved again at checkout (note 82 SCR-104).
 */
export interface CartItem {
  offerId: string;
  masterProductId: string;
  productName: string;
  gtin: string;
  sellerId: string;
  sellerName: string;
  sellerCity: string;
  sellerScore: number;
  sellerVerified: boolean;
  /** Net unit price (decimal string) at the current quantity tier. */
  unitPrice: string;
  /** Previous unit price when the tier changed (SCR-104 "Cena zmieniła się"). */
  previousUnitPrice?: string;
  priceSource: PriceSource;
  quantity: number;
  moq: number;
  step: number;
  unit: string;
  deliveryFrom: string;
}

export interface SellerCartGroup {
  sellerId: string;
  sellerName: string;
  sellerCity: string;
  sellerScore: number;
  sellerVerified: boolean;
  deliveryFrom: string;
  items: CartItem[];
}

interface CartStore {
  items: CartItem[];
  /** Appends a line, or sets quantity + tier price of the existing line of the same offer (DLG-101). */
  addItem: (item: CartItem) => void;
  /** Replaces quantity + unit price (tier) of a line; remembers the previous price when it changed. */
  setLine: (offerId: string, patch: { quantity: number; unitPrice: string; priceSource?: PriceSource }) => void;
  removeItem: (offerId: string) => CartItem | undefined;
  /** Undo of a removal ("Cofnij"). */
  restoreItem: (item: CartItem, index?: number) => void;
  clearPriceChanges: () => void;
  clearCart: () => void;
}

export const useCartStore = create<CartStore>()(
  persist(
    (set, get) => ({
      items: [],

      addItem: (item) =>
        set((state) => {
          const existing = state.items.find((i) => i.offerId === item.offerId);
          if (!existing) return { items: [...state.items, item] };
          return {
            items: state.items.map((i) =>
              i.offerId === item.offerId
                ? {
                    ...i,
                    quantity: item.quantity,
                    unitPrice: item.unitPrice,
                    priceSource: item.priceSource,
                    previousUnitPrice: i.unitPrice !== item.unitPrice ? i.unitPrice : i.previousUnitPrice,
                  }
                : i
            ),
          };
        }),

      setLine: (offerId, { quantity, unitPrice, priceSource }) =>
        set((state) => ({
          items: state.items.map((i) =>
            i.offerId === offerId
              ? {
                  ...i,
                  quantity,
                  unitPrice,
                  priceSource: priceSource ?? i.priceSource,
                  previousUnitPrice: i.unitPrice !== unitPrice ? i.unitPrice : i.previousUnitPrice,
                }
              : i
          ),
        })),

      removeItem: (offerId) => {
        const removed = get().items.find((i) => i.offerId === offerId);
        set((state) => ({ items: state.items.filter((i) => i.offerId !== offerId) }));
        return removed;
      },

      restoreItem: (item, index) =>
        set((state) => {
          if (state.items.some((i) => i.offerId === item.offerId)) return state;
          const items = [...state.items];
          items.splice(index ?? items.length, 0, item);
          return { items };
        }),

      clearPriceChanges: () => set((state) => ({ items: state.items.map(({ previousUnitPrice: _p, ...i }) => i) })),

      clearCart: () => set({ items: [] }),
    }),
    // v2: line = seller offer (Figma port). Older persisted carts (SKU lines) are dropped.
    { name: 'nexlify-buyer-cart', version: 2, migrate: () => ({ items: [] }) }
  )
);

/** Lines grouped by seller, in the order sellers were first added (one order per seller). */
export function groupCartBySeller(items: ReadonlyArray<CartItem>): SellerCartGroup[] {
  const groups = new Map<string, SellerCartGroup>();
  for (const item of items) {
    const group = groups.get(item.sellerId) ?? {
      sellerId: item.sellerId,
      sellerName: item.sellerName,
      sellerCity: item.sellerCity,
      sellerScore: item.sellerScore,
      sellerVerified: item.sellerVerified,
      deliveryFrom: item.deliveryFrom,
      items: [],
    };
    group.items.push(item);
    if (item.deliveryFrom > group.deliveryFrom) group.deliveryFrom = item.deliveryFrom;
    groups.set(item.sellerId, group);
  }
  return [...groups.values()];
}

export const cartLineCount = (items: ReadonlyArray<CartItem>) => items.length;
