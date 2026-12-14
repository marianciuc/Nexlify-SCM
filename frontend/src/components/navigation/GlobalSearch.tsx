import { useNavigate } from '@tanstack/react-router';
import { Bell, Search, Settings, UserRound } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useCouriersEnabled, useMarketEnabled, useTransportEnabled } from '@/api/company';
import {
  CommandDialog,
  CommandEmpty,
  CommandGroup,
  CommandInput,
  CommandItem,
  CommandList,
} from '@/components/ui/command';
import { WORKSPACES, accessibleWorkspaces, useAccessSubject } from '@/lib/access';
import { cn } from '@/lib/utils';
import { WORKSPACE_MENUS, filterMenu, MenuItemType, type Item } from '@/workspaces';

function flatten(items: Item[]): Item[] {
  return items.flatMap((item) => (item.type === MenuItemType.GROUP ? flatten(item.children ?? []) : [item]));
}

/**
 * Topbar search trigger + ⌘K / Ctrl+K command palette (Figma Topbar "Szukaj zamówień, firm, SKU…").
 * TODO(api): entity search (orders, companies, SKU) — for now the palette jumps to screens of the
 * workspaces the user can open.
 */
export function GlobalSearch({ className }: { className?: string }) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const subject = useAccessSubject();
  const marketEnabled = useMarketEnabled();
  const transportEnabled = useTransportEnabled();
  const couriersEnabled = useCouriersEnabled();
  const [open, setOpen] = React.useState(false);

  React.useEffect(() => {
    const onKey = (event: KeyboardEvent) => {
      if (event.key.toLowerCase() === 'k' && (event.metaKey || event.ctrlKey)) {
        event.preventDefault();
        setOpen((value) => !value);
      }
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, []);

  const go = (to: string, search?: Record<string, string>) => {
    setOpen(false);
    void navigate({ to, search: search as never });
  };

  return (
    <>
      <button
        type='button'
        onClick={() => setOpen(true)}
        aria-label={t('shell.search.open')}
        className={cn(
          'flex h-9 items-center gap-2 rounded-md border border-border bg-background px-2.5 text-muted-foreground outline-none',
          'transition-colors duration-(--dur-fast) ease-(--ease-out) hover:border-input hover:text-foreground',
          'focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2',
          'size-9 justify-center lg:w-80 lg:justify-start xl:w-95',
          className
        )}
      >
        <Search aria-hidden className='size-4 shrink-0' />
        <span className='type-body hidden flex-1 truncate text-left lg:inline'>{t('shell.search.placeholder')}</span>
        <kbd className='hidden rounded-sm border border-border bg-card px-1.5 py-0.5 font-mono text-[0.625rem] leading-none font-medium text-muted-foreground lg:inline'>⌘K</kbd>
      </button>
      <CommandDialog open={open} onOpenChange={setOpen} title={t('shell.search.title')} description={t('shell.search.placeholder')}>
        <CommandInput placeholder={t('shell.search.placeholder')} />
        <CommandList>
          <CommandEmpty>{t('shell.search.empty')}</CommandEmpty>
          {accessibleWorkspaces(subject).map((ws) => {
            const items = flatten(filterMenu(WORKSPACE_MENUS[ws], subject, { marketEnabled, transportEnabled, couriersEnabled }));
            if (!items.length) return null;
            const wsTitle = t(`${WORKSPACES[ws].i18nKey}.title`);
            return (
              <CommandGroup key={ws} heading={wsTitle}>
                {items.map((item) => (
                  <CommandItem
                    key={`${ws}-${item.url}-${JSON.stringify(item.search ?? {})}`}
                    value={`${wsTitle} ${t(item.title)}`}
                    onSelect={() => go(item.url, item.search)}
                  >
                    {item.icon}
                    {t(item.title)}
                  </CommandItem>
                ))}
              </CommandGroup>
            );
          })}
          <CommandGroup heading={t('shell.search.account')}>
            <CommandItem value={t('shell.notifications.title')} onSelect={() => go('/notifications')}>
              <Bell aria-hidden />
              {t('shell.notifications.title')}
            </CommandItem>
            <CommandItem value={t('shell.preferences.title')} onSelect={() => go('/settings/notifications')}>
              <Settings aria-hidden />
              {t('shell.preferences.title')}
            </CommandItem>
            <CommandItem value={t('shell.profile.title')} onSelect={() => go('/settings/profile')}>
              <UserRound aria-hidden />
              {t('shell.profile.title')}
            </CommandItem>
          </CommandGroup>
        </CommandList>
      </CommandDialog>
    </>
  );
}
