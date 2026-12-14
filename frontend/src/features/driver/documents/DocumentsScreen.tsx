import {
  ArrowLeft,
  Check,
  FileText,
  Layers,
  Minus,
  ShieldCheck,
  WifiOff,
  type LucideIcon,
} from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useDriverTripQuery, type DriverDocument, type DriverTrip } from '@/api/driver';
import { useUrlDialog } from '@/components/overlays';
import { PdfViewerDialog } from '@/components/shell/PdfViewerDialog';
import { StatusChip } from '@/components/status/StatusChip';
import { Alert, AlertDescription } from '@/components/ui/alert';
import { Button } from '@/components/ui/button';
import { formatDate } from '@/lib/format';
import { MobilePage } from '@/patterns/MobileShell';

import { DriverListCard } from '../components/DriverListCard';
import { DriverStateScreen } from '../components/DriverStateScreen';
import { useDriverBanner, useDriverNav } from '../hooks';

const ICON: Record<DriverDocument['kind'], LucideIcon> = {
  CMR: FileText,
  LOAD_PLAN: Layers,
  WZ: FileText,
  ADR: ShieldCheck,
};

/** SCR-508 Dokumenty kursu (Figma 107:1637): CMR, load plan, WZ, ADR; a document opens DLG-010. */
export function DocumentsScreen() {
  const { t } = useTranslation();
  const nav = useDriverNav();
  const query = useDriverTripQuery();
  if (!query.data)
    return (
      <DriverStateScreen query={query} title={t('driver.documents.title')} onBack={nav.today} />
    );
  return <DocumentsContent trip={query.data} />;
}

function DocumentsContent({ trip }: { trip: DriverTrip }) {
  const { t } = useTranslation();
  const nav = useDriverNav();
  const banner = useDriverBanner();
  const viewer = useUrlDialog('DLG-010');
  const [selectedId, setSelectedId] = React.useState<string | null>(null);
  const selected =
    trip.documents.find(d => d.id === selectedId) ?? trip.documents.find(d => d.state !== 'na');

  const chip = (doc: DriverDocument) =>
    doc.state === 'signed' ? (
      <StatusChip tone='success' icon={Check} label={t('driver.documents.signed')} />
    ) : doc.state === 'pdf' ? (
      <StatusChip tone='neutral' icon={FileText} label={t('driver.documents.pdf')} />
    ) : (
      <StatusChip tone='neutral' icon={Minus} label={t('driver.documents.na')} />
    );

  return (
    <MobilePage
      title={t('driver.documents.title')}
      subtitle={t('driver.documents.subtitle', { number: trip.number, plate: trip.vehiclePlate })}
      onBack={nav.today}
      banner={banner}
      bottomAction={
        <Button size='lg' className='h-12' onClick={nav.today}>
          <ArrowLeft aria-hidden />
          {t('driver.common.back')}
        </Button>
      }
    >
      <DriverListCard
        label={t('driver.documents.title')}
        items={trip.documents.map(doc => ({
          id: doc.id,
          icon: ICON[doc.kind],
          title: doc.number,
          detail: doc.detail,
          aside: chip(doc),
          ariaLabel:
            doc.state === 'na' ? undefined : t('driver.documents.open', { name: doc.number }),
          onClick:
            doc.state === 'na'
              ? undefined
              : () => {
                  setSelectedId(doc.id);
                  viewer.openDialog();
                },
        }))}
      />
      <Alert tone='neutral'>
        <WifiOff aria-hidden />
        <AlertDescription>{t('driver.documents.offlineNote')}</AlertDescription>
      </Alert>
      {selected ? (
        <PdfViewerDialog
          open={viewer.open}
          onOpenChange={viewer.onOpenChange}
          documentNumber={selected.number}
          documentType={t(`driver.documents.kinds.${selected.kind}`)}
          date={formatDate(trip.date)}
        >
          {/* TODO(api): PDF from the documents service; fixture preview until then. */}
          <div className='flex flex-col gap-1 rounded-md border border-border bg-card p-4'>
            <span className='type-mono-strong text-foreground'>{selected.number}</span>
            <span className='type-body text-foreground'>{selected.detail}</span>
            <span className='type-caption text-muted-foreground'>
              {t('driver.documents.subtitle', { number: trip.number, plate: trip.vehiclePlate })}
            </span>
          </div>
        </PdfViewerDialog>
      ) : null}
    </MobilePage>
  );
}
