import { ExternalLink, FileDown, RefreshCw, XCircle } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { isApiError } from '@/api/http';
import {
  isCourierTerminal,
  nextSimulatedStatuses,
  useCancelCourierMutation,
  useCourierConfigQuery,
  useCourierQuery,
  useDownloadCourierLabelMutation,
  useRefreshCourierMutation,
  useSimulateCourierMutation,
  PARCEL_DIMENSIONS_CM,
  type CourierView,
} from '@/api/logistics/courier';
import { Notice } from '@/components/feedback/Notice';
import { KeyValueList } from '@/components/layout/KeyValueList';
import { Section } from '@/components/layout/Section';
import { BackLink } from '@/components/navigation/BackLink';
import { useCrumbLabel } from '@/components/navigation/crumb-label';
import { ConfirmDialog } from '@/components/overlays/ConfirmDialog';
import { toast } from '@/components/overlays/toast';
import { Button } from '@/components/ui/button';
import { formatDateTime, formatMoney, formatQuantity } from '@/lib/format';
import { DetailPage } from '@/patterns/DetailPage';

import { courierErrorCopy } from './courier-errors';
import { providerLabel } from './courier-meta';
import { CourierStatusChip } from './CourierStatusChip';
import { CourierTimeline } from './CourierTimeline';

/** "Przesyłka kurierska" (/supplier/couriers/$id): status, tracking, receiver, history, label, cancel and the test-carrier panel. */
export function CourierDetailScreen({ id }: { id: string }) {
  const { t } = useTranslation();
  const query = useCourierQuery(id);
  const config = useCourierConfigQuery();
  const refresh = useRefreshCourierMutation();
  const cancel = useCancelCourierMutation();
  const simulate = useSimulateCourierMutation();
  const label = useDownloadCourierLabelMutation();
  const [cancelling, setCancelling] = React.useState(false);
  const parcel: CourierView | undefined = query.data;
  useCrumbLabel(parcel?.number);

  const back = (
    <BackLink to='/supplier/couriers' variant='link'>
      {t('courier.detail.back')}
    </BackLink>
  );

  if (!parcel) {
    const missing = query.isError && isApiError(query.error) && query.error.status === 404;
    return (
      <DetailPage
        header={{ eyebrow: back, title: t('courier.detail.title') }}
        state={
          query.isLoading
            ? { type: 'loading' }
            : query.isError && !missing
              ? { type: 'error', onRetry: () => void query.refetch() }
              : { type: 'notFound' }
        }
      >
        {null}
      </DetailPage>
    );
  }

  const cfg = config.data;
  const terminal = isCourierTerminal(parcel.status);
  const failure = refresh.error ?? cancel.error ?? simulate.error ?? label.error;
  const banner = failure ? courierErrorCopy(t, failure) : null;
  const clear = () => {
    refresh.reset();
    cancel.reset();
    simulate.reset();
    label.reset();
  };
  const price = cfg ? formatMoney(cfg.pricePerLabel, { currency: cfg.currency }) : null;
  const next = cfg?.simulation ? nextSimulatedStatuses(parcel.status) : [];

  return (
    <>
      <DetailPage
        header={{
          eyebrow: back,
          title: parcel.number,
          monoTitle: true,
          status: <CourierStatusChip status={parcel.status} size='md' />,
          meta: cfg ? [providerLabel(t, cfg.provider)] : undefined,
          actions: (
            <>
              <Button
                type='button'
                loading={label.isPending}
                disabled={!parcel.labelAvailable}
                onClick={() => {
                  clear();
                  label.mutate(parcel.id, { onSuccess: () => toast.success(t('courier.detail.labelSaved')) });
                }}
              >
                <FileDown aria-hidden />
                {t('courier.detail.label')}
              </Button>
              <Button
                type='button'
                variant='outline'
                loading={refresh.isPending}
                onClick={() => {
                  clear();
                  refresh.mutate(parcel.id);
                }}
              >
                <RefreshCw aria-hidden />
                {t('courier.detail.refresh')}
              </Button>
              {!terminal ? (
                <Button type='button' variant='outline' onClick={() => { clear(); setCancelling(true); }}>
                  <XCircle aria-hidden />
                  {t('courier.detail.cancel')}
                </Button>
              ) : null}
            </>
          ),
        }}
        above={
          <>
            {banner ? (
              <Notice tone='danger' layout='banner' title={banner.title} role='alert'>
                {banner.description}
              </Notice>
            ) : null}
            {parcel.status === 'FAILED' ? (
              <Notice tone='danger' layout='banner' title={t('courier.detail.failed.title')}>
                {t(`courier.detail.failed.${parcel.errorCode ?? 'UNKNOWN'}`, { defaultValue: t('courier.detail.failed.UNKNOWN') })}
              </Notice>
            ) : null}
            {parcel.status === 'CREATED' ? (
              <Notice tone='info' layout='banner' title={t('courier.detail.creating.title')}>
                {t('courier.detail.creating.text')}
              </Notice>
            ) : null}
          </>
        }
        aside={
          <div className='flex flex-col gap-5'>
            <Section title={t('courier.detail.labelSection')} data-testid='courier-label-section'>
              <p className='type-body text-muted-foreground' data-testid='courier-label-price'>
                {price ? t('courier.detail.labelPrice', { price }) : null}
              </p>
              <p className='type-caption mt-1 text-muted-foreground'>
                {parcel.labelIssuedAt
                  ? t('courier.detail.labelIssued', { at: formatDateTime(parcel.labelIssuedAt) })
                  : t('courier.detail.labelPending')}
              </p>
            </Section>
            {cfg?.simulation ? (
              <Section title={t('courier.simulation.title')} data-testid='courier-simulation'>
                <p className='type-caption mb-3 text-muted-foreground'>{t('courier.simulation.hint')}</p>
                {next.length === 0 ? (
                  <p className='type-body text-muted-foreground'>{t('courier.simulation.none')}</p>
                ) : (
                  <div className='flex flex-wrap gap-2'>
                    {next.map(status => (
                      <Button
                        key={status}
                        type='button'
                        size='sm'
                        variant='outline'
                        data-testid={`simulate-${status}`}
                        disabled={simulate.isPending}
                        onClick={() => {
                          clear();
                          simulate.mutate({ id: parcel.id, status });
                        }}
                      >
                        {t('courier.simulation.move', { status: t(`status.courier.${status}`) })}
                      </Button>
                    ))}
                  </div>
                )}
              </Section>
            ) : null}
            <Section title={t('courier.timeline.title')}>
              <CourierTimeline entries={parcel.timeline ?? []} />
            </Section>
          </div>
        }
      >
        <div className='flex min-w-0 flex-col gap-5'>
          <Section title={t('courier.detail.parcel')}>
            <KeyValueList
              items={[
                {
                  id: 'tracking',
                  label: t('courier.detail.tracking'),
                  mono: true,
                  value: parcel.trackingNumber ? (
                    parcel.trackingUrl ? (
                      <a
                        href={parcel.trackingUrl}
                        target='_blank'
                        rel='noreferrer noopener'
                        className='inline-flex items-center gap-1 text-primary hover:underline'
                        data-testid='courier-tracking'
                      >
                        {parcel.trackingNumber}
                        <ExternalLink className='size-3.5' aria-hidden />
                      </a>
                    ) : (
                      <span data-testid='courier-tracking'>{parcel.trackingNumber}</span>
                    )
                  ) : (
                    <span data-testid='courier-tracking'>{t('courier.detail.trackingPending')}</span>
                  ),
                },
                { id: 'service', label: t('courier.detail.service'), value: t(`courier.service.${parcel.service}`) },
                {
                  id: 'size',
                  label: t('courier.detail.size'),
                  value: t('courier.form.sizeOption', { size: parcel.parcelSize, dims: PARCEL_DIMENSIONS_CM[parcel.parcelSize] }),
                },
                { id: 'weight', label: t('courier.detail.weight'), value: formatQuantity(parcel.weightKg, 'kg') },
                ...(parcel.sourceNumber || parcel.sourceType === 'MANUAL'
                  ? [
                      {
                        id: 'source',
                        label: t('courier.detail.source'),
                        value: [t(`courier.source.${parcel.sourceType}`), parcel.sourceNumber].filter(Boolean).join(' · '),
                      },
                    ]
                  : []),
                ...(parcel.reference ? [{ id: 'reference', label: t('courier.detail.reference'), value: parcel.reference }] : []),
                ...(parcel.comments ? [{ id: 'comments', label: t('courier.detail.comments'), value: parcel.comments }] : []),
                { id: 'created', label: t('courier.detail.created'), value: formatDateTime(parcel.createdAt) },
                ...(parcel.deliveredAt ? [{ id: 'delivered', label: t('courier.detail.deliveredAt'), value: formatDateTime(parcel.deliveredAt) }] : []),
              ]}
            />
          </Section>
          <Section title={t('courier.detail.receiver')}>
            <KeyValueList
              items={[
                { id: 'name', label: t('courier.detail.receiverName'), value: parcel.receiverName },
                ...(parcel.receiverCompany ? [{ id: 'company', label: t('courier.detail.receiverCompany'), value: parcel.receiverCompany }] : []),
                { id: 'email', label: t('courier.detail.email'), value: parcel.receiverEmail },
                { id: 'phone', label: t('courier.detail.phone'), value: parcel.receiverPhone },
                parcel.lockerCode
                  ? { id: 'locker', label: t('courier.detail.locker'), value: parcel.lockerCode, mono: true }
                  : { id: 'address', label: t('courier.detail.address'), value: parcel.address ?? '—' },
              ]}
            />
          </Section>
        </div>
      </DetailPage>
      <ConfirmDialog
        open={cancelling}
        onOpenChange={setCancelling}
        type='destructive'
        title={t('courier.cancelDialog.title', { number: parcel.number })}
        description={t('courier.cancelDialog.description')}
        confirmLabel={t('courier.cancelDialog.confirm')}
        cancelLabel={t('courier.cancelDialog.keep')}
        onConfirm={async () => {
          try {
            await cancel.mutateAsync(parcel.id);
            toast.success(t('courier.cancelDialog.done', { number: parcel.number }));
          } catch {
            // the banner above the page names the refusal
          } finally {
            setCancelling(false);
          }
        }}
      />
    </>
  );
}
