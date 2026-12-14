import { cleanup, fireEvent, render, screen, within } from '@testing-library/react';
import i18n from 'i18next';
import { afterEach, beforeAll, describe, expect, it, vi } from 'vitest';

import { buildPlanTrips } from '@/api/logistics';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { RunTripsSection } from '../run/RunTripsSection';

import { CrewHos, toCrewMode } from './CrewHos';

beforeAll(async () => {
  // Radix Tooltip (floating-ui) measures its content; jsdom has no ResizeObserver.
  globalThis.ResizeObserver ??= class {
    observe() {}
    unobserve() {}
    disconnect() {}
  } as unknown as typeof ResizeObserver;
  await initTestI18n('pl');
});
afterEach(cleanup);

describe('CrewHos (EU 561/2006 result of a trip)', () => {
  it('narrows API values; unknown or missing mean "not checked"', () => {
    expect(toCrewMode('DOUBLE_CREW')).toBe('DOUBLE_CREW');
    expect(toCrewMode('TRIPLE')).toBeNull();
    expect(toCrewMode(undefined)).toBeNull();
  });

  it('overnight rest: crew badge, rest time and a compliance chip with the 561 summary in a tooltip', async () => {
    render(<CrewHos crewMode='OVERNIGHT_REST' restMinutes={660} />);

    expect(screen.getByText('Nocleg w trasie')).toBeTruthy();
    expect(screen.getByText('Odpoczynek dobowy 11 godz.')).toBeTruthy();
    const trigger = screen.getByRole('button', { name: 'Kontrola czasu pracy kierowcy: Zgodny z 561/2006' });
    expect(trigger.querySelector('[data-hos="compliant"]')).toBeTruthy();

    fireEvent.focus(trigger);
    const tooltip = await screen.findByRole('tooltip');
    expect(within(tooltip).getByText(/Przerwa 45 min po 4,5 h jazdy/)).toBeTruthy();
    expect(within(tooltip).getByText(/Odpoczynek dobowy 11 h \(skrócony do 9 h najwyżej 3 razy\)/)).toBeTruthy();
    expect(within(tooltip).getByText(/Do 56 h jazdy w tygodniu/)).toBeTruthy();
    expect(within(tooltip).getByText('Kurs przekracza dzienny limit — planer wstawił odpoczynek dobowy w trasie (11 godz.).')).toBeTruthy();
  });

  it('full variant shows the crew surcharge in PLN; compact and zero surcharge do not', () => {
    const { unmount } = render(<CrewHos crewMode='DOUBLE_CREW' restMinutes={0} crewExtraCost={1245.5} />);
    expect(document.querySelector('[data-crew-extra-cost]')?.textContent).toMatch(/^Dopłata za załogę 1\s245,50\szł$/);
    unmount();

    render(<CrewHos crewMode='SOLO' restMinutes={0} crewExtraCost={0} />);
    expect(screen.queryByText(/Dopłata za załogę/)).toBeNull();
    cleanup();

    render(<CrewHos variant='compact' crewMode='OVERNIGHT_REST' restMinutes={660} crewExtraCost={180} />);
    expect(screen.queryByText(/Dopłata za załogę/)).toBeNull();
  });

  it('crew surcharge in English and Russian', async () => {
    await initTestI18n('en');
    render(<CrewHos crewMode='OVERNIGHT_REST' restMinutes={660} crewExtraCost={180} />);
    expect(screen.getByText(/^Crew surcharge /)).toBeTruthy();
    cleanup();
    await i18n.changeLanguage('ru');
    render(<CrewHos crewMode='OVERNIGHT_REST' restMinutes={660} crewExtraCost={180} />);
    expect(screen.getByText(/^Доплата за экипаж /)).toBeTruthy();
    await initTestI18n('pl');
  });

  it('double crew: badge without a rest line', () => {
    render(<CrewHos crewMode='DOUBLE_CREW' restMinutes={0} />);

    expect(screen.getByText('Podwójna obsada')).toBeTruthy();
    expect(screen.queryByText(/Odpoczynek dobowy/)).toBeNull();
    expect(document.querySelector('[data-crew-mode="DOUBLE_CREW"]')).toBeTruthy();
  });

  it('no crew mode (plan from before the check): muted "not checked" chip, no badge', async () => {
    render(<CrewHos crewMode={null} />);

    expect(document.querySelector('[data-crew-mode]')).toBeNull();
    const trigger = screen.getByRole('button', { name: 'Kontrola czasu pracy kierowcy: Czas pracy niesprawdzony' });
    expect(trigger.querySelector('[data-hos="unchecked"]')).toBeTruthy();
    fireEvent.focus(trigger);
    expect(
      within(await screen.findByRole('tooltip')).getByText('Plan powstał przed kontrolą czasu pracy — brak danych o obsadzie.')
    ).toBeTruthy();
  });

  it('English locale', async () => {
    await initTestI18n('en');
    render(<CrewHos crewMode='SOLO' restMinutes={0} />);
    expect(screen.getByText('Solo driver')).toBeTruthy();
    expect(screen.getByText('EU 561/2006 compliant')).toBeTruthy();
    await initTestI18n('pl');
  });
});

describe('RunTripsSection shows the HOS result per trip (SCR-403)', () => {
  it('renders crew mode, rest and compliance inside each row without a nested button', () => {
    const [first, second, ...rest] = buildPlanTrips(500);
    const trips = [
      { ...first!, crewMode: 'OVERNIGHT_REST' as const, restMinutes: 540 },
      { ...second!, crewMode: 'DOUBLE_CREW' as const, restMinutes: 0 },
      ...rest,
    ];
    const onOpen = vi.fn();
    render(
      <RunTripsSection
        trips={trips}
        focusedId={null}
        onFocus={() => undefined}
        onOpen={onOpen}
        view='map'
        onViewChange={() => undefined}
      />
    );

    const rows = screen.getAllByRole('button', { name: /Otwórz szczegóły kursu|Open trip/ });
    expect(rows).toHaveLength(trips.length);
    expect(within(rows[0]!).getByText('Nocleg w trasie')).toBeTruthy();
    expect(within(rows[0]!).getByText('Odpoczynek dobowy 9 godz.')).toBeTruthy();
    expect(within(rows[1]!).getByText('Podwójna obsada')).toBeTruthy();
    expect(within(rows[2]!).getByText('Jeden kierowca')).toBeTruthy();
    for (const row of rows) {
      expect(row.querySelector('button')).toBeNull();
      expect(row.querySelector('[data-hos="compliant"]')).toBeTruthy();
    }
    fireEvent.click(rows[1]!);
    expect(onOpen).toHaveBeenCalledWith(trips[1]!.id);
  });
});
