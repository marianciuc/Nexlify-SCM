import * as React from 'react';

import {
  Drawer,
  DrawerContent,
  DrawerDescription,
  DrawerFooter,
  DrawerHeader,
  DrawerTitle,
} from '@/components/ui/drawer';
import { cn } from '@/lib/utils';

export interface MobileDrawerProps {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  title: React.ReactNode;
  description?: React.ReactNode;
  /** Full-width actions; on the driver app use `size="lg"` buttons (48 px). */
  footer?: React.ReactNode;
  children?: React.ReactNode;
  className?: string;
}

/** Figma `Drawer` (16:1459): bottom sheet (vaul) for driver dialogs (spec C-3: driver DLG = bottom Drawer). */
export function MobileDrawer({ open, onOpenChange, title, description, footer, children, className }: MobileDrawerProps) {
  return (
    <Drawer open={open} onOpenChange={onOpenChange} direction='bottom'>
      <DrawerContent data-slot='mobile-drawer' className={cn('mx-auto max-w-lg rounded-t-xl', className)}>
        <DrawerHeader className='gap-1 px-5 pt-4 text-left group-data-[vaul-drawer-direction=bottom]/drawer-content:text-left'>
          <DrawerTitle className='type-heading-2'>{title}</DrawerTitle>
          {description ? <DrawerDescription className='type-body-lg'>{description}</DrawerDescription> : null}
        </DrawerHeader>
        {children ? <div className='min-h-0 flex-1 overflow-y-auto px-5 pb-2'>{children}</div> : null}
        {footer ? <DrawerFooter className='px-5 pt-4 pb-6'>{footer}</DrawerFooter> : null}
      </DrawerContent>
    </Drawer>
  );
}

MobileDrawer.displayName = 'MobileDrawer';
