import { TriangleAlert } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useCompleteLoadingMutation, type DockBooking } from '@/api/warehouse';
import { SignaturePad, type SignatureValue } from '@/components/domain/driver/SignaturePad';
import { Field } from '@/components/forms/FormField';
import { KeyValueList } from '@/components/layout/KeyValueList';
import { FormDialog } from '@/components/overlays/FormDialog';
import { toast } from '@/components/overlays/toast';
import { displayName } from '@/components/shell/session-helpers';
import { Alert, AlertDescription, AlertTitle } from '@/components/ui/alert';
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from '@/components/ui/select';
import { formatDateTime, formatNumber } from '@/lib/format';
import useAuthStore from '@/service/auth/auth-store';

import { useWarehouseError } from '../shared/errors';

const SHORT_REASONS = ['damaged', 'missing', 'noSpace', 'other'] as const;

export interface LoadingSignaturesDialogProps {
  booking: DockBooking;
  dockLabel: string;
  sealNo: string;
  open: boolean;
  onOpenChange: (open: boolean) => void;
  /** 422 SEAL_REQUIRED etc. — shown as the page banner after the dialog closes. */
  onFailed: (error: unknown) => void;
}

/** DLG-316 Podpisy przy załadunku — HU summary, seal, both signatures; partial → SHORT_LOADED with reason. */
export function LoadingSignaturesDialog({
  booking,
  dockLabel,
  sealNo,
  open,
  onOpenChange,
  onFailed,
}: LoadingSignaturesDialogProps) {
  const { t } = useTranslation();
  const mutation = useCompleteLoadingMutation();
  const toError = useWarehouseError();
  const [driver, setDriver] = React.useState<SignatureValue | null>(null);
  const [storekeeper, setStorekeeper] = React.useState<SignatureValue | null>(null);
  const [reason, setReason] = React.useState('');
  const [submitted, setSubmitted] = React.useState(false);

  React.useEffect(() => {
    if (!open) return;
    setDriver(null);
    setStorekeeper(null);
    setReason('');
    setSubmitted(false);
    mutation.reset();
    // eslint-disable-next-line react-hooks/exhaustive-deps -- reset only when the dialog opens
  }, [open]);

  const units = booking.units ?? [];
  const storekeeperName = displayName(useAuthStore(state => state.userData));
  const loaded = units.filter(u => u.scanned).length;
  const missing = units.length - loaded;
  const signed = (v: SignatureValue | null) => Boolean(v?.dataUrl);
  const sigError = (v: SignatureValue | null) =>
    submitted && !signed(v) ? t('warehouse.signatures.required') : undefined;
  const reasonError =
    submitted && missing > 0 && !reason ? t('warehouse.signatures.reasonRequired') : undefined;

  const submit = () => {
    setSubmitted(true);
    if (!signed(driver) || !signed(storekeeper) || (missing > 0 && !reason)) return;
    mutation.mutate(
      {
        slotId: booking.id,
        sealNo,
        driverName: driver?.name ?? '',
        storekeeperName: storekeeper?.name ?? '',
        shortReason: missing > 0 ? t(`warehouse.signatures.reasons.${reason}`) : undefined,
      },
      {
        onSuccess: () => {
          toast.success(
            t(missing > 0 ? 'warehouse.signatures.doneShort' : 'warehouse.signatures.done')
          );
          onOpenChange(false);
        },
        onError: error => {
          if (toError(error)?.code === 'SEAL_REQUIRED') {
            onOpenChange(false);
            onFailed(error);
          }
        },
      }
    );
  };

  const error = toError(mutation.error);
  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      title={t('warehouse.signatures.title')}
      description={t('warehouse.signatures.description', {
        trip: booking.tripNo,
        dock: dockLabel,
        time: formatDateTime(new Date()),
      })}
      submitLabel={t('warehouse.signatures.submit')}
      onSubmit={submit}
      submitting={mutation.isPending}
      error={error && error.code !== 'SEAL_REQUIRED' ? error : null}
    >
      <KeyValueList
        items={[
          {
            label: t('warehouse.signatures.loaded'),
            value: t('warehouse.signatures.loadedValue', {
              loaded,
              total: units.length,
              weight: formatNumber(
                units.filter(u => u.scanned).reduce((sum, u) => sum + u.weightKg, 0)
              ),
            }),
          },
          {
            label: t('warehouse.signatures.seal'),
            value: sealNo || t('warehouse.signatures.noSeal'),
          },
          {
            label: t('warehouse.signatures.documents'),
            value:
              (booking.documents ?? [])
                .map(d => t(`warehouse.slot.docType.${d.kind}`))
                .join(', ') || '—',
          },
        ]}
      />
      {missing > 0 ? (
        <>
          <Alert tone='warning'>
            <TriangleAlert aria-hidden />
            <AlertTitle>{t('warehouse.signatures.partialTitle')}</AlertTitle>
            <AlertDescription>
              {t('warehouse.signatures.partialDescription', { count: missing })}
            </AlertDescription>
          </Alert>
          <Field label={t('warehouse.signatures.reason')} required error={reasonError}>
            <Select value={reason} onValueChange={setReason}>
              <SelectTrigger className='w-full'>
                <SelectValue placeholder={t('warehouse.signatures.reasonPlaceholder')} />
              </SelectTrigger>
              <SelectContent>
                {SHORT_REASONS.map(r => (
                  <SelectItem key={r} value={r}>
                    {t(`warehouse.signatures.reasons.${r}`)}
                  </SelectItem>
                ))}
              </SelectContent>
            </Select>
          </Field>
        </>
      ) : null}
      <div className='grid gap-4 sm:grid-cols-2'>
        <SignaturePad
          label={t('warehouse.signatures.driver', { name: booking.driverName ?? '—' })}
          defaultName={booking.driverName}
          onChange={setDriver}
          error={sigError(driver)}
          height={120}
        />
        <SignaturePad
          label={t('warehouse.signatures.storekeeper', { name: storekeeperName })}
          defaultName={storekeeperName}
          onChange={setStorekeeper}
          error={sigError(storekeeper)}
          height={120}
        />
      </div>
    </FormDialog>
  );
}
