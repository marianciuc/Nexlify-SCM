import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useRequestDockSlotChangeMutation, warsawAt, type DockBooking } from '@/api/warehouse';
import { Field } from '@/components/forms/FormField';
import { FormDialog } from '@/components/overlays/FormDialog';
import { toast } from '@/components/overlays/toast';
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from '@/components/ui/select';
import { Textarea } from '@/components/ui/textarea';
import { formatTime } from '@/lib/format';

import { useWarehouseError } from '../shared/errors';
import { warsawDayDiff } from '../shared/time';

const REASONS = ['picking', 'dockBusy', 'staff', 'other'] as const;
const COMMENT_MAX = 500;

/** 30-minute windows 05:00–20:00; the planner rejects the ones the trip cannot make (422 DOCK_SLOT_INFEASIBLE). */
const WINDOWS = Array.from({ length: 30 }, (_, i) => {
  const start = 5 * 60 + i * 30;
  const hhmm = (m: number) =>
    `${String(Math.floor(m / 60)).padStart(2, '0')}:${String(m % 60).padStart(2, '0')}`;
  return { start: hhmm(start), end: hhmm(start + 30) };
});

export interface RescheduleSlotDialogProps {
  /** Trips that can still be moved (PROPOSED / CONFIRMED). */
  slots: DockBooking[];
  /** Slot from the row action; without it the dialog offers a slot picker. */
  initialSlotId?: string | null;
  docks: Array<{ id: string; label: string }>;
  open: boolean;
  onOpenChange: (open: boolean) => void;
}

/** DLG-315 Inna godzina załadunku (84 DLG-315.01 Wyślij prośbę → toast, X1 422 DOCK_SLOT_INFEASIBLE). */
export function RescheduleSlotDialog({
  slots,
  initialSlotId,
  docks,
  open,
  onOpenChange,
}: RescheduleSlotDialogProps) {
  const { t } = useTranslation();
  const mutation = useRequestDockSlotChangeMutation();
  const toError = useWarehouseError();
  const [slotId, setSlotId] = React.useState('');
  const [preferred, setPreferred] = React.useState('');
  const [reason, setReason] = React.useState('');
  const [comment, setComment] = React.useState('');
  const [submitted, setSubmitted] = React.useState(false);

  React.useEffect(() => {
    if (!open) return;
    const initial = slots.find(s => s.id === initialSlotId) ?? slots[0];
    setSlotId(initial?.id ?? '');
    setPreferred('');
    setReason('');
    setComment('');
    setSubmitted(false);
    mutation.reset();
    // eslint-disable-next-line react-hooks/exhaustive-deps -- reset only when the dialog opens
  }, [open, initialSlotId]);

  // Slots may arrive after the dialog opened from the URL (`?dialog=DLG-315`): fall back to the first one.
  const slot = slots.find(s => s.id === slotId) ?? slots[0];
  const dockLabel = (id: string) => docks.find(d => d.id === id)?.label ?? id;
  const slotWindow = (s: DockBooking) => `${formatTime(s.start)}–${formatTime(s.end)}`;
  const windowError =
    submitted && !preferred ? t('warehouse.reschedule.windowRequired') : undefined;
  const reasonError = submitted && !reason ? t('warehouse.reschedule.reasonRequired') : undefined;

  const toIso = (hhmm: string) => {
    const [h = 0, m = 0] = hhmm.split(':').map(Number);
    return warsawAt(slot ? warsawDayDiff(slot.start) : 0, h, m);
  };

  const submit = () => {
    setSubmitted(true);
    const chosen = WINDOWS.find(w => w.start === preferred);
    if (!slot || !chosen || !reason) return;
    mutation.mutate(
      {
        slotId: slot.id,
        start: toIso(chosen.start),
        end: toIso(chosen.end),
        reason: [t(`warehouse.reschedule.reasons.${reason}`), comment.trim()]
          .filter(Boolean)
          .join(' — '),
      },
      {
        onSuccess: () => {
          toast.success(t('warehouse.reschedule.done'));
          onOpenChange(false);
        },
      }
    );
  };

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      title={t('warehouse.reschedule.title')}
      description={
        slot
          ? t('warehouse.reschedule.description', {
              trip: slot.tripNo,
              window: slotWindow(slot),
              dock: dockLabel(slot.dockId),
            })
          : undefined
      }
      submitLabel={t('warehouse.reschedule.submit')}
      onSubmit={submit}
      submitting={mutation.isPending}
      error={toError(mutation.error)}
    >
      {!initialSlotId && slots.length > 1 ? (
        <Field label={t('warehouse.reschedule.slot')} required>
          <Select value={slot?.id ?? ''} onValueChange={setSlotId}>
            <SelectTrigger className='w-full sm:w-72'>
              <SelectValue />
            </SelectTrigger>
            <SelectContent>
              {slots.map(s => (
                <SelectItem key={s.id} value={s.id}>
                  {t('warehouse.reschedule.slotOption', {
                    trip: s.tripNo,
                    dock: dockLabel(s.dockId),
                    window: slotWindow(s),
                  })}
                </SelectItem>
              ))}
            </SelectContent>
          </Select>
        </Field>
      ) : null}
      <Field label={t('warehouse.reschedule.window')} required error={windowError}>
        <Select value={preferred} onValueChange={setPreferred}>
          <SelectTrigger className='w-full sm:w-52'>
            <SelectValue placeholder='—' />
          </SelectTrigger>
          <SelectContent className='max-h-72'>
            {WINDOWS.map(w => (
              <SelectItem key={w.start} value={w.start}>
                {`${w.start}–${w.end}`}
              </SelectItem>
            ))}
          </SelectContent>
        </Select>
      </Field>
      <Field label={t('warehouse.reschedule.reason')} required error={reasonError}>
        <Select value={reason} onValueChange={setReason}>
          <SelectTrigger className='w-full sm:w-52'>
            <SelectValue placeholder={t('warehouse.reschedule.reasonPlaceholder')} />
          </SelectTrigger>
          <SelectContent>
            {REASONS.map(r => (
              <SelectItem key={r} value={r}>
                {t(`warehouse.reschedule.reasons.${r}`)}
              </SelectItem>
            ))}
          </SelectContent>
        </Select>
      </Field>
      <Field label={t('warehouse.reschedule.comment')} hint={`${comment.length} / ${COMMENT_MAX}`}>
        <Textarea
          value={comment}
          maxLength={COMMENT_MAX}
          onChange={e => setComment(e.target.value)}
          placeholder={t('warehouse.reschedule.commentPlaceholder')}
          rows={3}
        />
      </Field>
    </FormDialog>
  );
}
