import { Check, FileSignature, PenLine } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import type { TripStop } from '@/api/logistics';
import { EmptyState } from '@/components/feedback/EmptyState';
import { Section } from '@/components/layout/Section';
import { PdfViewerDialog } from '@/components/shell/PdfViewerDialog';
import { Button } from '@/components/ui/button';
import { formatDateTime } from '@/lib/format';

/** SCR-406 PoD card for the selected delivery (receiver, time, seal, shortages, photos) + document preview. */
export function TripPodCard({ stop }: { stop: TripStop | null }) {
  const { t } = useTranslation();
  const [open, setOpen] = React.useState(false);
  const pod = stop?.pod;

  if (!stop || !pod) {
    return (
      <Section>
        <EmptyState
          size='inline'
          icon={FileSignature}
          title={t('logistics.kurs.pod.emptyTitle')}
          description={t('logistics.kurs.pod.emptyBody')}
        />
      </Section>
    );
  }

  const rows: [string, React.ReactNode][] = [
    [t('logistics.kurs.pod.receivedBy'), pod.receivedBy],
    [t('logistics.kurs.pod.time'), formatDateTime(pod.at)],
    [
      t('logistics.kurs.pod.seal'),
      <span key='seal' className='inline-flex items-center gap-1'>
        {pod.seal}
        {pod.sealOk ? <Check aria-hidden className='size-3.5 text-status-success-fg' /> : null}
      </span>,
    ],
    [t('logistics.kurs.pod.shortages'), pod.shortages ?? t('logistics.kurs.pod.none')],
    [t('logistics.kurs.pod.photos'), pod.photos],
  ];

  const list = (
    <dl className='grid gap-2'>
      {rows.map(([label, value]) => (
        <div key={label} className='flex items-baseline justify-between gap-4'>
          <dt className='type-body text-muted-foreground'>{label}</dt>
          <dd className='type-body-strong text-right text-foreground'>{value}</dd>
        </div>
      ))}
    </dl>
  );

  return (
    <>
      <Section
        title={t('logistics.kurs.pod.title', { company: stop.company })}
        contentClassName='flex flex-col gap-4'
      >
        {list}
        <Button variant='outline' className='w-fit' onClick={() => setOpen(true)}>
          <PenLine aria-hidden />
          {t('logistics.kurs.showPod')}
        </Button>
      </Section>
      <PdfViewerDialog
        open={open}
        onOpenChange={setOpen}
        documentNumber={`POD/${stop.company.slice(0, 3).toUpperCase()}/${stop.seq}`}
        documentType={t('logistics.kurs.pod.document')}
        date={formatDateTime(pod.at)}
      >
        <div className='flex flex-col gap-4 p-6'>
          <p className='type-heading-3'>
            {t('logistics.kurs.pod.title', { company: stop.company })}
          </p>
          {list}
        </div>
      </PdfViewerDialog>
    </>
  );
}
