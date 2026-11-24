import * as React from 'react';
import { useTranslation } from 'react-i18next';

import type { PlanStop, PlanTrip } from '@/api/logistics';
import type { MapRoute } from '@/components/domain/logistics';
import { formatDate, formatMoney, formatNumber, formatTime, formatWeekdayDate } from '@/lib/format';

const capitalize = (s: string) => (s ? s.charAt(0).toUpperCase() + s.slice(1) : s);

/** Local calendar day `YYYY-MM-DD` of a date (browser zone; fixtures are Europe/Warsaw). */
const dayKey = (d: Date) =>
  `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;

/** ISO date `2026-11-20` → Date at local noon (no zone drift). */
export const isoDateToDate = (iso: string) => new Date(`${iso}T12:00:00`);
export const dateToIso = (d: Date) => dayKey(d);

/** Logistics copy helpers shared by the planner, the run result and trips. */
export function useLogisticsFormat() {
  const { t } = useTranslation();
  return React.useMemo(
    () => ({
      /** `7 godz. 50 min` */
      duration: (minutes: number) => {
        const h = Math.floor(minutes / 60);
        const m = Math.round(minutes % 60);
        if (h === 0) return t('logistics.common.durationMinutes', { m });
        if (m === 0) return t('logistics.common.durationHours', { h });
        return t('logistics.common.duration', { h, m });
      },
      /** `612 km` */
      km: (value: number) =>
        t('logistics.common.km', { value: formatNumber(value, { maximumFractionDigits: 0 }) }),
      /** `9 860 zł` (whole złoty in KPIs and lists). */
      money: (value: number) => formatMoney(value, { trimZeros: true }),
      /** `czw., 20 lis 2026` */
      planDate: (iso: string) => formatWeekdayDate(isoDateToDate(iso)),
      /** `Czw., 20 lis 2026` at the start of a sentence. */
      planDateTitle: (iso: string) => capitalize(formatWeekdayDate(isoDateToDate(iso))),
      /** `20.11.2026` */
      shortDate: (iso: string) => formatDate(isoDateToDate(iso)),
      /** `wczoraj 15:00`, `dziś 09:12`, `13.11 15:00` */
      runTime: (iso: string) => {
        const d = new Date(iso);
        const time = formatTime(d);
        const today = new Date();
        const yesterday = new Date(today);
        yesterday.setDate(today.getDate() - 1);
        if (dayKey(d) === dayKey(today)) return t('logistics.common.today', { time });
        if (dayKey(d) === dayKey(yesterday)) return t('logistics.common.yesterday', { time });
        return t('logistics.common.dateTime', { date: formatDate(d).slice(0, 5), time });
      },
      stopName: (stop: Pick<PlanStop, 'kind' | 'company'>) =>
        t('logistics.common.stopName', {
          kind: t(`logistics.common.stopKind.${stop.kind}`),
          company: stop.company,
        }),
      /** `4 palety`, `3 palety (na 21.11)` */
      stopUnits: (stop: Pick<PlanStop, 'pallets' | 'forDate'>) => {
        const pallets = t('logistics.common.pallets', { count: stop.pallets });
        return stop.forDate
          ? t('logistics.drawer.unitsForDate', { pallets, date: stop.forDate })
          : pallets;
      },
      window: (stop: Pick<PlanStop, 'windowFrom' | 'windowTo'>) =>
        `${stop.windowFrom}–${stop.windowTo}`,
      percent: (fraction: number) =>
        `${formatNumber(fraction * 100, { maximumFractionDigits: 0 })} %`,
    }),
    [t]
  );
}

/** Plan trips → MapPanel routes (route colour = trip slot). */
export function tripsToMapRoutes(trips: PlanTrip[]): MapRoute[] {
  return trips.map(trip => ({
    id: trip.id,
    number: trip.route,
    name: `${trip.id} · ${trip.plate}`,
    stops: trip.stops.map(s => ({
      id: `${trip.id}-${s.seq}`,
      name: s.company,
      lat: s.lat,
      lng: s.lng,
      eta: s.eta,
    })),
  }));
}
