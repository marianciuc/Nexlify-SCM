import * as React from 'react';

import {
  Sheet,
  SheetContent,
  SheetDescription,
  SheetFooter,
  SheetHeader,
  SheetTitle,
} from '@/components/ui/sheet';
import { cn } from '@/lib/utils';

/** Figma `Sheet` (16:1338) Side=Right widths used for DRW-* panels. */
/** 880 = wide panel with a load plan (DRW-401 Rejs — szczegóły). */
export type DetailSheetWidth = 400 | 480 | 560 | 720 | 880;

const WIDTH_CLASS: Record<DetailSheetWidth, string> = {
  400: 'sm:max-w-100',
  480: 'sm:max-w-120',
  560: 'sm:max-w-140',
  720: 'sm:max-w-180',
  880: 'sm:max-w-220',
};

export interface DetailSheetProps {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  title: React.ReactNode;
  /** Subtitle line, e.g. `DST/2026/11/0087 · Warszawa → Łódź`. */
  description?: React.ReactNode;
  /** Status next to the title (usually `<StatusChip size="md" … />`). */
  status?: React.ReactNode;
  /** Default 560 (spec C-3: DRW = right Sheet 560). */
  width?: DetailSheetWidth;
  /** Sticky footer actions, right-aligned ("Zamknij / Edytuj"). */
  footer?: React.ReactNode;
  children: React.ReactNode;
  className?: string;
}

/** Right-side detail panel: header (title + status), scrolling body, sticky footer. */
export function DetailSheet({
  open,
  onOpenChange,
  title,
  description,
  status,
  width = 560,
  footer,
  children,
  className,
}: DetailSheetProps) {
  return (
    <Sheet open={open} onOpenChange={onOpenChange}>
      <SheetContent
        side='right'
        data-slot='detail-sheet'
        data-width={width}
        className={cn('w-full gap-0 p-0', WIDTH_CLASS[width], className)}
      >
        <SheetHeader className='gap-1 border-b px-6 pt-6 pb-4 pr-12'>
          <div className='flex flex-wrap items-center gap-2'>
            <SheetTitle className='type-heading-3'>{title}</SheetTitle>
            {status}
          </div>
          {description ? <SheetDescription className='type-caption'>{description}</SheetDescription> : null}
        </SheetHeader>
        <div data-slot='detail-sheet-body' className='min-h-0 flex-1 overflow-y-auto px-6 py-4'>
          {children}
        </div>
        {footer ? (
          <SheetFooter className='mt-0 flex-row justify-end gap-2 border-t bg-background px-6 py-4'>{footer}</SheetFooter>
        ) : null}
      </SheetContent>
    </Sheet>
  );
}

DetailSheet.displayName = 'DetailSheet';
