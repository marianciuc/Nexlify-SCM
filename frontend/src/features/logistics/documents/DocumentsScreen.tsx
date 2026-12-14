import { createColumnHelper } from '@tanstack/react-table';
import { Download, Eye, Inbox } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { fixturesEnabled } from '@/api/fixtures-mode';
import { useKursQuery, useTransportDocumentsQuery, type TransportDocument } from '@/api/logistics';
import { ActionsCell, MonoCell, StatusCell, TextCell } from '@/components/data/DataTableCells';
import { EmptyState } from '@/components/feedback/EmptyState';
import { BackLink } from '@/components/navigation/BackLink';
import { toast, useUrlDialog } from '@/components/overlays';
import { PdfViewerDialog } from '@/components/shell/PdfViewerDialog';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { formatDate, formatDateTime } from '@/lib/format';
import { ListPage } from '@/patterns';

import { useLogisticsPath } from '../shared/base';


const col = createColumnHelper<TransportDocument>();

/**
 * SCR-416 Dokumenty przewozowe (/logistics/documents?trip=TR-0408): CMR / consignment note, packing lists, load plan,
 * WZ, PoD with number, stage and PDF (82). A document opens DLG-010 (84 SCR-416.01). Without `trip`: every trip.
 */
export function DocumentsScreen({ tripId }: { tripId?: string }) {
  const { t } = useTranslation();
  const lp = useLogisticsPath();
  const query = useTransportDocumentsQuery(tripId ?? '');
  const trip = useKursQuery(tripId ?? '');
  const viewer = useUrlDialog('DLG-010');
  const [selected, setSelected] = React.useState<TransportDocument | null>(null);
  const docs = React.useMemo(() => query.data ?? [], [query.data]);

  const stage = React.useCallback(
    (d: TransportDocument) =>
      d.stop === null ? t('logistics.documents.wholeTrip') : t('logistics.documents.stage', { seq: d.stop, name: d.stopName }),
    [t]
  );
  // Transport documents (CMR, WZ, labels) have metadata in logistic but no PDF endpoint yet: downloads are demo-only,
  // the preview shows the document data.
  const demo = fixturesEnabled();
  const download = React.useCallback(
    (d: TransportDocument) => toast.info(t('logistics.documents.downloading'), { description: `${d.number}.pdf` }),
    [t]
  );
  const { openDialog } = viewer;
  const preview = React.useCallback(
    (d: TransportDocument) => {
      setSelected(d);
      openDialog();
    },
    [openDialog]
  );

  const columns = React.useMemo(
    () => [
      col.accessor('number', {
        header: t('logistics.documents.col.document'),
        meta: { type: 'mono', width: '230px', mobile: 'title' },
        cell: c => <MonoCell>{c.getValue()}</MonoCell>,
      }),
      col.accessor('kind', {
        header: t('logistics.documents.col.kind'),
        meta: { mobile: 'subtitle' },
        cell: c => <TextCell>{t(`logistics.documents.kinds.${c.getValue()}`)}</TextCell>,
      }),
      ...(tripId
        ? []
        : [
            col.accessor('tripId', {
              header: t('logistics.documents.col.trip'),
              meta: { type: 'mono', width: '100px' },
              cell: c => <MonoCell>{c.getValue()}</MonoCell>,
            }),
          ]),
      col.display({
        id: 'stage',
        header: t('logistics.documents.col.stage'),
        meta: { label: t('logistics.documents.col.stage'), width: '220px' },
        cell: c => <TextCell title={stage(c.row.original)}>{stage(c.row.original)}</TextCell>,
      }),
      col.accessor('createdAt', {
        header: t('logistics.documents.col.created'),
        meta: { width: '160px' },
        cell: c => <TextCell>{formatDateTime(c.getValue())}</TextCell>,
      }),
      col.accessor('status', {
        header: t('logistics.documents.col.status'),
        meta: { type: 'status', width: '150px', mobile: 'trailing' },
        cell: c => (
          <StatusCell>
            <StatusChip machine='transportDocument' status={c.getValue()} />
          </StatusCell>
        ),
      }),
      col.display({
        id: 'actions',
        meta: { type: 'actions', width: '56px', label: t('logistics.common.rowActions') },
        enableHiding: false,
        cell: c => (
          <ActionsCell
            actions={[
              { label: t('logistics.documents.preview'), icon: Eye, onSelect: () => preview(c.row.original) },
              ...(demo ? [{ label: t('logistics.documents.download'), icon: Download, onSelect: () => download(c.row.original) }] : []),
            ]}
          />
        ),
      }),
    ],
    [t, tripId, stage, preview, download, demo]
  );

  const tripDate = trip.data?.date;

  return (
    <>
      <ListPage
        header={{
          eyebrow: tripId ? (
            <BackLink to={lp('/routes/$routeId')} params={{ routeId: tripId }}>
              {t('logistics.documents.backTrip', { trip: tripId })}
            </BackLink>
          ) : (
            <BackLink to={lp('/routes')}>{t('logistics.documents.back')}</BackLink>
          ),
          title: t('logistics.documents.title'),
          subtitle: tripId
            ? t('logistics.documents.subtitleTrip', {
                trip: tripId,
                date: tripDate ? formatDate(`${tripDate}T12:00:00`) : '…',
              })
            : t('logistics.documents.subtitleAll'),
          actions: demo ? (
            <Button
              variant='outline'
              disabled={docs.length === 0}
              onClick={() =>
                toast.info(t('logistics.documents.downloading'), {
                  description: `${tripId ?? t('logistics.documents.title')}.zip`,
                })
              }
            >
              <Download aria-hidden />
              {t('logistics.documents.downloadAll')}
            </Button>
          ) : undefined,
        }}
        table={{
          label: t('logistics.documents.label'),
          columns,
          data: docs,
          getRowId: d => d.id,
          loading: query.isLoading,
          error: query.isError ? { onRetry: () => void query.refetch() } : null,
          onRowClick: preview,
          empty: (
            <EmptyState
              size='inline'
              icon={Inbox}
              title={t('logistics.documents.empty')}
              description={t('logistics.documents.emptyBody')}
            />
          ),
        }}
      />
      {selected ? (
        <PdfViewerDialog
          open={viewer.open}
          onOpenChange={viewer.onOpenChange}
          documentNumber={selected.number}
          documentType={t(`logistics.documents.kinds.${selected.kind}`)}
          date={formatDate(selected.createdAt)}
          onDownload={demo ? () => download(selected) : undefined}
        >
          {/* TODO(api): PDF from the documents service; fixture preview until then. */}
          <div className='flex flex-col gap-1 rounded-md border border-border bg-card p-4'>
            <span className='type-mono-strong text-foreground'>{selected.number}</span>
            <span className='type-body text-foreground'>{t(`logistics.documents.kinds.${selected.kind}`)}</span>
            <span className='type-caption text-muted-foreground'>
              {t('logistics.documents.previewBody', { trip: selected.tripId, stage: stage(selected) })}
            </span>
          </div>
        </PdfViewerDialog>
      ) : null}
    </>
  );
}
