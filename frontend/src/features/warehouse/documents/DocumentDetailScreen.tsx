import { Link, useNavigate } from '@tanstack/react-router';
import { createColumnHelper } from '@tanstack/react-table';
import {
  Boxes,
  CircleDot,
  ClipboardList,
  Download,
  File,
  Info,
  PackageMinus,
  PackagePlus,
  Pencil,
  Percent,
  Tag,
  TriangleAlert,
  Undo2,
  Upload,
  type LucideIcon,
} from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import type { StockDocumentType } from '@/api/warehouse/batches';
import {
  allocationRows,
  useCancelStockDocumentMutation,
  useStockDocumentQuery,
  type RelatedDocument,
  type StockDocLine,
  type StockDocumentDetail,
} from '@/api/warehouse/documents';
import { useStockDocumentPdf } from '@/api/warehouse/ledger';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { DataTable } from '@/components/data/DataTable';
import { MonoCell, NumberCell, TextCell } from '@/components/data/DataTableCells';
import { CostAllocationTable } from '@/components/domain/warehouse/CostAllocationTable';
import { KeyValueList } from '@/components/layout/KeyValueList';
import { Section } from '@/components/layout/Section';
import { Money } from '@/components/money/Money';
import { BackLink } from '@/components/navigation/BackLink';
import { ConfirmDialog } from '@/components/overlays/ConfirmDialog';
import { toast } from '@/components/overlays/toast';
import { useUrlDialog } from '@/components/overlays/useUrlDialog';
import { PdfViewerDialog } from '@/components/shell/PdfViewerDialog';
import { StatusChip } from '@/components/status/StatusChip';
import { Alert, AlertDescription, AlertTitle } from '@/components/ui/alert';
import { Button } from '@/components/ui/button';
import { buttonVariants } from '@/components/ui/button-variants';
import { useCan } from '@/lib/access';
import {
  formatDate,
  formatDateTime,
  formatMoney,
  formatNumber,
  formatQuantity,
} from '@/lib/format';
import { DetailPage } from '@/patterns/DetailPage';

import { OrderLinkText, orderLinkOf } from '../../trade/DocumentCounterpartyField';
import { PrintLabelsDialog } from '../labels/PrintLabelsDialog';
import { staticColumns } from '../shared/columns';
import { DocumentListItem } from '../shared/DocumentListItem';
import { useUserLabel } from '../shared/user-label';
import { useWarehouseOptions } from '../shared/warehouse-options';

import { documentTarget, DOCUMENTS_PATH } from './doc-meta';

const col = createColumnHelper<StockDocLine>();

const TYPE_ICON: Record<StockDocumentType, LucideIcon> = {
  PZ: Download,
  PZK: Percent,
  WZ: Upload,
  MM: CircleDot,
  RW: PackageMinus,
  PW: PackagePlus,
  INW: ClipboardList,
};

const DATE_KIND: Record<StockDocumentType, 'receipt' | 'issue' | 'plain'> = {
  PZ: 'receipt',
  PW: 'receipt',
  WZ: 'issue',
  MM: 'issue',
  RW: 'issue',
  PZK: 'plain',
  INW: 'plain',
};

/** SCR-310 Dokument — szczegóły (84 SCR-310.01–.04; DLG-010 PDF preview, DLG-011 storno). */
export function DocumentDetailScreen({ docId }: { docId: string }) {
  const { t } = useTranslation();
  const query = useStockDocumentQuery(docId);

  const back = (
    <BackLink to={DOCUMENTS_PATH} variant='link'>{t('warehouse.stockDocs.back')}</BackLink>
  );

  if (!query.data) {
    return (
      <DetailPage
        header={{ eyebrow: back, title: docId, monoTitle: true }}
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
  return <DocumentDetail doc={query.data} back={back} />;
}

function DocumentDetail({ doc, back }: { doc: StockDocumentDetail; back: React.ReactNode }) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const cancel = useCancelStockDocumentMutation();
  const canSeeCost = useCan('stock.viewCost');
  const canStorno = useCan('warehouseDocs.approve');
  const canPrintLabels = useCan('labels.print');
  const userLabel = useUserLabel();
  const { nameOf } = useWarehouseOptions();
  const labelsDialog = useUrlDialog('DLG-324');
  const pdfDialog = useUrlDialog('DLG-010');
  const stornoDialog = useUrlDialog('DLG-011');
  // Live mode: the rendered PDF of `GET /inventory/documents/{id}/pdf` (note 34 §4); fixtures keep the HTML preview.
  const pdf = useStockDocumentPdf(pdfDialog.open ? doc.id : null);
  const number = doc.number ?? t('warehouse.stockDocs.list.draftNumber', { type: doc.type });
  const orderLink = orderLinkOf(doc);
  const batches = [...new Set(doc.lines.map(l => l.batchNo))];
  const costs = canSeeCost ? doc.costs.filter(c => Number(c.amount) > 0) : [];

  const subtitle = [
    doc.counterparty,
    doc.status === 'DRAFT'
      ? t('warehouse.stockDocs.detail.createdBy', { user: userLabel(doc.createdBy) })
      : doc.postedAt
        ? t('warehouse.stockDocs.detail.postedBy', { user: userLabel(doc.postedBy ?? doc.createdBy), at: formatDateTime(doc.postedAt) })
        : null,
  ]
    .filter(Boolean)
    .join(' · ');

  const columns: DataTableColumn<StockDocLine>[] = staticColumns([
    col.accessor('productName', {
      header: t('warehouse.stockDocs.lines.product'),
      meta: { label: t('warehouse.stockDocs.lines.product'), mobile: 'title' },
      cell: ({ row }) => {
        const line = row.original;
        const linked = line.linkedLineId ? doc.lines.find(l => l.id === line.linkedLineId) : undefined;
        return (
          <span className='flex min-w-0 flex-col'>
            <TextCell title={line.productName}>{line.productName}</TextCell>
            {line.reason === 'STOCKTAKE_MIXUP' ? (
              <span className='type-caption text-muted-foreground' data-testid='mixup-line'>
                {linked
                  ? t('warehouse.stockDocs.lines.mixupLinked', { product: linked.productName })
                  : t('warehouse.stockDocs.lines.mixup')}
              </span>
            ) : null}
          </span>
        );
      },
    }),
    col.accessor('batchNo', {
      header: t('warehouse.stockDocs.lines.batch'),
      meta: { type: 'mono', label: t('warehouse.stockDocs.lines.batch'), width: '120px', mobile: 'subtitle' },
      cell: info => (
        <MonoCell>
          <Link
            to='/supplier/inventory/batches/$batchId'
            params={{ batchId: info.getValue() }}
            className='hover:text-primary hover:underline'
          >
            {info.getValue()}
          </Link>
        </MonoCell>
      ),
    }),
    col.accessor('quantity', {
      header: t('warehouse.stockDocs.lines.quantity'),
      meta: { type: 'number', label: t('warehouse.stockDocs.lines.quantity'), width: '110px' },
      cell: info => <NumberCell>{formatQuantity(info.getValue(), info.row.original.unit)}</NumberCell>,
    }),
    ...(canSeeCost ? [col.accessor('unitCost', {
      header: t('warehouse.stockDocs.lines.unitCost'),
      meta: { type: 'number', label: t('warehouse.stockDocs.lines.unitCost'), width: '110px' },
      cell: info => <Money amount={info.getValue()} showBasis={false} size='inherit' />,
    }),
    col.accessor('value', {
      header: t('warehouse.stockDocs.lines.value'),
      meta: { type: 'number', label: t('warehouse.stockDocs.lines.value'), width: '140px', mobile: 'trailing' },
      cell: info => <Money amount={info.getValue()} showBasis={false} size='inherit' emphasize />,
    })] : []),
  ]);

  const relatedCaption = (rel: RelatedDocument) =>
    t(`warehouse.stockDocs.detail.relatedKinds.${rel.kind}`, {
      status: t(`warehouse.stockDocs.status.${rel.status}`).toLowerCase(),
      batch: rel.batchNo ?? '',
      qty: rel.quantity !== undefined ? formatNumber(rel.quantity) : '',
    });

  return (
    <>
      <DetailPage
        header={{
          eyebrow: back,
          title: number,
          monoTitle: true,
          status: <StatusChip machine='warehouseDocument' status={doc.status} size='md' />,
          subtitle,
          actions: (
            <>
              {doc.status === 'POSTED' && canStorno ? (
                <Button variant='outline' onClick={stornoDialog.openDialog}>
                  <Undo2 aria-hidden />
                  {t('warehouse.stockDocs.detail.storno')}
                </Button>
              ) : null}
              {doc.status === 'DRAFT' ? (
                <Button variant='outline' onClick={() => void navigate(documentTarget(doc))}>
                  <Pencil aria-hidden />
                  {t('warehouse.stockDocs.list.actions.continue')}
                </Button>
              ) : null}
              {doc.type === 'PZ' && doc.status === 'POSTED' && canPrintLabels ? (
                <Button variant='outline' onClick={labelsDialog.openDialog}>
                  <Tag aria-hidden />
                  {t('warehouse.labels.print')}
                </Button>
              ) : null}
              <Button onClick={pdfDialog.openDialog}>
                <File aria-hidden />
                {t('warehouse.stockDocs.detail.pdf')}
              </Button>
            </>
          ),
        }}
        above={
          doc.status === 'CANCELLED' ? (
            <Alert tone='warning' layout='banner'>
              <TriangleAlert aria-hidden />
              <AlertTitle>{t('warehouse.stockDocs.detail.cancelled.title')}</AlertTitle>
              <AlertDescription>{t('warehouse.stockDocs.detail.cancelled.description')}</AlertDescription>
            </Alert>
          ) : doc.autoCreated ? (
            <Alert tone='info' layout='banner'>
              <Info aria-hidden />
              <AlertTitle>{t('warehouse.stockDocs.detail.autoWz.title')}</AlertTitle>
              <AlertDescription>
                {t('warehouse.stockDocs.detail.autoWz.description', { trip: doc.autoCreated.tripNo })}
              </AlertDescription>
            </Alert>
          ) : undefined
        }
        aside={
          <>
            <Section title={t('warehouse.stockDocs.detail.data')}>
              <KeyValueList
                items={[
                  {
                    label: t('warehouse.stockDocs.detail.warehouse'),
                    value: `${doc.warehouseCode} · ${nameOf(doc.warehouseCode)}`,
                  },
                  ...(doc.targetWarehouseCode
                    ? [
                        {
                          label: t('warehouse.stockDocs.detail.target'),
                          value: `${doc.targetWarehouseCode} · ${nameOf(doc.targetWarehouseCode)}`,
                        },
                      ]
                    : []),
                  { label: t(`warehouse.stockDocs.detail.date.${DATE_KIND[doc.type]}`), value: formatDate(doc.date) },
                  ...(canSeeCost ? [{ label: t('warehouse.stockDocs.detail.value'), value: formatMoney(doc.value) }] : []),
                  { label: t('warehouse.stockDocs.detail.createdByLabel'), value: userLabel(doc.createdBy) },
                  ...(orderLink ? [{ label: t('trade.docs.order'), value: <OrderLinkText link={orderLink} /> }] : []),
                ]}
              />
            </Section>
            <Section title={t('warehouse.stockDocs.detail.related')}>
              {doc.related.length > 0 ? (
                <ul>
                  {doc.related.map(rel => (
                    <DocumentListItem
                      key={rel.id}
                      mono
                      icon={TYPE_ICON[rel.type]}
                      title={rel.number}
                      caption={relatedCaption(rel)}
                      chip={<StatusChip machine='warehouseDocument' status={rel.status} />}
                      onOpen={() => void navigate(documentTarget(rel))}
                    />
                  ))}
                </ul>
              ) : (
                <p className='type-body text-muted-foreground'>{t('warehouse.stockDocs.detail.noRelated')}</p>
              )}
            </Section>
            <Section title={t('warehouse.stockDocs.detail.batches')}>
              <div className='flex flex-wrap gap-2'>
                {batches.map(batchNo => (
                  <Link
                    key={batchNo}
                    to='/supplier/inventory/batches/$batchId'
                    params={{ batchId: batchNo }}
                    className={buttonVariants({ variant: 'outline', className: 'font-mono' })}
                  >
                    <Boxes aria-hidden />
                    {batchNo}
                  </Link>
                ))}
              </div>
            </Section>
          </>
        }
      >
        <Section title={t('warehouse.stockDocs.lines.title')}>
          <DataTable
            label={t('warehouse.stockDocs.lines.title')}
            columns={columns}
            data={doc.lines}
            getRowId={l => l.id}
            stickyHeader={false}
          />
        </Section>
        {doc.type === 'PZK' && doc.correction ? (
          <Section title={t('warehouse.stockDocs.detail.correction')}>
            <KeyValueList
              items={[
                { label: t('warehouse.stockDocs.pzk.document'), value: doc.refDocNo ?? '', mono: true },
                { label: t('warehouse.stockDocs.pzk.kind'), value: t(`warehouse.stockDocs.pzk.kinds.${doc.correction.costKind}`) },
                { label: t('warehouse.stockDocs.pzk.amount'), value: formatMoney(doc.correction.amount) },
                { label: t('warehouse.stockDocs.pzk.key'), value: t(`warehouse.stockDocs.costs.keys.${doc.correction.key}`) },
              ]}
            />
          </Section>
        ) : null}
        {costs.length > 0 ? (
          <Section title={t('warehouse.stockDocs.costs.title')} contentClassName='flex flex-col gap-4'>
            {costs.map(cost => (
              <CostAllocationTable
                key={cost.id}
                rows={allocationRows(doc.lines, cost.amount, cost.key)}
                totalCost={cost.amount}
                costLabel={t(`warehouse.stockDocs.cost.kinds.${cost.kind}`).toLowerCase()}
                allocationKey={cost.key}
              />
            ))}
          </Section>
        ) : null}
      </DetailPage>
      <PrintLabelsDialog
        open={labelsDialog.open && doc.type === 'PZ' && doc.status === 'POSTED' && canPrintLabels}
        onOpenChange={labelsDialog.onOpenChange}
        subject={{ kind: 'document', documentId: doc.id, number }}
      />
      <PdfViewerDialog
        open={pdfDialog.open}
        onOpenChange={pdfDialog.onOpenChange}
        documentNumber={number}
        documentType={t(`warehouse.stockDocs.types.${doc.type}`)}
        date={formatDate(doc.date)}
        src={pdf.src}
        loading={pdf.loading}
        error={pdf.error}
      >
        <KeyValueList
          items={doc.lines.map(l => ({
            id: l.id,
            label: `${l.batchNo} · ${l.productName}`,
            value: `${formatQuantity(l.quantity, l.unit)} · ${formatMoney(l.value)}`,
          }))}
        />
      </PdfViewerDialog>
      <ConfirmDialog
        type='destructive'
        open={stornoDialog.open}
        onOpenChange={stornoDialog.onOpenChange}
        title={t('warehouse.stockDocs.storno.title', { number })}
        description={t('warehouse.stockDocs.storno.description')}
        confirmLabel={t('warehouse.stockDocs.storno.confirm')}
        cancelLabel={t('warehouse.stockDocs.storno.cancel')}
        onConfirm={async () => {
          await cancel.mutateAsync({ id: doc.id });
          toast.success(t('warehouse.stockDocs.storno.done', { number }));
        }}
      />
    </>
  );
}
