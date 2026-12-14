import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';

import { type OrderChainStage, OrderChainStrip } from '../OrderChainStrip';

afterEach(cleanup);

const stages: OrderChainStage[] = [
  { key: 'rfq', code: '01', label: 'RFQ', count: 12, tone: 'progress', state: 'done' },
  { key: 'picking', code: '04', label: 'Kompletacja', count: 7, tone: 'warning', state: 'pending' },
  { key: 'transit', code: '05', label: 'W drodze', count: 11, tone: 'danger', ral: 'RAL 2009' },
  { key: 'invoice', code: '07', label: 'Faktura', tone: 'neutral', state: 'idle' },
];

describe('OrderChainStrip', () => {
  it('renders a static list with code, label, count and the swatch form per state', () => {
    const { container } = render(<OrderChainStrip stages={stages} activeKey='transit' aria-label='Łańcuch zamówienia' />);
    expect(screen.getByRole('list', { name: 'Łańcuch zamówienia' })).toBeTruthy();
    expect(screen.queryAllByRole('button')).toHaveLength(0);
    expect(screen.getByText('05')).toBeTruthy();
    expect(screen.getByText('Kompletacja')).toBeTruthy();
    expect(screen.getByText('11')).toBeTruthy();

    const items = Array.from(container.querySelectorAll('li'));
    expect(items).toHaveLength(4);
    expect(items[1]!.getAttribute('data-form')).toBe('hatched');
    expect(items[2]!.getAttribute('data-state')).toBe('active');
    expect(items[2]!.getAttribute('data-form')).toBe('solid');
    expect(items[2]!.getAttribute('aria-current')).toBe('step');
    expect(items[3]!.querySelector('[data-slot="order-chain-count"]')).toBeNull();
    expect(screen.getByText('RAL 2009')).toBeTruthy();
  });

  it('confines the hatch to the swatch band and renders one signal marker', () => {
    const { container } = render(<OrderChainStrip stages={stages} activeKey='transit' />);
    const pending = container.querySelectorAll('li')[1]!;
    const band = pending.querySelector<HTMLElement>('[data-slot="order-chain-band"]')!;
    expect(band.style.backgroundImage).toContain('repeating-linear-gradient');
    expect(pending.querySelector('.swatch-hatched')).toBeNull();
    expect(container.querySelectorAll('[data-slot="order-chain-marker"]')).toHaveLength(1);
  });

  it('renders toggle buttons with aria-pressed when onSelect is given', () => {
    const onSelect = vi.fn();
    render(<OrderChainStrip stages={stages} activeKey='rfq' onSelect={onSelect} />);
    const buttons = screen.getAllByRole('button');
    expect(buttons).toHaveLength(4);
    expect(buttons[0]!.getAttribute('aria-pressed')).toBe('true');
    expect(buttons[2]!.getAttribute('aria-pressed')).toBe('false');
    fireEvent.click(screen.getByRole('button', { name: /W drodze/ }));
    expect(onSelect).toHaveBeenCalledWith('transit');
  });
});
