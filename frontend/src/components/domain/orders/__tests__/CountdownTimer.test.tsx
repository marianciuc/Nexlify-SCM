import { act, cleanup, render } from '@testing-library/react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { initTestI18n } from '@/components/data/test-i18n';

import { announcementBucket, CountdownTimer, countdownState } from '../CountdownTimer';

beforeAll(() => initTestI18n('pl'));
beforeEach(() => {
  vi.useFakeTimers();
  vi.setSystemTime(new Date('2026-11-18T10:00:00Z'));
});
afterEach(() => {
  cleanup();
  vi.useRealTimers();
});

const MIN = 60_000;
const HOUR = 60 * MIN;
const state = (c: HTMLElement) => c.querySelector('[data-slot="countdown-timer"]')!.getAttribute('data-state');
const visible = (c: HTMLElement) => c.querySelector('[aria-hidden="true"].type-mono-strong')!.textContent;
const live = (c: HTMLElement) => c.querySelector('[aria-live="polite"]')!.textContent;

describe('countdownState', () => {
  it('Normal > 1 h, Warning ≤ 1 h, Overdue ≤ 0', () => {
    expect(countdownState(3 * HOUR)).toBe('Normal');
    expect(countdownState(HOUR + 1)).toBe('Normal');
    expect(countdownState(HOUR)).toBe('Warning');
    expect(countdownState(1)).toBe('Warning');
    expect(countdownState(0)).toBe('Overdue');
    expect(countdownState(-5 * MIN)).toBe('Overdue');
  });

  it('announces once per minute, every 30 s in the last 5 minutes', () => {
    expect(announcementBucket(10 * MIN + 30_000)).toBe(announcementBucket(10 * MIN + 1_000));
    expect(announcementBucket(10 * MIN + 30_000)).not.toBe(announcementBucket(9 * MIN + 59_000));
    expect(announcementBucket(4 * MIN + 50_000)).not.toBe(announcementBucket(4 * MIN + 20_000));
  });
});

describe('CountdownTimer', () => {
  it('formats "Zostało 03:12:45" and moves Normal → Warning → Overdue with time', () => {
    const deadline = new Date(Date.now() + 3 * HOUR + 12 * MIN + 45_000);
    const onExpire = vi.fn();
    const { container } = render(<CountdownTimer deadline={deadline} label='do końca okna płatności' onExpire={onExpire} />);
    expect(visible(container)).toBe('Zostało 03:12:45');
    expect(state(container)).toBe('Normal');

    act(() => vi.advanceTimersByTime(2 * HOUR + 13 * MIN));
    expect(state(container)).toBe('Warning');
    expect(visible(container)).toBe('Zostało 00:59:45');

    act(() => vi.advanceTimersByTime(HOUR));
    expect(state(container)).toBe('Overdue');
    expect(visible(container)).toMatch(/^Po terminie 00:00:1\d$/);
    expect(onExpire).toHaveBeenCalledTimes(1);
  });

  it('updates the live region once per minute, not every second', () => {
    const deadline = new Date(Date.now() + 2 * HOUR + 30_500);
    const { container } = render(<CountdownTimer deadline={deadline} />);
    const first = live(container);
    expect(first).toBe('Zostało 02:00:30');

    act(() => vi.advanceTimersByTime(20_000));
    expect(visible(container)).toBe('Zostało 02:00:10');
    expect(live(container)).toBe(first);

    act(() => vi.advanceTimersByTime(15_000));
    expect(live(container)).not.toBe(first);
    const second = live(container);
    act(() => vi.advanceTimersByTime(30_000));
    expect(live(container)).toBe(second);
  });
});
