import { CircleAlert, CircleCheck, Info, TriangleAlert, type LucideIcon } from 'lucide-react';
import * as React from 'react';

import { Alert, AlertAction, AlertDescription, AlertTitle } from '@/components/ui/alert';
import { cn } from '@/lib/utils';

export type NoticeTone = 'neutral' | 'info' | 'success' | 'warning' | 'danger';

const TONE_ICON: Record<NoticeTone, LucideIcon> = {
  neutral: Info,
  info: Info,
  success: CircleCheck,
  warning: TriangleAlert,
  danger: CircleAlert,
};

export interface NoticeProps {
  tone: NoticeTone;
  title: React.ReactNode;
  description?: React.ReactNode;
  action?: React.ReactNode;
  className?: string;
}

/** Figma Alert Layout=Inline used for the screen state banners (RISK_REVIEW, PAYMENT_FAILED, FALLBACK …). */
export function Notice({ tone, title, description, action, className }: NoticeProps) {
  const Icon = TONE_ICON[tone];
  return (
    <Alert tone={tone} layout='inline' className={cn('items-center', className)}>
      <Icon aria-hidden />
      <AlertTitle className='line-clamp-none'>{title}</AlertTitle>
      {description ? <AlertDescription>{description}</AlertDescription> : null}
      {action ? <AlertAction className='self-center'>{action}</AlertAction> : null}
    </Alert>
  );
}

/** Muted hint box with an icon (cart / checkout summary notes, DLG-102 footer). */
export function HintBox({ icon: Icon = Info, children, className }: { icon?: LucideIcon; children: React.ReactNode; className?: string }) {
  return (
    <p className={cn('type-caption flex items-start gap-2 rounded-md bg-muted px-3 py-2.5 text-muted-foreground', className)}>
      <Icon aria-hidden className='mt-px size-4 shrink-0' />
      <span>{children}</span>
    </p>
  );
}
