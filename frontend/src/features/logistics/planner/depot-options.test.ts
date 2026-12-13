import { describe, expect, it } from 'vitest';

import { depotOptions, depotValue } from './depot-options';

const KRK = { code: 'KRK', name: 'KRK · Kraków' };
const WAW = { code: 'WAW1', name: 'WAW1 · Warszawa' };
const SZC = { code: 'SZC1', name: 'SZC1 · Szczecin' };

describe('depot options of the planning parameters', () => {
  it('offersOnlyTheCallersOwnDepots', () => {
    const options = depotOptions([KRK], 'KRK');
    expect(options).toEqual([{ value: 'KRK', label: 'KRK · Kraków' }]);
    expect(options.map(o => o.value)).not.toContain('SZC1');
  });

  it('putsTheAllDepotsCombinationFirstWhenThereAreSeveral', () => {
    expect(depotOptions([SZC, WAW], 'SZC1')).toEqual([
      { value: 'SZC1+WAW1', label: 'SZC1 · Szczecin + WAW1 · Warszawa' },
      { value: 'SZC1', label: 'SZC1 · Szczecin' },
      { value: 'WAW1', label: 'WAW1 · Warszawa' },
    ]);
  });

  it('keepsAStoredCombinationOfOwnDepotsSelectable', () => {
    const options = depotOptions([SZC, WAW, KRK], 'WAW1+SZC1');
    expect(options.map(o => o.value)).toContain('WAW1+SZC1');
  });

  it('dropsAStoredCodeThatIsNotAnOwnDepot', () => {
    expect(depotOptions([KRK], 'SZC1').map(o => o.value)).toEqual(['KRK']);
  });

  it('mapsTheStoredValueOntoAnOption', () => {
    expect(depotValue([SZC, WAW], 'WAW1+SZC1')).toBe('SZC1+WAW1');
    expect(depotValue([KRK], 'KRK')).toBe('KRK');
    expect(depotValue([KRK], 'SZC1')).toBe('KRK');
    expect(depotValue([], 'SZC1')).toBe('');
  });
});
