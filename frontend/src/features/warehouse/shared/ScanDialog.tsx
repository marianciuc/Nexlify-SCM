import * as React from 'react';

import { ScannerView, type ScannerViewProps } from '@/components/domain/driver/ScannerView';
import { DIALOG_SIZE_CLASS } from '@/components/overlays/FormDialog';
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog';
import { cn } from '@/lib/utils';

export interface ScanDialogProps
  extends Pick<ScannerViewProps, 'validate' | 'isValidFormat' | 'hint'> {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  title: React.ReactNode;
  description?: React.ReactNode;
  onDetected: (code: string) => void;
  /** Below the viewfinder (e.g. lines still to pick with a manual confirm). */
  children?: React.ReactNode;
}

/** DLG-207 Skaner kodów on desktop warehouse screens: ScannerView (camera + manual entry) in a Dialog md. */
export function ScanDialog({
  open,
  onOpenChange,
  title,
  description,
  onDetected,
  children,
  ...scanner
}: ScanDialogProps) {
  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent
        className={cn(
          'flex max-h-[calc(100dvh-2rem)] flex-col gap-4 overflow-y-auto',
          DIALOG_SIZE_CLASS.md
        )}
      >
        <DialogHeader className='gap-1.5 pr-8'>
          <DialogTitle className='type-heading-3'>{title}</DialogTitle>
          {description ? (
            <DialogDescription className='type-body'>{description}</DialogDescription>
          ) : null}
        </DialogHeader>
        {open ? <ScannerView onDetected={onDetected} {...scanner} /> : null}
        {children}
      </DialogContent>
    </Dialog>
  );
}
