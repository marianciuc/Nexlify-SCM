import { AlarmClock, Clock, TriangleAlert } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import type { StatusTone } from '@/components/status/status-meta';
import { StatusChip } from '@/components/status/StatusChip';
import { EMPTY_VALUE } from '@/lib/format';

const HOUR = 3600 * 1000;

export interface SlaInfo {
  text: string;
  /** danger = overdue, warning = less than 48 h left, neutral otherwise. */
  tone: Extract<StatusTone, 'danger' | 'warning' | 'neutral'>;
  remainingMs: number;
}

type T = ReturnType<typeof useTranslation>['t'];

/** "zostało 5 godz." / "zostało 1 d 20 h" / "zostało 2 dni" / "po terminie 3 godz." (85 §2 short units). */
export function slaInfo(t: T, dueAt: string, now = Date.now()): SlaInfo {
  const remainingMs = new Date(dueAt).getTime() - now;
  const hours = Math.round(Math.abs(remainingMs) / HOUR);
  if (remainingMs < 0) {
    const text =
      hours >= 24
        ? t('admin.platform.sla.overdueDays', { count: Math.floor(hours / 24) })
        : t('admin.platform.sla.overdueHours', { count: Math.max(1, hours) });
    return { text, tone: 'danger', remainingMs };
  }
  let text: string;
  if (hours >= 48) text = t('admin.platform.sla.days', { count: Math.floor(hours / 24) });
  else if (hours >= 24) text = t('admin.platform.sla.dayHours', { hours: hours - 24 });
  else text = t('admin.platform.sla.hours', { count: Math.max(1, hours) });
  return { text, tone: hours < 48 ? 'warning' : 'neutral', remainingMs };
}

const TONE_ICON = { danger: TriangleAlert, warning: AlarmClock, neutral: Clock } as const;

/** SLA as text (KYB queue) or as a chip with clock / warning icon (moderation queue). `open=false` → "—". */
export function SlaValue({ dueAt, open = true, chip = false }: { dueAt: string; open?: boolean; chip?: boolean }) {
  const { t } = useTranslation();
  if (!open) return <>{EMPTY_VALUE}</>;
  const info = slaInfo(t, dueAt);
  if (!chip) return <span className={info.tone === 'danger' ? 'text-status-danger-fg' : undefined}>{info.text}</span>;
  return <StatusChip tone={info.tone} icon={TONE_ICON[info.tone]} label={info.text} />;
}

/** Re-render every minute so SLA countdowns stay current on long-open screens. */
export function useMinuteTick(): number {
  const [now, setNow] = React.useState(() => Date.now());
  React.useEffect(() => {
    const id = window.setInterval(() => setNow(Date.now()), 60 * 1000);
    return () => window.clearInterval(id);
  }, []);
  return now;
}
