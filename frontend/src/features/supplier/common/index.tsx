/**
 * Small building blocks shared by the Sprzedaż screens of batch W1-seller (PF-02 / PF-03).
 * Candidates for promotion to `src/components/` in phase 5 (they are not Figma component sets).
 */
import { Link } from '@tanstack/react-router';
import { ArrowLeft, CircleAlert, CircleCheck, Info, TriangleAlert, type LucideIcon } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { isApiError } from '@/api/http';
import { FilterButton } from '@/components/data/FilterButton';
import { Alert, AlertAction, AlertDescription, AlertTitle } from '@/components/ui/alert';
import {
  DropdownMenu,
  DropdownMenuCheckboxItem,
  DropdownMenuContent,
  DropdownMenuRadioGroup,
  DropdownMenuRadioItem,
  DropdownMenuTrigger,
} from '@/components/ui/dropdown-menu';
import { Textarea } from '@/components/ui/textarea';
import { cn } from '@/lib/utils';

export interface KeyValueItem {
  label: React.ReactNode;
  value: React.ReactNode;
  /** Draws a divider above the row (Figma groups in "Warunki", "Marża"). */
  separated?: boolean;
  /** Total row: larger value. */
  total?: boolean;
  key?: string;
}

/** Label ↔ value rows (dl) used in summary cards: Warunki, Produkt w katalogu, Marża, totals. */
export function KeyValueList({ items, className, valueClassName }: { items: KeyValueItem[]; className?: string; valueClassName?: string }) {
  return (
    <dl className={cn('flex flex-col gap-2', className)}>
      {items.map((item, i) => (
        <div
          key={item.key ?? i}
          className={cn('flex items-baseline justify-between gap-4', item.separated && 'mt-1 border-t border-border pt-3')}
        >
          <dt className='type-body text-muted-foreground'>{item.label}</dt>
          <dd
            className={cn(
              'text-right text-foreground tabular-nums',
              item.total ? 'type-heading-3' : 'type-body-strong',
              valueClassName,
            )}
          >
            {item.value}
          </dd>
        </div>
      ))}
    </dl>
  );
}

/** Muted explanatory strip with an icon (Figma "note" rows under tables and cards). */
export function InfoNote({ icon: Icon, children, className }: { icon: LucideIcon; children: React.ReactNode; className?: string }) {
  return (
    <p className={cn('flex items-start gap-2 rounded-md bg-muted px-3 py-2.5 type-caption text-muted-foreground', className)}>
      <Icon aria-hidden className='mt-px size-4 shrink-0' />
      <span>{children}</span>
    </p>
  );
}

export type NoticeTone = 'info' | 'success' | 'warning' | 'danger' | 'neutral';

/** Figma Alert icons per tone. */
const NOTICE_ICON: Record<NoticeTone, LucideIcon> = { info: Info, success: CircleCheck, warning: TriangleAlert, danger: CircleAlert, neutral: Info };

/** Figma Alert (Inline / Banner) with the tone icon, title, text and an optional action. */
export function Notice({
  tone,
  title,
  children,
  action,
  layout = 'inline',
  icon,
  className,
}: {
  tone: NoticeTone;
  title: React.ReactNode;
  children?: React.ReactNode;
  action?: React.ReactNode;
  layout?: 'inline' | 'banner';
  icon?: LucideIcon;
  className?: string;
}) {
  const Icon = icon ?? NOTICE_ICON[tone];
  return (
    <Alert tone={tone} layout={layout} className={cn(layout === 'banner' && 'rounded-md border-x border-t', className)}>
      <Icon aria-hidden />
      <AlertTitle className='line-clamp-none'>{title}</AlertTitle>
      {children ? <AlertDescription>{children}</AlertDescription> : null}
      {action ? <AlertAction>{action}</AlertAction> : null}
    </Alert>
  );
}

export interface FacetOption {
  value: string;
  label: React.ReactNode;
}

/** FilterBar facet: FilterButton opening a checkbox menu. */
export function FacetFilter({
  label,
  options,
  selected,
  onChange,
}: {
  label: React.ReactNode;
  options: FacetOption[];
  selected: string[];
  onChange: (next: string[]) => void;
}) {
  return (
    <DropdownMenu>
      <DropdownMenuTrigger asChild>
        <FilterButton label={label} selectedCount={selected.length} />
      </DropdownMenuTrigger>
      <DropdownMenuContent align='start' className='min-w-48'>
        {options.map((option) => (
          <DropdownMenuCheckboxItem
            key={option.value}
            checked={selected.includes(option.value)}
            onSelect={(event) => event.preventDefault()}
            onCheckedChange={(checked) =>
              onChange(checked ? [...selected, option.value] : selected.filter((value) => value !== option.value))
            }
          >
            {option.label}
          </DropdownMenuCheckboxItem>
        ))}
      </DropdownMenuContent>
    </DropdownMenu>
  );
}

/** Single-choice trailing control ("Widok: Wszystkie"). */
export function ChoiceMenu({
  trigger,
  options,
  value,
  onChange,
}: {
  trigger: React.ReactElement;
  options: FacetOption[];
  value: string;
  onChange: (value: string) => void;
}) {
  return (
    <DropdownMenu>
      <DropdownMenuTrigger asChild>{trigger}</DropdownMenuTrigger>
      <DropdownMenuContent align='end' className='min-w-48'>
        <DropdownMenuRadioGroup value={value} onValueChange={onChange}>
          {options.map((option) => (
            <DropdownMenuRadioItem key={option.value} value={option.value}>
              {option.label}
            </DropdownMenuRadioItem>
          ))}
        </DropdownMenuRadioGroup>
      </DropdownMenuContent>
    </DropdownMenu>
  );
}

/** Textarea with the "61 / 500" counter in the bottom-right corner (Figma Textarea). */
export const CountedTextarea = React.forwardRef<HTMLTextAreaElement, React.ComponentProps<'textarea'> & { maxLength: number; value: string }>(
  function CountedTextarea({ maxLength, value, className, ...props }, ref) {
    const { t } = useTranslation();
    return (
      <div className='relative'>
        <Textarea ref={ref} value={value} maxLength={maxLength} className={cn('min-h-[76px] pb-6', className)} {...props} />
        <span aria-hidden className='pointer-events-none absolute right-3 bottom-2 type-caption text-muted-foreground tabular-nums'>
          {t('supplier.sales.common.counter', { count: value.length, max: maxLength })}
        </span>
      </div>
    );
  },
);

/** API error code (`BID_OFFER_NOT_ACTIVE`, …) of a failed mutation, or `generic`. */
export function apiErrorCode(error: unknown): string | null {
  if (!error) return null;
  return isApiError(error) ? error.code : 'generic';
}

/** Days until an ISO date (ceil, ≥ 0). */
export function daysUntil(iso: string | null | undefined): number {
  if (!iso) return 0;
  return Math.max(0, Math.ceil((new Date(iso).getTime() - Date.now()) / 86_400_000));
}

export const backLinkClass =
  'inline-flex w-fit items-center gap-1.5 rounded-sm type-body-strong text-primary hover:underline focus-visible:ring-[3px] focus-visible:ring-ring/50 focus-visible:outline-none';

/** Figma back link above the page title ("← Zapytania dla mnie"). For links with params use `backLinkClass` on a Link. */
export function BackLink({ children, className, ...props }: React.ComponentProps<typeof Link>) {
  return (
    <Link {...props} className={cn(backLinkClass, className as string)}>
      <ArrowLeft aria-hidden className='size-4' />
      {children as React.ReactNode}
    </Link>
  );
}
