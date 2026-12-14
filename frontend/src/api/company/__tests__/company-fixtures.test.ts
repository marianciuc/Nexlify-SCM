import { beforeEach, describe, expect, it } from 'vitest';

import { companyStatusFixture } from '@/api/account/fixtures';
import { resetAllFixtures } from '@/api/fixture-store';
import { kybCasesFixtures } from '@/api/platform/fixtures';

import { DEMO_COMPANY_ID, readVerification, storeDocument, submitVerification, verificationFixtures } from '../fixtures';
import { bankNameFromIban, isValidPlIban } from '../iban';
import { isForbiddenWebhookUrl } from '../queries';

describe('company verification fixtures (PF-04)', () => {
  beforeEach(() => resetAllFixtures());

  it('follows the shell default until the company acts', () => {
    expect(readVerification().status).toBe('VERIFIED');
    expect(companyStatusFixture('x', DEMO_COMPANY_ID).status).toBe('VERIFIED');
  });

  it('submit makes the company PENDING, refreshes the KYB case and drives the shell banner', () => {
    verificationFixtures.update(
      () => true,
      (r) => ({ ...r, status: 'NOT_VERIFIED', documents: r.documents.map((d) => (d.type === 'POWER_OF_ATTORNEY' ? { type: d.type, status: 'MISSING' } : d)) })
    );
    expect(companyStatusFixture('x', DEMO_COMPANY_ID).status).toBe('NOT_VERIFIED');
    storeDocument({ type: 'POWER_OF_ATTORNEY', status: 'UPLOADED', fileName: 'poa.pdf', sizeBytes: 1000, addedAt: new Date().toISOString() });

    const before = Date.now();
    expect(submitVerification().status).toBe('PENDING');
    const kybCase = kybCasesFixtures.find((c) => c.companyId === DEMO_COMPANY_ID)!;
    expect(kybCase.status).toBe('PENDING');
    expect(Date.parse(kybCase.submittedAt)).toBeGreaterThanOrEqual(before);
    expect(kybCase.documents.find((d) => d.type === 'POWER_OF_ATTORNEY')).toMatchObject({ status: 'done', fileName: 'poa.pdf' });
    expect(companyStatusFixture('x', DEMO_COMPANY_ID).status).toBe('PENDING');

    // The operator's decision flows back to the company and the banner.
    kybCasesFixtures.update(
      (c) => c.id === kybCase.id,
      (c) => ({ ...c, status: 'VERIFIED', decision: { capabilities: ['BUY'], tier: 'LOW', reverifyAt: '2027-11-25', decidedAt: new Date().toISOString() } })
    );
    expect(readVerification()).toMatchObject({ status: 'VERIFIED', validUntil: '2027-11-25' });
    expect(companyStatusFixture('x', DEMO_COMPANY_ID).status).toBe('VERIFIED');

    kybCasesFixtures.update(
      (c) => c.id === kybCase.id,
      (c) => ({ ...c, status: 'REJECTED', rejection: { reason: 'KRS_MISMATCH', message: 'Brak reprezentanta w KRS', decidedAt: new Date().toISOString() } })
    );
    expect(readVerification()).toMatchObject({ status: 'REJECTED', rejectionReason: 'Brak reprezentanta w KRS' });
  });
});

describe('company validators', () => {
  it('validates Polish IBANs and resolves the bank', () => {
    expect(isValidPlIban('PL27 1140 2004 0000 3002 0135 5387')).toBe(true);
    expect(isValidPlIban('PL27 1140 2004 0000 3002 0135 5388')).toBe(false);
    expect(isValidPlIban('DE89370400440532013000')).toBe(false);
    expect(bankNameFromIban('PL61109010140000071219812874')).toBe('Santander Bank Polska');
  });

  it('rejects non-https and private webhook targets', () => {
    expect(isForbiddenWebhookUrl('https://erp.braci-nowak.pl/hooks/nexlify')).toBe(false);
    expect(isForbiddenWebhookUrl('http://erp.braci-nowak.pl/hooks')).toBe(true);
    expect(isForbiddenWebhookUrl('https://192.168.1.20/hook')).toBe(true);
    expect(isForbiddenWebhookUrl('https://localhost/hook')).toBe(true);
    expect(isForbiddenWebhookUrl('not a url')).toBe(true);
  });
});
