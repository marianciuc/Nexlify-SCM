import type { DeliveryMode, SalesOrderDelivery, SalesOrderDeliveryInput } from '@/api/trade';

/** The delivery block of the sales order form as typed (all strings, coordinates as numbers). */
export interface DeliveryDraft {
  mode: DeliveryMode;
  street: string;
  postalCode: string;
  city: string;
  lat: number | null;
  lng: number | null;
  date: string;
  windowFrom: string;
  windowTo: string;
  note: string;
}

export const EMPTY_DELIVERY: DeliveryDraft = {
  mode: 'PICKUP',
  street: '',
  postalCode: '',
  city: '',
  lat: null,
  lng: null,
  date: '',
  windowFrom: '08:00',
  windowTo: '16:00',
  note: '',
};

export function draftFromServer(d: SalesOrderDelivery | undefined | null): DeliveryDraft {
  if (!d) return EMPTY_DELIVERY;
  return {
    mode: d.mode,
    street: d.street ?? '',
    postalCode: d.postalCode ?? '',
    city: d.city ?? '',
    lat: d.lat,
    lng: d.lng,
    date: d.date ?? '',
    windowFrom: d.windowFrom ?? '08:00',
    windowTo: d.windowTo ?? '16:00',
    note: d.note ?? '',
  };
}

/** The `delivery` body of the order; a pickup carries only its mode. */
export function draftToInput(d: DeliveryDraft): SalesOrderDeliveryInput {
  if (d.mode === 'PICKUP') return { mode: 'PICKUP' };
  return {
    mode: 'OWN_FLEET',
    street: d.street.trim() || null,
    postalCode: d.postalCode.trim() || null,
    city: d.city.trim() || null,
    lat: d.lat,
    lng: d.lng,
    date: d.date || null,
    windowFrom: d.windowFrom || null,
    windowTo: d.windowTo || null,
    note: d.note.trim() || null,
  };
}

/** Confirming an own-fleet order needs a full address with coordinates (the server answers 422 otherwise). */
export function deliveryBlocksConfirm(d: DeliveryDraft): boolean {
  if (d.mode !== 'OWN_FLEET') return false;
  return !d.street.trim() || !d.postalCode.trim() || !d.city.trim() || d.lat === null || d.lng === null;
}
