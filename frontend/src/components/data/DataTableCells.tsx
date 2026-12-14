/**
 * Cell helpers for DataTable columns (Figma Table/Cell 13:925 `Type`): Text, Mono, Number, Status, Actions,
 * Checkbox. Use them in `cell: ({getValue}) => <MonoCell>{getValue()}</MonoCell>` and set `meta.type` on the
 * column so header alignment matches.
 */
import { Ellipsis, type LucideIcon } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { Button } from '@/components/ui/button';
import { Checkbox } from '@/components/ui/checkbox';
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuSeparator,
  DropdownMenuTrigger,
} from '@/components/ui/dropdown-menu';
import { EMPTY_VALUE } from '@/lib/format';
import { cn } from '@/lib/utils';

type CellProps = { children?: React.ReactNode; className?: string };

const isBlank = (v: React.ReactNode) => v === null || v === undefined || v === '';

/** Text — truncated with the full value in a native tooltip (`title`). */
export function TextCell({ children, className, title }: CellProps & { title?: string }) {
  return (
    <span
      className={cn('block truncate', className)}
      title={title ?? (typeof children === 'string' ? children : undefined)}
    >
      {isBlank(children) ? EMPTY_VALUE : children}
    </span>
  );
}
TextCell.displayName = 'TextCell';

/** Mono — document numbers, NIP, SSCC, GTIN (JetBrains Mono 13/20, slashed zero). */
export function MonoCell({ children, className }: CellProps) {
  return (
    <span className={cn('type-mono block truncate', className)}>{isBlank(children) ? EMPTY_VALUE : children}</span>
  );
}
MonoCell.displayName = 'MonoCell';

/** Number — already formatted via `lib/format` (money, quantity); right-aligned tabular figures. */
export function NumberCell({ children, className }: CellProps) {
  return (
    <span className={cn('type-mono block text-right whitespace-nowrap', className)}>
      {isBlank(children) ? EMPTY_VALUE : children}
    </span>
  );
}
NumberCell.displayName = 'NumberCell';

/** Status — slot for a StatusChip size="sm" (owned by components/status). */
export function StatusCell({ children, className }: CellProps) {
  return <span className={cn('inline-flex items-center', className)}>{children}</span>;
}
StatusCell.displayName = 'StatusCell';

export interface RowAction {
  label: string;
  onSelect: () => void;
  icon?: LucideIcon;
  destructive?: boolean;
  disabled?: boolean;
  /** Draw a separator above this item. */
  separated?: boolean;
}

/** Actions — ⋯ menu (IconButton 32 px, aria-label "Akcje wiersza"). Clicks never trigger the row click. */
export function ActionsCell({ actions, label, className }: { actions: RowAction[]; label?: string; className?: string }) {
  const { t } = useTranslation();
  return (
    <div className={cn('flex justify-end', className)} data-row-interactive=''>
      <DropdownMenu>
        <DropdownMenuTrigger asChild>
          <Button
            type='button'
            variant='ghost'
            size='icon-sm'
            aria-label={label ?? t('components.dataTable.rowActions')}
            onClick={(e) => e.stopPropagation()}
          >
            <Ellipsis aria-hidden className='size-4' />
          </Button>
        </DropdownMenuTrigger>
        <DropdownMenuContent align='end' onClick={(e) => e.stopPropagation()}>
          {actions.map((action, i) => {
            const Icon = action.icon;
            return (
              <React.Fragment key={action.label}>
                {action.separated && i > 0 && <DropdownMenuSeparator />}
                <DropdownMenuItem
                  disabled={action.disabled}
                  onSelect={action.onSelect}
                  className={cn(action.destructive && 'text-destructive focus:text-destructive')}
                >
                  {Icon && <Icon aria-hidden />}
                  {action.label}
                </DropdownMenuItem>
              </React.Fragment>
            );
          })}
        </DropdownMenuContent>
      </DropdownMenu>
    </div>
  );
}
ActionsCell.displayName = 'ActionsCell';

/** Checkbox — row/all selection (indeterminate for "select all" when some rows are selected). */
export function CheckboxCell({
  checked,
  onCheckedChange,
  label,
  disabled,
}: {
  checked: boolean | 'indeterminate';
  onCheckedChange: (checked: boolean) => void;
  label: string;
  disabled?: boolean;
}) {
  return (
    <span className='flex items-center' data-row-interactive=''>
      <Checkbox
        checked={checked}
        disabled={disabled}
        onCheckedChange={(v) => onCheckedChange(v === true)}
        onClick={(e) => e.stopPropagation()}
        aria-label={label}
        className='rounded-sm'
      />
    </span>
  );
}
CheckboxCell.displayName = 'CheckboxCell';
