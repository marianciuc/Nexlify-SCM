import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { initTestI18n } from '@/components/data/test-i18n';

import { SignaturePad, type SignaturePadHandle } from '../SignaturePad';

beforeAll(async () => {
  await initTestI18n('pl');
});
afterEach(() => {
  cleanup();
  vi.restoreAllMocks();
});

// jsdom has no canvas backend: stub the 2D context and PNG export.
beforeEach(() => {
  const ctx = new Proxy({}, { get: () => () => undefined, set: () => true });
  vi.spyOn(HTMLCanvasElement.prototype, 'getContext').mockReturnValue(
    ctx as unknown as CanvasRenderingContext2D
  );
  vi.spyOn(HTMLCanvasElement.prototype, 'toDataURL').mockReturnValue(
    'data:image/png;base64,SIGNED'
  );
});

function draw(canvas: Element) {
  fireEvent.pointerDown(canvas, { pointerId: 1, clientX: 20, clientY: 40 });
  fireEvent.pointerMove(canvas, { pointerId: 1, clientX: 60, clientY: 20 });
  fireEvent.pointerMove(canvas, { pointerId: 1, clientX: 100, clientY: 50 });
  fireEvent.pointerUp(canvas, { pointerId: 1, clientX: 100, clientY: 50 });
}

describe('SignaturePad', () => {
  it('starts Empty with the placeholder and a disabled clear button', () => {
    const { container } = render(<SignaturePad />);
    expect(container.querySelector('[data-slot="signature-pad"]')?.getAttribute('data-state')).toBe(
      'empty'
    );
    expect(screen.getByText('Podpisz palcem w polu')).toBeTruthy();
    expect(
      (screen.getByRole('button', { name: 'Wyczyść podpis' }) as HTMLButtonElement).disabled
    ).toBe(true);
  });

  it('becomes Signed after a stroke and returns a PNG data URL', () => {
    const onChange = vi.fn();
    const ref = { current: null as SignaturePadHandle | null };
    const { container } = render(
      <SignaturePad ref={ref} name='Jan Malinowski' onChange={onChange} />
    );
    draw(screen.getByRole('img'));
    expect(container.querySelector('[data-slot="signature-pad"]')?.getAttribute('data-state')).toBe(
      'signed'
    );
    expect(onChange).toHaveBeenLastCalledWith({
      dataUrl: 'data:image/png;base64,SIGNED',
      name: 'Jan Malinowski',
      typed: false,
    });
    expect(ref.current?.isEmpty()).toBe(false);
    expect(ref.current?.toDataURL()).toBe('data:image/png;base64,SIGNED');
  });

  it('clears back to Empty and reports a null signature', () => {
    const onChange = vi.fn();
    const ref = { current: null as SignaturePadHandle | null };
    const { container } = render(<SignaturePad ref={ref} onChange={onChange} />);
    draw(screen.getByRole('img'));
    fireEvent.click(screen.getByRole('button', { name: 'Wyczyść podpis' }));
    expect(container.querySelector('[data-slot="signature-pad"]')?.getAttribute('data-state')).toBe(
      'empty'
    );
    expect(onChange).toHaveBeenLastCalledWith({ dataUrl: null, name: '', typed: false });
    expect(ref.current?.isEmpty()).toBe(true);
    expect(ref.current?.toDataURL()).toBeNull();
  });

  it('signs with the typed name as a keyboard alternative', () => {
    const onChange = vi.fn();
    render(<SignaturePad onChange={onChange} />);
    fireEvent.change(screen.getByRole('textbox', { name: 'Imię i nazwisko odbiorcy' }), {
      target: { value: 'Jan Malinowski' },
    });
    fireEvent.click(screen.getByRole('button', { name: 'Podpisz wpisanym imieniem' }));
    expect(onChange).toHaveBeenLastCalledWith({
      dataUrl: 'data:image/png;base64,SIGNED',
      name: 'Jan Malinowski',
      typed: true,
    });
  });
});
