'use client';

import * as TabsPrimitive from '@radix-ui/react-tabs';
import * as React from 'react';

import { cn } from '@/lib/utils';

/**
 * Figma `Tabs` (13:833) styles. `default` keeps the original shadcn segmented look;
 * `line` = detail-page sections (underline primary), `pill` = view switch inside a card.
 */
type TabsVariant = 'default' | 'line' | 'pill';

const TabsVariantContext = React.createContext<TabsVariant>('default');

const Tabs = TabsPrimitive.Root;

const listVariantClass: Record<TabsVariant, string> = {
  default: 'inline-flex h-9 items-center justify-center rounded-lg bg-muted p-1 text-muted-foreground',
  line: 'flex h-auto w-full items-center justify-start gap-6 overflow-x-auto border-b border-border text-muted-foreground',
  pill: 'inline-flex h-auto max-w-full items-center gap-0.5 overflow-x-auto rounded-lg bg-muted p-[3px] text-muted-foreground',
};

const triggerVariantClass: Record<TabsVariant, string> = {
  default:
    'rounded-md px-3 py-1 data-[state=active]:bg-background data-[state=active]:text-foreground data-[state=active]:shadow-xs',
  line: '-mb-px h-10 shrink-0 gap-1.5 rounded-none border-b-2 border-transparent px-1 hover:text-foreground data-[state=active]:border-primary data-[state=active]:text-foreground',
  pill: 'h-8 shrink-0 gap-1.5 rounded-md px-3 hover:text-foreground data-[state=active]:bg-background data-[state=active]:text-foreground data-[state=active]:shadow-xs',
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
        'group/tab inline-flex items-center justify-center whitespace-nowrap text-sm font-medium ring-offset-background transition-all focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2 disabled:pointer-events-none disabled:opacity-50',
        triggerVariantClass[variant],
        className
      )}
      {...props}
    />
  );
});
TabsTrigger.displayName = TabsPrimitive.Trigger.displayName;

/** Counter badge inside a `TabsTrigger` (Figma Tabs/Item `count`): muted, primary when the tab is active. */
function TabsCount({ className, ...props }: React.ComponentProps<'span'>) {
  return (
    <span
      data-slot='tabs-count'
      className={cn(
        'inline-flex min-w-5 justify-center rounded-full bg-muted px-1.5 text-xs leading-4 font-medium tabular-nums text-muted-foreground group-data-[state=active]/tab:bg-primary group-data-[state=active]/tab:text-primary-foreground',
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
