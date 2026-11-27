import { CircleAlert, Download, Info, Printer } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { LoadingState } from '@/components/feedback/LoadingState';
import { toast } from '@/components/overlays/toast';
import { Alert, AlertDescription, AlertTitle } from '@/components/ui/alert';
import { Button } from '@/components/ui/button';
import { Dialog, DialogContent, DialogDescription, DialogFooter, DialogHeader, DialogTitle } from '@/components/ui/dialog';

export interface PdfViewerDialogProps {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  /** Mono document number: FV/2026/11/00127, WZ/…, CMR/…. */
  documentNumber: string;
  /** "Faktura VAT", "WZ", "CMR", "Etykiety". */
  documentType: React.ReactNode;
  /** Already formatted issue date. */
  date?: React.ReactNode;
  /** PDF URL (blob: or API). When omitted, `children` is shown as the rendered preview. */
  src?: string | null;
  /** L1: the PDF is being generated. */
  loading?: boolean;
  /** X1: the document could not be fetched; `correlationId` is shown for support. */
  error?: { correlationId?: string | null } | null;
  /** Rendered preview (fixtures / HTML preview of the document). */
  children?: React.ReactNode;
  /** Download handler; defaults to opening `src` as a download. */
  onDownload?: () => void;
}

/** DLG-010 Podgląd dokumentu PDF (Dialog lg 720) — shared by invoices, WZ, CMR and labels (82 §2.1). */
export function PdfViewerDialog({
  open,
  onOpenChange,
  documentNumber,
  documentType,
  date,
  src,
  loading,
  error,
  children,
  onDownload,
}: PdfViewerDialogProps) {
  const { t } = useTranslation();
  const frameRef = React.useRef<HTMLIFrameElement>(null);
  const subtitle = [documentNumber, documentType, date].filter(Boolean);

  const download = () => {
    toast.info(t('shell.toasts.downloading', { name: documentNumber }));
    if (onDownload) return onDownload();
    if (!src) return;
    const link = document.createElement('a');
    link.href = src;
    link.download = `${documentNumber.replace(/\//g, '-')}.pdf`;
    link.click();
  };

  const print = () => {
    toast.info(t('shell.toasts.printing'));
    const frame = frameRef.current?.contentWindow;
    if (frame) frame.print();
    else window.print();
  };

  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent data-slot='pdf-viewer-dialog' className='flex max-h-[calc(100dvh-2rem)] flex-col gap-4 sm:max-w-180'>
        <DialogHeader className='gap-1 pr-8'>
          <DialogTitle className='type-heading-3'>{t('shell.pdf.title')}</DialogTitle>
          <DialogDescription className='type-caption'>
            {subtitle.map((part, i) => (
              <React.Fragment key={i}>
                {i > 0 ? ' · ' : null}
                {i === 0 ? <span className='font-mono'>{part}</span> : part}
              </React.Fragment>
            ))}
          </DialogDescription>
        </DialogHeader>

        {loading ? (
          <Alert tone='info'>
            <Info aria-hidden />
            <AlertTitle>{t('shell.pdf.generatingTitle')}</AlertTitle>
            <AlertDescription>{t('shell.pdf.generatingText')}</AlertDescription>
          </Alert>
        ) : null}
        {error ? (
          <Alert tone='danger'>
            <CircleAlert aria-hidden />
            <AlertTitle>{t('shell.pdf.errorTitle')}</AlertTitle>
            <AlertDescription>{t('shell.pdf.errorText', { id: error.correlationId ?? '—' })}</AlertDescription>
          </Alert>
        ) : null}

        <div className='min-h-0 flex-1 overflow-y-auto'>
          {loading ? (
            <LoadingState preset='text' count={2} />
          ) : src ? (
            <iframe ref={frameRef} src={src} title={documentNumber} className='h-[60vh] w-full rounded-lg border border-border' />
          ) : (
            <div className='rounded-lg border border-border bg-background p-4'>{children}</div>
          )}
        </div>

        <DialogFooter className='gap-2 sm:space-x-0'>
          <Button variant='ghost' onClick={print} disabled={loading}>
            <Printer aria-hidden />
            {t('shell.pdf.print')}
          </Button>
          {/* No file behind the preview (e.g. a document type without a PDF endpoint): no dead download button. */}
          {loading || src || onDownload ? (
            <Button onClick={download} disabled={loading}>
              <Download aria-hidden />
              {t('shell.pdf.download')}
            </Button>
          ) : null}
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}
PdfViewerDialog.displayName = 'PdfViewerDialog';
