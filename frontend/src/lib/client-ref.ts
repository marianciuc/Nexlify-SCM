/**
 * Short local reference for a client-side failure that has no server `correlationId` (Keycloak unreachable, a
 * render error): `xxxx-xxxx` from the Web Crypto API, logged to the console so support can match it.
 */
export function clientReference(): string {
  const hex = typeof crypto !== 'undefined' && 'randomUUID' in crypto ? crypto.randomUUID().replace(/-/g, '') : Date.now().toString(16).padStart(8, '0');
  const ref = `${hex.slice(0, 4)}-${hex.slice(4, 8)}`;
  if (typeof console !== 'undefined') console.warn(`[nexlify] client reference ${ref}`);
  return ref;
}
