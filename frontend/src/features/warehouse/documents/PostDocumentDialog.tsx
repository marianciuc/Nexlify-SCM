import { useTranslation } from 'react-i18next';

import type { StockDocFormType } from '@/api/warehouse/documents';
import { ConfirmDialog } from '@/components/overlays/ConfirmDialog';

import type { DocumentErrorText } from './doc-meta';

export interface PostDocumentDialogProps {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  docType: StockDocFormType;
  /** Number the document will get (`null` when the API assigns it). */
  number: string | null;
  /** Batches whose stock changes. */
  batchCount: number;
  /** Rejects to keep the dialog open (X1: 409 DOCUMENT_ALREADY_POSTED). */
  onConfirm: () => Promise<unknown>;
  error: DocumentErrorText | null;
}

/** DLG-307 Zatwierdź dokument (84 DLG-307.01 Zatwierdź → SCR-310, .02 Wróć do edycji). */
export function PostDocumentDialog({
  open,
  onOpenChange,
  docType,
  number,
  batchCount,
  onConfirm,
  error,
}: PostDocumentDialogProps) {
  const { t } = useTranslation();
  const effect =
    docType === 'PZK'
      ? t('warehouse.stockDocs.post.effect.PZK')
      : t(`warehouse.stockDocs.post.effect.${docType === 'PZ' || docType === 'PW' ? 'receipt' : 'issue'}`, {
          count: batchCount,
        });
  return (
    <ConfirmDialog
      open={open}
      onOpenChange={onOpenChange}
      title={t('warehouse.stockDocs.post.title', { type: docType })}
      description={
        <>
          {number
            ? t('warehouse.stockDocs.post.numbered', { number })
            : t('warehouse.stockDocs.post.unnumbered')}{' '}
          {effect}
        </>
      }
      confirmLabel={t('warehouse.stockDocs.post.confirm')}
      cancelLabel={t('warehouse.stockDocs.post.back')}
      onConfirm={onConfirm}
    >
      {error ? (
        <p role='alert' data-error-code={error.code} className='type-body text-destructive'>
          <span className='font-medium'>{error.title}.</span> {error.description}
        </p>
      ) : null}
    </ConfirmDialog>
  );
}
