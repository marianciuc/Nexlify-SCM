import { Link } from '@tanstack/react-router';
import {
  ArrowLeft,
  CircleAlert,
  CircleCheck,
  FileText,
  Forklift,
  Lock,
  PenLine,
  ScanBarcode,
  TriangleAlert,
} from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import {
  useLoadingDayQuery,
  useScanHuMutation,
  useStartLoadingMutation,
  type DockBooking,
  type LoadingDocument,
} from '@/api/warehouse';
import { TruckLoadPlan } from '@/components/domain/logistics/TruckLoadPlan';
import { HuScanList, type HuScanItem } from '@/components/domain/warehouse/HuScanList';
import { Field } from '@/components/forms/FormField';
import { KeyValueList } from '@/components/layout/KeyValueList';
import { Section } from '@/components/layout/Section';
import { toast } from '@/components/overlays/toast';
import { useUrlDialog } from '@/components/overlays/useUrlDialog';
import { PdfViewerDialog } from '@/components/shell/PdfViewerDialog';
import { StatusChip } from '@/components/status/StatusChip';
import { Alert, AlertDescription, AlertTitle } from '@/components/ui/alert';
import { Button } from '@/components/ui/button';
import { buttonVariants } from '@/components/ui/button-variants';
import { Input } from '@/components/ui/input';
import { formatDate, formatTime } from '@/lib/format';
import { DetailPage } from '@/patterns/DetailPage';

import { DocumentListItem } from '../shared/DocumentListItem';
import { useWarehouseError, type WarehouseErrorText } from '../shared/errors';
import { OperationErrorBanner } from '../shared/OperationErrorBanner';
import { ScanDialog } from '../shared/ScanDialog';

import { LoadingSignaturesDialog } from './LoadingSignaturesDialog';

const DOC_STATUS_TONE = { READY: 'success', TO_SIGN: 'neutral', SIGNED: 'success' } as const;
const DOC_STATUS_ICON = { READY: CircleCheck, TO_SIGN: PenLine, SIGNED: CircleCheck } as const;

/** SCR-319 Załadunek — slot (84 SCR-319.01–.05, DLG-207, DLG-010, DLG-316). */
export function LoadingSlotScreen({ slotId }: { slotId: string }) {
  const { t } = useTranslation();
  const query = useLoadingDayQuery();
  const booking = query.data?.bookings.find(b => b.id === slotId && b.tripNo);

  const back = (
    <Link
      to='/supplier/loading'
      className={buttonVariants({ variant: 'link', className: 'h-auto self-start px-0' })}
    >
      <ArrowLeft aria-hidden />
      {t('warehouse.slot.back')}
    </Link>
  );

  if (!booking || !query.data) {
    return (
      <DetailPage
        header={{ eyebrow: back, title: t('warehouse.slot.title', { trip: slotId }) }}
        state={
          query.isLoading
            ? { type: 'loading' }
            : query.isError
              ? { type: 'error', onRetry: () => void query.refetch() }
              : { type: 'notFound' }
        }
      >
        {null}
      </DetailPage>
    );
  }
  const dockLabel = query.data.docks.find(d => d.id === booking.dockId)?.label ?? booking.dockId;
  return <SlotContent booking={booking} dockLabel={dockLabel} back={back} />;
}

function SlotContent({
  booking,
  dockLabel,
  back,
}: {
  booking: DockBooking;
  dockLabel: string;
  back: React.ReactNode;
}) {
  const { t } = useTranslation();
  const toError = useWarehouseError();
  const scan = useScanHuMutation();
  const start = useStartLoadingMutation();
  const signDialog = useUrlDialog('DLG-316');
  const [scanOpen, setScanOpen] = React.useState(false);
  const [preview, setPreview] = React.useState<LoadingDocument | null>(null);
  const [sealNo, setSealNo] = React.useState(booking.sealNo ?? '');
  const [lastError, setLastError] = React.useState<WarehouseErrorText | null>(null);
  const [lastScanned, setLastScanned] = React.useState<string | null>(null);

  const vehicle = booking.vehicle?.type ?? 'TRUCK';
  const sealRequired = vehicle !== 'VAN';
  const units = booking.units ?? [];
  const finished = booking.status === 'LOADED' || booking.status === 'SHORT_LOADED';
  const notStarted = booking.status === 'PROPOSED' || booking.status === 'CONFIRMED';
  const sealError =
    lastError?.code === 'SEAL_REQUIRED' && !sealNo.trim() ? lastError.title : undefined;

  const items: HuScanItem[] = [
    ...units
      .filter(u => u.scanned)
      .map(u => ({ sscc: u.sscc, status: 'scanned' as const, detail: unitDetail(u) })),
    ...(booking.foreignScans ?? []).map(f => ({
      sscc: f.sscc,
      status: 'error' as const,
      errorMessage: t('warehouse.slot.foreign', { trip: booking.tripNo }),
    })),
    ...units
      .filter(u => !u.scanned)
      .map(u => ({ sscc: u.sscc, status: 'pending' as const, detail: unitDetail(u) })),
  ];

  function unitDetail(u: { label: string; stop: number; weightKg: number }) {
    return t('warehouse.slot.unitDetail', { label: u.label, stop: u.stop, weight: u.weightKg });
  }

  const onScan = (code: string) => {
    setScanOpen(false);
    scan.mutate(
      { slotId: booking.id, code },
      {
        onSuccess: () => {
          setLastError(null);
          setLastScanned(code);
          toast.success(t('warehouse.slot.scanned', { code }));
        },
        onError: error => setLastError(toError(error, { trip: booking.tripNo ?? '' })),
      }
    );
  };

  const finish = () => {
    if (sealRequired && !sealNo.trim()) {
      setLastError({
        code: 'SEAL_REQUIRED',
        title: t('warehouse.errors.SEAL_REQUIRED.title'),
        description: t('warehouse.errors.SEAL_REQUIRED.description'),
      });
      return;
    }
    setLastError(null);
    signDialog.openDialog();
  };

  const lastForeign = booking.foreignScans?.[booking.foreignScans.length - 1];

  return (
    <>
      <DetailPage
        header={{
          eyebrow: back,
          title: t('warehouse.slot.title', { trip: booking.tripNo }),
          status: <StatusChip machine='dockSlot' status={booking.status} size='md' />,
          meta: t('warehouse.slot.meta', {
            dock: dockLabel,
            window: `${formatTime(booking.start)}–${formatTime(booking.end)}`,
            plate: booking.vehicle?.plate ?? '—',
            vehicle,
            driver: booking.driverName ?? '—',
          }),
          actions: (
            <>
              <Button
                variant='outline'
                onClick={() => booking.documents?.[0] && setPreview(booking.documents[0])}
              >
                <FileText aria-hidden />
                {t('warehouse.slot.documents')}
              </Button>
              {notStarted ? (
                <Button
                  onClick={() =>
                    start.mutate(
                      { slotId: booking.id },
                      { onSuccess: () => toast.success(t('warehouse.slot.started')) }
                    )
                  }
                  loading={start.isPending}
                  disabled={booking.status === 'PROPOSED'}
                >
                  <Forklift aria-hidden />
                  {t('warehouse.slot.start')}
                </Button>
              ) : (
                <>
                  <Button variant='outline' onClick={() => setScanOpen(true)} disabled={finished}>
                    <ScanBarcode aria-hidden />
                    {t('warehouse.slot.scan')}
                  </Button>
                  <Button onClick={finish} disabled={finished}>
                    <PenLine aria-hidden />
                    {t('warehouse.slot.finish')}
                  </Button>
                </>
              )}
            </>
          ),
        }}
        above={
          lastError ? (
            <OperationErrorBanner error={lastError} />
          ) : booking.status === 'SHORT_LOADED' ? (
            <Alert tone='warning' layout='banner'>
              <TriangleAlert aria-hidden />
              <AlertTitle>{t('warehouse.slot.shortBanner.title')}</AlertTitle>
              <AlertDescription>
                {t('warehouse.slot.shortBanner.description', {
                  reason: booking.shortReason ?? '—',
                  loaded: units.filter(u => u.scanned).length,
                  total: units.length,
                })}
              </AlertDescription>
            </Alert>
          ) : booking.status === 'LOADED' ? (
            <Alert tone='success' layout='banner'>
              <CircleCheck aria-hidden />
              <AlertTitle>{t('warehouse.slot.loadedBanner.title')}</AlertTitle>
              <AlertDescription>{t('warehouse.slot.loadedBanner.description')}</AlertDescription>
            </Alert>
          ) : undefined
        }
        asideLabel={t('warehouse.slot.seal.title')}
        aside={
          <>
            <Section title={t('warehouse.slot.seal.title')}>
              <div className='flex flex-col gap-4'>
                <Field
                  label={t('warehouse.slot.seal.label')}
                  required={sealRequired}
                  hint={t(
                    sealRequired ? 'warehouse.slot.seal.hint' : 'warehouse.slot.seal.optional'
                  )}
                  error={sealError}
                >
                  <div className='relative'>
                    <Lock
                      aria-hidden
                      className='pointer-events-none absolute top-1/2 left-3 size-4 -translate-y-1/2 text-muted-foreground'
                    />
                    <Input
                      value={sealNo}
                      onChange={e => setSealNo(e.target.value)}
                      placeholder='PL-2026-000000'
                      disabled={finished}
                      className='pl-9 font-mono'
                      aria-label={t('warehouse.slot.seal.label')}
                    />
                  </div>
                </Field>
                <ul className='flex flex-col'>
                  {(booking.documents ?? []).map(doc => (
                    <DocumentListItem
                      key={doc.number}
                      mono
                      title={doc.number}
                      caption={t(`warehouse.slot.docCaption.${doc.kind}`, { order: doc.caption })}
                      chip={
                        <StatusChip
                          tone={DOC_STATUS_TONE[doc.status]}
                          icon={DOC_STATUS_ICON[doc.status]}
                          label={t(`warehouse.slot.docStatus.${doc.status}`)}
                        />
                      }
                      onOpen={() => setPreview(doc)}
                    />
                  ))}
                </ul>
              </div>
            </Section>
            {lastForeign && !finished ? (
              <Alert tone='danger'>
                <CircleAlert aria-hidden />
                <AlertTitle>{t('warehouse.slot.foreignAlert.title')}</AlertTitle>
                <AlertDescription>
                  {t('warehouse.slot.foreignAlert.description', {
                    tail: lastForeign.sscc.slice(-5),
                    trip: booking.tripNo,
                  })}
                </AlertDescription>
              </Alert>
            ) : null}
          </>
        }
      >
        <Section
          title={t('warehouse.slot.plan.title')}
          description={t('warehouse.slot.plan.description')}
        >
          <TruckLoadPlan
            vehicle={vehicle}
            slots={booking.plan ?? []}
            caption={t('warehouse.slot.plan.caption', {
              vehicle: t(`warehouse.slot.vehicle.${vehicle}`),
              pallets: t('warehouse.common.pallets', {
                count: (booking.plan ?? []).filter(Boolean).length,
              }),
            })}
          />
        </Section>
        <Section
          title={t('warehouse.slot.units.title')}
          actions={
            lastScanned ? (
              <StatusChip
                tone='warning'
                icon={ScanBarcode}
                label={<span className='font-mono'>{lastScanned}</span>}
              />
            ) : undefined
          }
        >
          <HuScanList
            items={items}
            expected={units.length}
            scanned={units.filter(u => u.scanned).length}
          />
        </Section>
      </DetailPage>

      <ScanDialog
        open={scanOpen}
        onOpenChange={setScanOpen}
        title={t('warehouse.slot.scanDialog.title')}
        description={t('warehouse.slot.scanDialog.description', {
          trip: booking.tripNo,
          scanned: units.filter(u => u.scanned).length,
          total: units.length,
        })}
        onDetected={onScan}
      >
        <KeyValueList
          density='compact'
          items={units
            .filter(u => !u.scanned)
            .map(u => ({ id: u.sscc, label: unitDetail(u), value: u.sscc, mono: true }))}
        />
      </ScanDialog>
      <LoadingSignaturesDialog
        booking={booking}
        dockLabel={dockLabel}
        sealNo={sealNo}
        open={signDialog.open}
        onOpenChange={signDialog.onOpenChange}
        onFailed={error => setLastError(toError(error))}
      />
      <PdfViewerDialog
        open={preview !== null}
        onOpenChange={open => !open && setPreview(null)}
        documentNumber={preview?.number ?? ''}
        documentType={preview ? t(`warehouse.slot.docType.${preview.kind}`) : ''}
        date={formatDate(booking.start)}
      >
        <KeyValueList
          items={units.map(u => ({ id: u.sscc, label: unitDetail(u), value: u.sscc, mono: true }))}
        />
      </PdfViewerDialog>
    </>
  );
}
