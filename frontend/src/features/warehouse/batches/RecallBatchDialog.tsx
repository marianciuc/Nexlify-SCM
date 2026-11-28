import { createColumnHelper } from '@tanstack/react-table';
import { CircleCheck, Download, Megaphone, TriangleAlert, Truck, Warehouse } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useRecallBatchMutation, type Batch, type BatchMovement } from '@/api/warehouse/batches';
import { DataTable } from '@/components/data/DataTable';
import { MonoCell, NumberCell, StatusCell, TextCell } from '@/components/data/DataTableCells';
import { Field } from '@/components/forms/FormField';
import { FormDialog } from '@/components/overlays/FormDialog';
import { toast } from '@/components/overlays/toast';
import { StatusChip } from '@/components/status/StatusChip';
import { Alert, AlertDescription, AlertTitle } from '@/components/ui/alert';
import { Button } from '@/components/ui/button';
import { Textarea } from '@/components/ui/textarea';
import { downloadCsv } from '@/lib/csv';
import { formatQuantity } from '@/lib/format';

import { staticColumns } from '../shared/columns';
import { useWarehouseError } from '../shared/errors';

const col = createColumnHelper<BatchMovement>();

/** Outgoing movements of the batch = recipients on its forward trace. */
export const recallRecipients = (batch: Batch) =>
  batch.movements
    .filter(m => m.quantity < 0 && (m.documentType === 'WZ' || m.documentType === 'MM'))
    .reverse();

export interface RecallBatchDialogProps {
  batch: Batch | null;
  open: boolean;
  onOpenChange: (open: boolean) => void;
}

/** DLG-304 Wycofanie partii (84 DLG-304.01 Pobierz listę odbiorców → CSV, .02 Zamknij; „Wycofaj i powiadom”). */
export function RecallBatchDialog({ batch, open, onOpenChange }: RecallBatchDialogProps) {
  const { t } = useTranslation();
  const mutation = useRecallBatchMutation();
  const toError = useWarehouseError();
  const [reason, setReason] = React.useState('');
  const [submitted, setSubmitted] = React.useState(false);

  React.useEffect(() => {
    if (open) {
      mutation.reset();
      setReason('');
      setSubmitted(false);
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps -- reset only when the dialog opens
  }, [open]);

  if (!batch) return null;
  const recipients = recallRecipients(batch);
  const buyers = new Set(recipients.flatMap(m => (m.buyerName ? [m.buyerName] : [])));
  const transferred = recipients.filter(m => m.documentType === 'MM');
  const remaining = batch.onHand + transferred.reduce((sum, m) => sum - m.quantity, 0);
  const places = [batch.warehouseCode, ...transferred.map(m => m.targetShort)].join(' + ');

  const columns = staticColumns([
    col.accessor('orderNo', {
      header: t('warehouse.batches.recall.columns.order'),
      meta: { label: t('warehouse.batches.recall.columns.order'), width: '140px' },
      cell: info => <MonoCell>{info.getValue() ?? '—'}</MonoCell>,
    }),
    col.display({
      id: 'buyer',
      header: t('warehouse.batches.recall.columns.buyer'),
      meta: { label: t('warehouse.batches.recall.columns.buyer'), mobile: 'title' },
      cell: ({ row }) => (
        <TextCell>
          {row.original.buyerName ??
            t('warehouse.batches.recall.transferTarget', { warehouse: row.original.targetShort })}
        </TextCell>
      ),
    }),
    col.accessor('documentNo', {
      header: t('warehouse.batches.recall.columns.document'),
      meta: {
        label: t('warehouse.batches.recall.columns.document'),
        width: '172px',
        mobile: 'subtitle',
      },
      cell: info => <MonoCell>{info.getValue()}</MonoCell>,
    }),
    col.accessor('quantity', {
      header: t('warehouse.batches.recall.columns.quantity'),
      meta: {
        type: 'number',
        label: t('warehouse.batches.recall.columns.quantity'),
        width: '80px',
      },
      cell: info => <NumberCell>{formatQuantity(-info.getValue())}</NumberCell>,
    }),
    col.display({
      id: 'status',
      header: t('warehouse.batches.recall.columns.status'),
      meta: {
        type: 'status',
        label: t('warehouse.batches.recall.columns.status'),
        width: '150px',
        mobile: 'trailing',
      },
      cell: ({ row }) => (
        <StatusCell>
          {row.original.documentType === 'MM' ? (
            <StatusChip
              tone='info'
              icon={Warehouse}
              label={t('warehouse.batches.recall.inWarehouse', {
                warehouse: row.original.targetShort,
              })}
            />
          ) : row.original.delivered === false ? (
            <StatusChip
              tone='progress'
              icon={Truck}
              label={t('warehouse.batches.recall.inTransit')}
            />
          ) : (
            <StatusChip
              tone='success'
              icon={CircleCheck}
              label={t('warehouse.batches.recall.delivered')}
            />
          )}
        </StatusCell>
      ),
    }),
  ]);

  const download = () => {
    toast.info(t('warehouse.batches.downloading'));
    downloadCsv(
      `wycofanie-${batch.batchNo}.csv`,
      [
        t('warehouse.batches.recall.columns.order'),
        t('warehouse.batches.recall.columns.buyer'),
        t('warehouse.batches.recall.columns.document'),
        t('warehouse.batches.recall.columns.quantity'),
      ],
      recipients.map(m => [
        m.orderNo ?? '',
        m.buyerName ?? m.targetShort,
        m.documentNo,
        -m.quantity,
      ])
    );
  };

  // BL-50: the server recalls the batch (also a fully issued one — its buyers are still notified) and its MM
  // descendants; a recalled batch is terminal, so the dialog then only lists the recipients (CSV).
  const canRecall = batch.status !== 'RECALLED';
  const recall = () => {
    setSubmitted(true);
    if (!reason.trim()) return;
    mutation.mutate(
      { id: batch.id, reason: reason.trim() },
      {
        onSuccess: result => {
          toast.success(
            t('warehouse.batches.recall.done', { count: result.affectedBuyerCompanyIds.length })
          );
          onOpenChange(false);
        },
      }
    );
  };

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      size='lg'
      title={t('warehouse.batches.recall.title', { batch: batch.batchNo })}
      description={t('warehouse.batches.recall.description')}
      cancelLabel={t('warehouse.batches.recall.close')}
      submitLabel={
        canRecall ? (
          <>
            <Megaphone aria-hidden />
            {t('warehouse.batches.recall.submit')}
          </>
        ) : undefined
      }
      destructive
      onSubmit={canRecall ? recall : undefined}
      submitting={mutation.isPending}
      error={toError(mutation.error)}
      footerStart={
        <Button
          type='button'
          variant='outline'
          onClick={download}
          disabled={recipients.length === 0}
        >
          <Download aria-hidden />
          {t('warehouse.batches.recall.download')}
        </Button>
      }
    >
      <div className='min-w-0'>
        <DataTable
          label={t('warehouse.batches.recall.tableLabel')}
          columns={columns}
          data={recipients}
          getRowId={m => m.id}
          stickyHeader={false}
          empty={
            <p className='type-body px-4 py-6 text-center text-muted-foreground'>
              {t('warehouse.batches.recall.noRecipients')}
            </p>
          }
        />
      </div>
      {canRecall ? (
        <Field
          id='dlg304-reason'
          label={t('warehouse.batches.recall.reason')}
          required
          error={
            submitted && !reason.trim() ? t('warehouse.batches.recall.reasonRequired') : undefined
          }
        >
          <Textarea
            value={reason}
            onChange={e => setReason(e.target.value.slice(0, 200))}
            rows={2}
            placeholder={t('warehouse.batches.recall.reasonPlaceholder')}
          />
        </Field>
      ) : null}
      <Alert tone='warning'>
        <TriangleAlert aria-hidden />
        <AlertTitle>{t('warehouse.batches.recall.notice', { count: buyers.size })}</AlertTitle>
        <AlertDescription>
          {t('warehouse.batches.recall.remaining', { qty: formatQuantity(remaining), places })}
        </AlertDescription>
      </Alert>
    </FormDialog>
  );
}
