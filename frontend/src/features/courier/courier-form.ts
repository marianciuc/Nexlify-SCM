import type { CourierCreateInput, CourierServiceType, CourierSourceType, ParcelSize } from '@/api/logistics/courier';
import { WEIGHT_GRAMS } from '@/api/logistics/courier';

/** The form as typed: every field stays text until it is sent. */
export interface CourierDraft {
  sourceType: CourierSourceType;
  shipmentId: string;
  salesOrderId: string;
  sourceNumber: string;
  service: CourierServiceType;
  parcelSize: ParcelSize;
  /** Kilograms, comma or dot. */
  weightKg: string;
  companyName: string;
  firstName: string;
  lastName: string;
  email: string;
  phone: string;
  lockerCode: string;
  street: string;
  buildingNumber: string;
  city: string;
  postCode: string;
  reference: string;
  comments: string;
}

export const EMPTY_DRAFT: CourierDraft = {
  sourceType: 'MANUAL',
  shipmentId: '',
  salesOrderId: '',
  sourceNumber: '',
  service: 'LOCKER',
  parcelSize: 'A',
  weightKg: '',
  companyName: '',
  firstName: '',
  lastName: '',
  email: '',
  phone: '',
  lockerCode: '',
  street: '',
  buildingNumber: '',
  city: '',
  postCode: '',
  reference: '',
  comments: '',
};

/** Free text of the API: bounded and without control characters. */
// eslint-disable-next-line no-control-regex
const CONTROL = /[\u0000-\u001f\u007f]/;
const EMAIL = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;
const PHONE = /^(\+?48)?[0-9 -]{9,13}$/;
const LOCKER = /^[A-Z0-9]{3,16}$/;
const BUILDING = /^[0-9A-Za-z/\- ]{1,20}$/;
const POST_CODE = /^[0-9]{2}-[0-9]{3}$/;

/** `1,5` / `1.5` kg -> whole grams (the API takes an integer, no decimal parsing on the server); NaN when not a number. */
export function kgToGrams(value: string): number {
  const text = value.trim().replace(',', '.');
  if (!/^\d+(\.\d{1,3})?$/.test(text)) return Number.NaN;
  return Math.round(Number(text) * 1000);
}

/** Nine digits of a Polish number, with or without +48 / spaces / dashes (the API's own rule). */
export function phoneDigits(value: string): string {
  const digits = value.replace(/\D/g, '');
  return digits.length === 11 && digits.startsWith('48') ? digits.slice(2) : digits;
}

/** Message keys (`courier.form.errors.*`) by field name; an empty object = valid. */
export type DraftErrors = Partial<Record<string, string>>;

export function validateDraft(d: CourierDraft): DraftErrors {
  const e: DraftErrors = {};
  if (d.sourceType === 'ORDER' && !d.shipmentId) e.source = 'sourceMissing';
  if (d.sourceType === 'SALES_ORDER' && !d.salesOrderId) e.source = 'sourceMissing';
  const grams = kgToGrams(d.weightKg);
  if (!d.weightKg.trim()) e.weightKg = 'required';
  else if (Number.isNaN(grams) || grams < WEIGHT_GRAMS.min || grams > WEIGHT_GRAMS.max) e.weightKg = 'weightRange';
  if (!d.firstName.trim()) e.firstName = 'required';
  else if (d.firstName.length > 60 || CONTROL.test(d.firstName)) e.firstName = 'tooLong60';
  if (!d.lastName.trim()) e.lastName = 'required';
  else if (d.lastName.length > 60 || CONTROL.test(d.lastName)) e.lastName = 'tooLong60';
  if (d.companyName.length > 100 || CONTROL.test(d.companyName)) e.companyName = 'tooLong100';
  if (!d.email.trim()) e.email = 'required';
  else if (!EMAIL.test(d.email.trim()) || d.email.trim().length > 120) e.email = 'email';
  if (!d.phone.trim()) e.phone = 'required';
  else if (d.phone.length > 20 || !PHONE.test(d.phone.trim()) || phoneDigits(d.phone).length !== 9) e.phone = 'phone';
  if (d.service === 'LOCKER') {
    if (!d.lockerCode.trim()) e.lockerCode = 'required';
    else if (!LOCKER.test(d.lockerCode.trim())) e.lockerCode = 'locker';
  } else {
    if (!d.street.trim()) e.street = 'required';
    else if (d.street.length > 120 || CONTROL.test(d.street)) e.street = 'tooLong120';
    if (!d.buildingNumber.trim()) e.buildingNumber = 'required';
    else if (!BUILDING.test(d.buildingNumber.trim())) e.buildingNumber = 'building';
    if (!d.city.trim()) e.city = 'required';
    else if (d.city.length > 80 || CONTROL.test(d.city)) e.city = 'tooLong80';
    if (!d.postCode.trim()) e.postCode = 'required';
    else if (!POST_CODE.test(d.postCode.trim())) e.postCode = 'postCode';
  }
  if (d.reference.length > 100 || CONTROL.test(d.reference)) e.reference = 'tooLong100';
  if (d.comments.length > 200 || CONTROL.test(d.comments)) e.comments = 'tooLong200';
  return e;
}

const opt = (value: string) => (value.trim() === '' ? undefined : value.trim());

/** The request body of a valid draft (call `validateDraft` first). */
export function draftToRequest(d: CourierDraft): CourierCreateInput {
  return {
    sourceType: d.sourceType,
    ...(d.sourceType === 'ORDER' ? { shipmentId: d.shipmentId } : {}),
    ...(d.sourceType === 'SALES_ORDER' ? { salesOrderId: d.salesOrderId, sourceNumber: opt(d.sourceNumber) } : {}),
    service: d.service,
    parcelSize: d.parcelSize,
    weightGrams: kgToGrams(d.weightKg),
    receiver: {
      companyName: opt(d.companyName),
      firstName: d.firstName.trim(),
      lastName: d.lastName.trim(),
      email: d.email.trim(),
      phone: d.phone.trim(),
    },
    ...(d.service === 'LOCKER'
      ? { lockerCode: d.lockerCode.trim() }
      : {
          address: {
            street: d.street.trim(),
            buildingNumber: d.buildingNumber.trim(),
            city: d.city.trim(),
            postCode: d.postCode.trim(),
          },
        }),
    reference: opt(d.reference),
    comments: opt(d.comments),
  };
}

/** Splits "ul. Floriańska 18/4" into the street and the building number (the API wants them apart). */
export function splitStreet(line: string | null | undefined): { street: string; buildingNumber: string } {
  const text = (line ?? '').trim();
  const match = /^(.*?)[\s,]+(\d+[0-9A-Za-z/-]*)$/.exec(text);
  return match ? { street: match[1]!.trim(), buildingNumber: match[2]! } : { street: text, buildingNumber: '' };
}

/** `31019` / `31-019` -> `31-019`; anything else is left for the user to fix. */
export function normalisePostCode(value: string | null | undefined): string {
  const text = (value ?? '').trim();
  return /^\d{5}$/.test(text) ? `${text.slice(0, 2)}-${text.slice(2)}` : text;
}

export function splitName(name: string | null | undefined): { firstName: string; lastName: string } {
  const parts = (name ?? '').trim().split(/\s+/).filter(Boolean);
  return parts.length > 1 ? { firstName: parts[0]!, lastName: parts.slice(1).join(' ') } : { firstName: '', lastName: parts[0] ?? '' };
}

/** Maps a server field path of a validation error to the draft field it belongs to. */
export function serverFieldToDraft(field: string): keyof CourierDraft | null {
  const map: Record<string, keyof CourierDraft> = {
    'receiver.companyName': 'companyName',
    'receiver.firstName': 'firstName',
    'receiver.lastName': 'lastName',
    'receiver.email': 'email',
    'receiver.phone': 'phone',
    lockerCode: 'lockerCode',
    'address.street': 'street',
    'address.buildingNumber': 'buildingNumber',
    'address.city': 'city',
    'address.postCode': 'postCode',
    weightGrams: 'weightKg',
    reference: 'reference',
    comments: 'comments',
    parcelSize: 'parcelSize',
  };
  return map[field] ?? null;
}
