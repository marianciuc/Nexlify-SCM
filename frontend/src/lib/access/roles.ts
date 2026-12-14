/**
 * Canonical role model (vault 10-Requirements/03 §2 and §5.1, ADR-006 / ADR-031).
 *
 * Right to perform an operation = user role AND company capability AND ownership rule.
 * Old realm roles (BUYER, SUPPLIER, ADMIN, CUSTOMER, VENDOR, CARRIER, WAREHOUSE_MANAGER, …) are not recognised.
 */

/** Short column codes from the §5.1 matrix → canonical Keycloak role names. */
export const ROLE_BY_CODE = {
  OWN: 'COMPANY_ADMIN',
  BUY: 'PURCHASER',
  SAL: 'SALES_MANAGER',
  WOP: 'WAREHOUSE_OPERATOR',
  WSV: 'WAREHOUSE_SUPERVISOR',
  CFN: 'COMPANY_FINANCE',
  ADM: 'PLATFORM_ADMIN',
  VER: 'VERIFICATION_OFFICER',
  CAT: 'CATALOG_MODERATOR',
  PLN: 'LOGISTICS_PLANNER',
  DSP: 'LOGISTICS_OPERATOR',
  HUB: 'HUB_OPERATOR',
  DRV: 'DRIVER',
  FLM: 'FLEET_MANAGER',
  FDR: 'FLEET_DRIVER',
  FIN: 'FINANCE_OFFICER',
  MOD: 'PLATFORM_MODERATOR',
} as const;

export type RoleCode = keyof typeof ROLE_BY_CODE;
export type Role = (typeof ROLE_BY_CODE)[RoleCode];

export const ROLE_CODES = Object.keys(ROLE_BY_CODE) as RoleCode[];
export const ROLES = Object.values(ROLE_BY_CODE) as Role[];

export const CODE_BY_ROLE = Object.fromEntries(
  ROLE_CODES.map((code) => [ROLE_BY_CODE[code], code]),
) as Record<Role, RoleCode>;

/** Company capabilities (03 §2). */
export type Capability = 'BUY' | 'SELL' | 'PLATFORM' | 'CARRY';
export const CAPABILITIES: Capability[] = ['BUY', 'SELL', 'PLATFORM', 'CARRY'];

/**
 * Capability a role requires from its company. Outer array = any of; inner array = all of.
 * An empty outer array means "any company" (COMPANY_ADMIN).
 */
export const ROLE_REQUIRED_CAPABILITIES: Record<RoleCode, Capability[][]> = {
  OWN: [],
  BUY: [['BUY']],
  SAL: [['SELL']],
  WOP: [],
  WSV: [],
  CFN: [['BUY'], ['SELL']],
  ADM: [['PLATFORM']],
  VER: [['PLATFORM']],
  CAT: [['PLATFORM']],
  PLN: [['PLATFORM', 'CARRY']],
  DSP: [['PLATFORM', 'CARRY']],
  HUB: [['PLATFORM', 'CARRY']],
  DRV: [['PLATFORM', 'CARRY']],
  // Partner fleet roles (WS-6): the TRANSPORT module grants CARRY to a non-platform company.
  FLM: [['CARRY']],
  FDR: [['CARRY']],
  FIN: [['PLATFORM']],
  MOD: [['PLATFORM']],
};

/** Roles that only platform employees may hold. */
export const PLATFORM_ROLE_CODES: RoleCode[] = ['ADM', 'VER', 'CAT', 'PLN', 'DSP', 'HUB', 'DRV', 'FIN', 'MOD'];

export function isRoleCode(value: string): value is RoleCode {
  return value in ROLE_BY_CODE;
}

/**
 * Normalise raw role strings from /auth/me or a token (`ROLE_` prefix, case, short codes)
 * to canonical role codes. Unknown and legacy roles are dropped.
 */
export function normalizeRoles(raw: readonly string[] | null | undefined): RoleCode[] {
  const result = new Set<RoleCode>();
  for (const value of raw ?? []) {
    const name = value.trim().toUpperCase().replace(/^ROLE_/, '');
    if (isRoleCode(name)) {
      result.add(name);
      continue;
    }
    const code = CODE_BY_ROLE[name as Role];
    if (code) result.add(code);
  }
  return [...result];
}

export function normalizeCapabilities(raw: readonly string[] | null | undefined): Capability[] | undefined {
  if (!raw) return undefined;
  const valid = new Set(CAPABILITIES);
  return raw.map((cap) => cap.trim().toUpperCase()).filter((cap): cap is Capability => valid.has(cap as Capability));
}

export function roleAllowedForCapabilities(code: RoleCode, capabilities: readonly Capability[] | undefined): boolean {
  // Capabilities unknown (older /auth/me payload): do not hide anything client-side; the server still enforces.
  if (!capabilities) return true;
  const required = ROLE_REQUIRED_CAPABILITIES[code];
  if (required.length === 0) return true;
  return required.some((allOf) => allOf.every((cap) => capabilities.includes(cap)));
}
