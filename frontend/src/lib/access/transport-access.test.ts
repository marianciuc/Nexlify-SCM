import { describe, expect, it } from 'vitest';

import {
  accessibleWorkspaces,
  canAccessWorkspace,
  canOpenPath,
  getDefaultLandingPath,
  resolveWorkspace,
  toAccessSubject,
} from '.';

const subject = (roles: string[], companyCapabilities?: string[], companyId = 'c1') =>
  toAccessSubject({ id: 'u1', companyId, roles, companyCapabilities });

/** TRANSPORT module on (it grants CARRY), BUY/SELL as a marketplace company would have. */
const PARTNER_CAPS = ['BUY', 'SELL', 'CARRY'];

describe('transport workspace (WS-6)', () => {
  it('transportVisibleForFlmAndOwnWithCarryAndModule', () => {
    expect(canAccessWorkspace(subject(['FLEET_MANAGER'], PARTNER_CAPS), 'transport')).toBe(true);
    expect(canAccessWorkspace(subject(['COMPANY_ADMIN'], PARTNER_CAPS), 'transport')).toBe(true);
    expect(accessibleWorkspaces(subject(['FLEET_MANAGER'], ['CARRY']))).toContain('transport');
    expect(canOpenPath(subject(['FLEET_MANAGER'], PARTNER_CAPS), '/transport/fleet')).toBe(true);
    expect(canOpenPath(subject(['COMPANY_ADMIN'], PARTNER_CAPS), '/transport/planner/runs/r1')).toBe(true);
  });

  it('hiddenWithoutModule', () => {
    // Without the TRANSPORT module the company has no CARRY: the fleet role is dropped, the owner sees no workspace.
    expect(subject(['FLEET_MANAGER'], ['BUY', 'SELL']).roles).toEqual([]);
    expect(canAccessWorkspace(subject(['FLEET_MANAGER'], ['BUY', 'SELL']), 'transport')).toBe(false);
    expect(canAccessWorkspace(subject(['COMPANY_ADMIN'], ['BUY', 'SELL']), 'transport')).toBe(false);
    expect(canOpenPath(subject(['COMPANY_ADMIN'], ['BUY', 'SELL']), '/transport/fleet')).toBe(false);
  });

  it('hiddenForPlatformCompany', () => {
    expect(canAccessWorkspace(subject(['COMPANY_ADMIN'], ['PLATFORM', 'CARRY']), 'transport')).toBe(false);
    expect(canAccessWorkspace(subject(['FLEET_MANAGER'], ['PLATFORM', 'CARRY']), 'transport')).toBe(false);
    // The platform logistics workspace stays as it was.
    expect(canAccessWorkspace(subject(['LOGISTICS_PLANNER'], ['PLATFORM', 'CARRY']), 'logistics')).toBe(true);
  });

  it('a platform planner never opens the partner section and a fleet manager never opens the platform one', () => {
    expect(canAccessWorkspace(subject(['LOGISTICS_PLANNER'], ['PLATFORM', 'CARRY']), 'transport')).toBe(false);
    expect(canAccessWorkspace(subject(['FLEET_MANAGER'], PARTNER_CAPS), 'logistics')).toBe(false);
    expect(canOpenPath(subject(['FLEET_MANAGER'], PARTNER_CAPS), '/logistics/planner')).toBe(false);
  });

  it('fdrGetsDriverWorkspaceOnly', () => {
    const fdr = subject(['FLEET_DRIVER'], PARTNER_CAPS);
    expect(accessibleWorkspaces(fdr)).toEqual(['driver']);
    expect(canOpenPath(fdr, '/driver/today')).toBe(true);
    expect(canOpenPath(fdr, '/driver/stops/s1/pod')).toBe(true);
    expect(canOpenPath(fdr, '/transport/fleet')).toBe(false);
    expect(canOpenPath(fdr, '/logistics/fleet')).toBe(false);
  });

  it('drvUnchanged', () => {
    const drv = subject(['DRIVER'], ['PLATFORM', 'CARRY']);
    expect(accessibleWorkspaces(drv)).toEqual(['driver']);
    expect(canOpenPath(drv, '/driver/today')).toBe(true);
    // A platform driver role still needs a platform company.
    expect(subject(['DRIVER'], ['CARRY']).roles).toEqual([]);
    expect(subject(['DRIVER'], ['PLATFORM']).roles).toEqual([]);
  });

  it('primaryWorkspaces', () => {
    expect(getDefaultLandingPath(subject(['FLEET_MANAGER'], PARTNER_CAPS))).toBe('/transport/planner');
    expect(getDefaultLandingPath(subject(['FLEET_DRIVER'], PARTNER_CAPS))).toBe('/driver/today');
    expect(getDefaultLandingPath(subject(['DRIVER'], ['PLATFORM', 'CARRY']))).toBe('/driver/today');
  });

  it('resolves the /transport prefix', () => {
    expect(resolveWorkspace('/transport')).toBe('transport');
    expect(resolveWorkspace('/transport/fleet/zs-4521k')).toBe('transport');
  });
});
