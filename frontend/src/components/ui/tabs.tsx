'use client';

import { Tabs as TabsPrimitive } from 'radix-ui';
import * as React from 'react';

import { cn } from '@/lib/utils';

/**
 * Figma `Tabs` (13:833) styles, RAL restyle. `default` and `line` are underline tabs: the active tab carries a
 * 2 px signal-yellow marker (current-selection colour) and foreground text; `line` spans the full width for
 * detail-page sections. `pill` = segmented view switch inside a card (white plate on a muted track).
 * All triggers are semibold so switching tabs never reflows the label width.
 */
type TabsVariant = 'default' | 'line' | 'pill';

const TabsVariantContext = React.createContext<TabsVariant>('default');

const Tabs = TabsPrimitive.Root;

const listVariantClass: Record<TabsVariant, string> = {
  default:
    'inline-flex h-9 max-w-full items-stretch justify-start gap-5 overflow-x-auto border-b border-border text-muted-foreground',
  line: 'flex h-auto w-full items-stretch justify-start gap-6 overflow-x-auto border-b border-border text-muted-foreground',
  pill: 'inline-flex h-auto max-w-full items-center gap-0.5 overflow-x-auto rounded-md border border-border bg-muted p-[3px] text-muted-foreground',
};

const triggerVariantClass: Record<TabsVariant, string> = {
  default:
    '-mb-px shrink-0 gap-1.5 rounded-none border-b-2 border-transparent px-0.5 hover:border-border hover:text-foreground data-[state=active]:border-signal data-[state=active]:text-foreground',
  line: '-mb-px h-10 shrink-0 gap-1.5 rounded-none border-b-2 border-transparent px-1 hover:border-border hover:text-foreground data-[state=active]:border-signal data-[state=active]:text-foreground',
  pill: 'h-8 shrink-0 gap-1.5 rounded-sm border border-transparent px-3 hover:text-foreground data-[state=active]:border-border data-[state=active]:bg-card data-[state=active]:text-foreground',
};

const TabsList = React.forwardRef<
  React.ElementRef<typeof TabsPrimitive.List>,
  React.ComponentPropsWithoutRef<typeof TabsPrimitive.List> & { variant?: TabsVariant }
>(({ className, variant = 'default', ...props }, ref) => (
  <TabsVariantContext.Provider value={variant}>
    <TabsPrimitive.List
      ref={ref}
      data-variant={variant}
      className={cn(listVariantClass[variant], className)}
      {...props}
    />
  </TabsVariantContext.Provider>
));
TabsList.displayName = TabsPrimitive.List.displayName;

const TabsTrigger = React.forwardRef<
  React.ElementRef<typeof TabsPrimitive.Trigger>,
  React.ComponentPropsWithoutRef<typeof TabsPrimitive.Trigger>
>(({ className, ...props }, ref) => {
  const variant = React.useContext(TabsVariantContext);
  return (
    <TabsPrimitive.Trigger
      ref={ref}
      className={cn(
        'group/tab inline-flex items-center justify-center whitespace-nowrap text-sm font-semibold ring-offset-background transition-[color,border-color,background-color] duration-[var(--dur-base)] ease-[var(--ease-out)] focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2 disabled:pointer-events-none disabled:opacity-50',
        triggerVariantClass[variant],
        className
      )}
      {...props}
    />
  );
});
TabsTrigger.displayName = TabsPrimitive.Trigger.displayName;

/** Counter plate inside a `TabsTrigger` (Figma Tabs/Item `count`): muted, inverted ink when the tab is active. */
function TabsCount({ className, ...props }: React.ComponentProps<'span'>) {
  return (
    <span
      data-slot='tabs-count'
      className={cn(
        'inline-flex min-w-5 justify-center rounded-sm bg-muted px-1.5 font-mono text-xs leading-4 font-medium tabular-nums text-muted-foreground transition-[background-color,color] duration-[var(--dur-base)] ease-[var(--ease-out)] group-data-[state=active]/tab:bg-foreground group-data-[state=active]/tab:text-background',
        className
      )}
      {...props}
    />
  );
}

const TabsContent = React.forwardRef<
  React.ElementRef<typeof TabsPrimitive.Content>,
  React.ComponentPropsWithoutRef<typeof TabsPrimitive.Content>
>(({ className, ...props }, ref) => (
  <TabsPrimitive.Content
    ref={ref}
    className={cn(
      'mt-2 ring-offset-background focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2',
      className
    )}
    {...props}
  />
));
TabsContent.displayName = TabsPrimitive.Content.displayName;

export { Tabs, TabsList, TabsTrigger, TabsContent, TabsCount };
export type { TabsVariant };
