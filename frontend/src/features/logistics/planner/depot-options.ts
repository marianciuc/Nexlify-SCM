/** A depot of the caller's own carrier (`GET /depots`, scoped by the backend). */
export interface OwnDepot {
  code: string;
  name: string;
}

export interface DepotOption {
  value: string;
  label: string;
}

const codesOf = (value: string) =>
  value
    .split('+')
    .map(code => code.trim())
    .filter(Boolean);

const allValue = (depots: OwnDepot[]) => depots.map(d => d.code).join('+');

/**
 * Depot choices of DLG-401: "all depots" (when there are several), then each depot, plus a stored combination of own
 * depots that is neither. Built only from the caller's depots, so a partner never sees nor picks a platform depot.
 */
export function depotOptions(depots: OwnDepot[], current?: string): DepotOption[] {
  const options: DepotOption[] = [];
  if (depots.length > 1) {
    options.push({ value: allValue(depots), label: depots.map(d => d.name).join(' + ') });
  }
  options.push(...depots.map(d => ({ value: d.code, label: d.name })));
  const value = current === undefined ? '' : depotValue(depots, current);
  if (value && !options.some(o => o.value === value)) {
    const names = new Map(depots.map(d => [d.code, d.name]));
    options.push({
      value,
      label: codesOf(value)
        .map(code => names.get(code) ?? code)
        .join(' + '),
    });
  }
  return options;
}

/**
 * The option a stored `depot` maps to: the "all depots" option when it names every own depot, the stored value when it
 * names own depots only, else the first option (a code the carrier does not have is never kept).
 */
export function depotValue(depots: OwnDepot[], stored: string): string {
  if (depots.length === 0) return '';
  const own = new Set(depots.map(d => d.code));
  const codes = codesOf(stored);
  const fallback = depots.length > 1 ? allValue(depots) : (depots[0]?.code ?? '');
  if (codes.length === 0 || codes.some(code => !own.has(code))) return fallback;
  if (new Set(codes).size === own.size) return allValue(depots);
  return codes.length === 1 ? (codes[0] ?? '') : stored;
}
