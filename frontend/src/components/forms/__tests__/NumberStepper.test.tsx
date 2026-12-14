import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, describe, expect, it, vi } from 'vitest';

import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { NumberStepper, nearestStep } from '../NumberStepper';

beforeAll(() => initTestI18n('pl'));
afterEach(cleanup);

function Controlled({ initial, onChange }: { initial: number; onChange?: (v: number) => void }) {
  const [value, setValue] = React.useState<number | undefined>(initial);
  return (
    <NumberStepper
      aria-label='Ilość'
      value={value}
      min={10}
      max={480}
      step={5}
      onValueChange={v => {
        setValue(v);
        onChange?.(v);
      }}
    />
  );
}

describe('NumberStepper', () => {
  it('disables − at the minimum (MOQ) and + at the maximum', () => {
    render(<Controlled initial={10} />);
    expect((screen.getByRole('button', { name: 'Zmniejsz ilość' }) as HTMLButtonElement).disabled).toBe(true);
    expect((screen.getByRole('button', { name: 'Zwiększ ilość' }) as HTMLButtonElement).disabled).toBe(false);
    cleanup();

    render(<Controlled initial={480} />);
    expect((screen.getByRole('button', { name: 'Zwiększ ilość' }) as HTMLButtonElement).disabled).toBe(true);
    expect(screen.getByText('Maksymalnie 480 szt. — tyle jest dostępne.')).toBeTruthy();
  });

  it('steps by the order multiple', () => {
    const onChange = vi.fn();
    render(<Controlled initial={25} onChange={onChange} />);
    fireEvent.click(screen.getByRole('button', { name: 'Zwiększ ilość' }));
    expect(onChange).toHaveBeenLastCalledWith(30);
    fireEvent.click(screen.getByRole('button', { name: 'Zmniejsz ilość' }));
    expect(onChange).toHaveBeenLastCalledWith(25);
  });

  it('clamps typed values to the bounds', () => {
    const onChange = vi.fn();
    render(<Controlled initial={25} onChange={onChange} />);
    const input = screen.getByRole('spinbutton', { name: 'Ilość' });
    fireEvent.change(input, { target: { value: '9999' } });
    fireEvent.blur(input);
    expect(onChange).toHaveBeenLastCalledWith(480);
    fireEvent.change(input, { target: { value: '2' } });
    fireEvent.blur(input);
    expect(onChange).toHaveBeenLastCalledWith(10);
  });

  it('keeps an off-grid value and explains the grid with the nearest valid value', () => {
    render(<Controlled initial={25} />);
    const input = screen.getByRole('spinbutton', { name: 'Ilość' });
    fireEvent.change(input, { target: { value: '12' } });
    fireEvent.blur(input);
    expect(input.getAttribute('aria-invalid')).toBe('true');
    expect(screen.getByText('Ilość musi być wielokrotnością 5 (MOQ 10). Najbliższa: 10.')).toBeTruthy();
  });

  it('nearestStep snaps to the grid within bounds', () => {
    expect(nearestStep(12, 10, 5)).toBe(10);
    expect(nearestStep(13, 10, 5)).toBe(15);
    expect(nearestStep(999, 10, 5, 482)).toBe(480);
  });
});
