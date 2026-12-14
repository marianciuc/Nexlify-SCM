import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, beforeAll, describe, expect, it, vi } from 'vitest';

import { initTestI18n } from '@/components/data/test-i18n';

import { ScannerView, isSscc, normalizeScannedCode } from '../ScannerView';

beforeAll(async () => {
  await initTestI18n('pl');
});
afterEach(cleanup);

describe('SSCC helpers', () => {
  it('normalises GS1 brackets and spaces', () => {
    expect(normalizeScannedCode('(00) 0590 1234 5000 0123 45')).toBe('00059012345000012345');
  });
  it('accepts 18 digits or 20 with AI 00', () => {
    expect(isSscc('059012345000012345')).toBe(true);
    expect(isSscc('00590123450000012345')).toBe(true);
    expect(isSscc('12345')).toBe(false);
    expect(isSscc('11590123450000012345')).toBe(false);
  });
});

describe('ScannerView manual fallback', () => {
  it('without camera support (jsdom) offers manual entry and submits a valid code', () => {
    const onDetected = vi.fn();
    const { container } = render(<ScannerView onDetected={onDetected} />);
    expect(container.querySelector('[data-slot="scanner-view"]')?.getAttribute('data-state')).toBe(
      'unsupported'
    );
    fireEvent.click(screen.getByRole('button', { name: 'Wpisz kod ręcznie' }));
    const input = screen.getByRole('textbox', { name: 'Kod SSCC' });
    fireEvent.change(input, { target: { value: '00590123450000012345' } });
    fireEvent.click(screen.getByRole('button', { name: 'Zatwierdź' }));
    expect(onDetected).toHaveBeenCalledWith('00590123450000012345');
  });

  it('rejects a malformed code with an inline error', () => {
    const onDetected = vi.fn();
    render(<ScannerView onDetected={onDetected} />);
    fireEvent.click(screen.getByRole('button', { name: 'Wpisz kod ręcznie' }));
    fireEvent.change(screen.getByRole('textbox', { name: 'Kod SSCC' }), {
      target: { value: '123' },
    });
    fireEvent.click(screen.getByRole('button', { name: 'Zatwierdź' }));
    expect(screen.getByText('Wpisz 18 lub 20 cyfr kodu SSCC.')).toBeTruthy();
    expect(onDetected).not.toHaveBeenCalled();
  });

  it('shows the business validation error and keeps the form open', () => {
    const onDetected = vi.fn();
    render(
      <ScannerView
        onDetected={onDetected}
        validate={() => 'Ta paleta nie należy do przystanku 3'}
      />
    );
    fireEvent.click(screen.getByRole('button', { name: 'Wpisz kod ręcznie' }));
    fireEvent.change(screen.getByRole('textbox', { name: 'Kod SSCC' }), {
      target: { value: '00590123450000099999' },
    });
    fireEvent.click(screen.getByRole('button', { name: 'Zatwierdź' }));
    expect(onDetected).not.toHaveBeenCalled();
    expect(screen.getByRole('textbox', { name: 'Kod SSCC' })).toBeTruthy();
  });

  it('keeps the manual entry button in the forced PermissionDenied state', () => {
    render(<ScannerView state='permissionDenied' />);
    expect(screen.getByText('Brak dostępu do aparatu')).toBeTruthy();
    expect(screen.getByRole('button', { name: 'Wpisz kod ręcznie' })).toBeTruthy();
  });
});
