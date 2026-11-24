import { act, cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, beforeAll, describe, expect, it, vi } from 'vitest';

import { FilterBar } from './FilterBar';
import { initTestI18n } from './test-i18n';

beforeAll(async () => {
  await initTestI18n('pl');
});
afterEach(() => {
  cleanup();
  vi.useRealTimers();
});

describe('FilterBar', () => {
  it('shows no chip row in the Default state', () => {
    render(<FilterBar search={{ value: '', onChange: () => undefined }} />);
    expect(screen.queryByRole('group', { name: 'Aktywne filtry' })).toBeNull();
    expect(screen.queryByRole('button', { name: 'Wyczyść filtry' })).toBeNull();
  });

  it('renders active filter chips that remove themselves, clear-all and the result count', () => {
    const removeStatus = vi.fn();
    const removeDate = vi.fn();
    const clearAll = vi.fn();
    render(
      <FilterBar
        activeFilters={[
          { id: 'status', label: 'Status: Opłacone, W realizacji', onRemove: removeStatus },
          { id: 'date', label: 'Data: 01.11–18.11.2026', onRemove: removeDate },
        ]}
        onClearAll={clearAll}
        resultCount={37}
      />
    );
    expect(screen.getByRole('group', { name: 'Aktywne filtry' })).toBeTruthy();
    expect(screen.getByText('Status: Opłacone, W realizacji')).toBeTruthy();
    expect(screen.getByText('· 37 wyników')).toBeTruthy();

    fireEvent.click(screen.getByRole('button', { name: 'Usuń filtr: Data: 01.11–18.11.2026' }));
    expect(removeDate).toHaveBeenCalledTimes(1);
    expect(removeStatus).not.toHaveBeenCalled();

    fireEvent.click(screen.getByRole('button', { name: 'Wyczyść filtry' }));
    expect(clearAll).toHaveBeenCalledTimes(1);
  });

  it('uses Polish plural forms for the result count', () => {
    render(<FilterBar activeFilters={[{ id: 'x', label: 'Status: Opłacone', onRemove: () => undefined }]} resultCount={3} />);
    expect(screen.getByText('· 3 wyniki')).toBeTruthy();
  });

  it('debounces the search input (300 ms)', () => {
    vi.useFakeTimers();
    const onChange = vi.fn();
    render(<FilterBar search={{ value: '', onChange }} />);
    fireEvent.change(screen.getByRole('searchbox', { name: 'Szukaj' }), { target: { value: 'Nowak' } });
    expect(onChange).not.toHaveBeenCalled();
    act(() => {
      vi.advanceTimersByTime(300);
    });
    expect(onChange).toHaveBeenCalledWith('Nowak');
  });
});
