import { Check, Info, Package, TriangleAlert } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { usePartialPickupMutation, type DriverPartialReason, type DriverStop } from '@/api/driver';
import { Field } from '@/components/forms/FormField';
import { MobileDrawer } from '@/components/overlays';
import { StatusChip } from '@/components/status/StatusChip';
import { Alert, AlertDescription } from '@/components/ui/alert';
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from '@/components/ui/select';

import { CommentField } from '../components/CommentField';
import { DrawerActions } from '../components/DrawerActions';
import { DriverListCard } from '../components/DriverListCard';
import { useDriverFormat } from '../format';
import { driverToast } from '../toast';

const REASONS: DriverPartialReason[] = ['NOT_READY', 'DAMAGED', 'NO_SPACE'];

export interface PartialPickupDrawerProps {
  stop: DriverStop;
  open: boolean;
  onOpenChange: (open: boolean) => void;
  onSaved: () => void;
}

/** DLG-502 Odbiór częściowy (Figma 108:1572): units not loaded + reason + comment. */
export function PartialPickupDrawer({
  stop,
  open,
  onOpenChange,
  onSaved,
}: PartialPickupDrawerProps) {
  const { t } = useTranslation();
  const fmt = useDriverFormat();
  const save = usePartialPickupMutation();
  const formId = React.useId();
  const [reason, setReason] = React.useState<DriverPartialReason | ''>('');
  const [comment, setComment] = React.useState('');
  const [submitted, setSubmitted] = React.useState(false);

  React.useEffect(() => {
    if (open) {
      setReason(stop.partial?.reason ?? '');
      setComment(stop.partial?.comment ?? '');
      setSubmitted(false);
    }
  }, [open, stop.partial]);

  const missing = stop.units.filter(u => !u.scanned);
  const scanned = stop.units.length - missing.length;
  const reasonError = submitted && !reason ? t('driver.partial.reasonError') : undefined;

  const submit = (e: React.FormEvent) => {
    e.preventDefault();
    setSubmitted(true);
    if (!reason) return;
    save.mutate(
      { stopId: stop.id, reason, comment },
      {
        onSuccess: () => {
          driverToast.success(t('driver.partial.saved'));
          onSaved();
        },
      }
    );
  };

  return (
    <MobileDrawer
      open={open}
      onOpenChange={onOpenChange}
      title={t('driver.partial.title')}
      description={t('driver.partial.description', {
        name: stop.site ? `${stop.name} · ${stop.site}` : stop.name,
        scanned,
        total: stop.units.length,
      })}
      footer={
        <DrawerActions
          formId={formId}
          submitLabel={t('driver.partial.submit')}
          submitIcon={Check}
          onCancel={() => onOpenChange(false)}
          pending={save.isPending}
        />
      }
    >
      <form id={formId} onSubmit={submit} noValidate className='flex flex-col gap-5 pt-2'>
        {missing.length ? (
          <DriverListCard
            items={missing.map(u => ({
              id: u.sscc,
              icon: Package,
              title: t('driver.partial.unitTitle', { label: u.label, stop: u.forStop }),
              detail: t('driver.partial.unitDetail', {
                sscc: u.sscc,
                weight: fmt.weight(u.weightKg),
              }),
              aside: (
                <StatusChip
                  tone='warning'
                  icon={TriangleAlert}
                  label={t('driver.partial.missing')}
                />
              ),
            }))}
          />
        ) : null}
        <Field label={t('driver.common.reason')} required error={reasonError}>
          <Select value={reason} onValueChange={v => setReason(v as DriverPartialReason)}>
            <SelectTrigger className='w-full text-base data-[size=default]:h-12'>
              <SelectValue placeholder={t('driver.partial.reasonPlaceholder')} />
            </SelectTrigger>
            <SelectContent>
              {REASONS.map(r => (
                <SelectItem key={r} value={r} className='min-h-11 text-base'>
                  {t(`driver.partial.reasons.${r}`)}
                </SelectItem>
              ))}
            </SelectContent>
          </Select>
        </Field>
        <CommentField value={comment} onChange={setComment} />
        <Alert tone='neutral'>
          <Info aria-hidden />
          <AlertDescription>{t('driver.partial.note')}</AlertDescription>
        </Alert>
      </form>
    </MobileDrawer>
  );
}
