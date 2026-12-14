import { describe, expect, it } from 'vitest';

import { toAccessSubject } from '@/lib/access';

import { filterMenu } from '../menu-utils';

import { transportMenu } from './menu';

const flm = toAccessSubject({ id: 'u1', companyId: 'c1', roles: ['FLEET_MANAGER'], companyCapabilities: ['BUY', 'SELL', 'CARRY'] });

describe('transport menu', () => {
  it('noPlatformOnlyItems', () => {
    const urls = transportMenu.map((item) => item.url);
    expect(urls).toEqual([
      '/transport/planner',
      '/transport/routes',
      '/transport/fleet',
      '/transport/drivers',
      '/transport/depots',
      '/transport/map',
      '/transport/settings',
      '/transport/history',
      '/transport/reports',
    ]);
    for (const platformOnly of ['hubs', 'transfers', 'docks', 'at-risk', 'ecmr', 'savings']) {
      expect(urls.some((url) => url.includes(platformOnly)), platformOnly).toBe(false);
    }
    expect(urls.every((url) => url.startsWith('/transport/'))).toBe(true);
  });

  it('every item is open to the fleet manager and tied to the TRANSPORT module', () => {
    expect(filterMenu(transportMenu, flm)).toHaveLength(transportMenu.length);
    expect(transportMenu.every((item) => item.module === 'TRANSPORT')).toBe(true);
    expect(filterMenu(transportMenu, flm, { transportEnabled: false })).toEqual([]);
  });

  it('the driver of a partner fleet sees no item', () => {
    const fdr = toAccessSubject({ id: 'u2', companyId: 'c1', roles: ['FLEET_DRIVER'], companyCapabilities: ['CARRY'] });
    expect(filterMenu(transportMenu, fdr)).toEqual([]);
  });
});
