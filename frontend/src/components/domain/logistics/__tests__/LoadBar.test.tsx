import { cleanup, render, screen } from '@testing-library/react';
import { afterEach, beforeAll, describe, expect, it } from 'vitest';

import { initTestI18n } from '@/components/data/test-i18n';

import { LoadBar, loadLevel } from '../LoadBar';

beforeAll(async () => {
  await initTestI18n('pl');
});
afterEach(cleanup);

describe('loadLevel', () => {
  it('is normal below 80 %', () => {
    expect(loadLevel(0, 24000)).toBe('normal');
    expect(loadLevel(19199, 24000)).toBe('normal');
  });
  it('is high from 80 % up to and including 100 %', () => {
    expect(loadLevel(19200, 24000)).toBe('high');
    expect(loadLevel(23400, 24000)).toBe('high');
    expect(loadLevel(24000, 24000)).toBe('high');
  });
  it('is over above 100 %', () => {
    expect(loadLevel(24001, 24000)).toBe('over');
    expect(loadLevel(34, 33)).toBe('over');
  });
  it('treats zero capacity as over once anything is loaded', () => {
    expect(loadLevel(0, 0)).toBe('normal');
    expect(loadLevel(1, 0)).toBe('over');
  });
});

describe('LoadBar', () => {
  it('renders the Figma Over variant with the excess amount', () => {
    const { container } = render(<LoadBar metric='weight' value={24600} capacity={24000} />);
    expect(container.querySelector('[data-slot="load-bar"]')?.getAttribute('data-level')).toBe(
      'over'
    );
    expect(screen.getByText('Masa')).toBeTruthy();
    expect(screen.getByText('Przekroczenie o 600 kg')).toBeTruthy();
  });

  it('uses the Polish accusative for one extra pallet', () => {
    render(<LoadBar metric='pallets' value={34} capacity={33} />);
    expect(screen.getByText('Przekroczenie o 1 paletę')).toBeTruthy();
  });

  it('shows no warning and a meter for normal load', () => {
    const { container } = render(<LoadBar metric='ldm' value={8.2} capacity={13.6} />);
    expect(container.querySelector('[data-level="normal"]')).toBeTruthy();
    expect(screen.queryByText(/Przekroczenie/)).toBeNull();
    const meter = screen.getByRole('meter');
    expect(meter.getAttribute('aria-valuenow')).toBe('8.2');
  });
});
