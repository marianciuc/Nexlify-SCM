import { useGSAP } from '@gsap/react';
import { Link } from '@tanstack/react-router';
import gsap from 'gsap';
import { Check, ChevronsUpDown, LayoutGrid } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { WORKSPACE_ACCENT } from '@/components/shell/workspace-accent';
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuLabel,
  DropdownMenuSeparator,
  DropdownMenuTrigger,
} from '@/components/ui/dropdown-menu';
import { useSidebar } from '@/components/ui/sidebar';
import {
  WORKSPACES,
  accessibleWorkspaces,
  getWorkspaceLanding,
  useAccessSubject,
  type WorkspaceId,
} from '@/lib/access';
import { cn } from '@/lib/utils';

gsap.registerPlugin(useGSAP);

function AccentTile({ workspace, size = 'sm' }: { workspace: WorkspaceId; size?: 'sm' | 'md' }) {
  const Icon = WORKSPACES[workspace].icon;
  const accent = WORKSPACE_ACCENT[workspace];
  return (
    <span
      aria-hidden
      data-workspace-marker={workspace}
      className={cn(
        'flex shrink-0 items-center justify-center rounded-sm',
        size === 'sm' ? 'size-6 [&>svg]:size-3.5' : 'size-8 [&>svg]:size-4',
        accent.bg,
        accent.fg
      )}
    >
      <Icon />
    </span>
  );
}

/** Punched rivet hole of a fan-deck swatch — the deck's common pivot. */
function Rivet({ className }: { className?: string }) {
  return (
    <span
      aria-hidden
      className={cn('size-2 shrink-0 rounded-full border border-current/40 bg-sidebar', className)}
    />
  );
}

/** "RAL 5015" code printed on every swatch. */
function RalCode({ workspace, className }: { workspace: WorkspaceId; className?: string }) {
  return (
    <span
      className={cn(
        'ml-auto shrink-0 font-mono text-[0.625rem] leading-none font-medium tracking-normal normal-case opacity-85',
        className
      )}
    >
      RAL {WORKSPACE_ACCENT[workspace].ral}
    </span>
  );
}

const PEEK_STEP = 4; // px of enamel edge each other swatch shows above the front chip
const PEEK_TILT = 1; // degrees each further swatch is turned on the rivet
const MAX_PEEKS = 3;

function prefersReducedMotion(): boolean {
  return (
    typeof window !== 'undefined' &&
    typeof window.matchMedia === 'function' &&
    window.matchMedia('(prefers-reduced-motion: reduce)').matches
  );
}

/** Content of the open deck: swatches fan out from a common pivot (the rivet), 260 ms expo-out, staggered. */
function FanDeck({ children }: { children: React.ReactNode }) {
  const ref = React.useRef<HTMLDivElement>(null);
  useGSAP(
    () => {
      if (prefersReducedMotion() || !ref.current) return;
      const tabs = gsap.utils.toArray<HTMLElement>('[data-fan-tab]', ref.current);
      const [front] = tabs;
      if (!front) return;
      const step = front.offsetHeight + 4;
      gsap.fromTo(
        tabs,
        {
          y: (i: number) => -i * step,
          rotation: (i: number) => -4 - i * 2.5,
          autoAlpha: (i: number) => (i === 0 ? 1 : 0.6),
        },
        {
          y: 0,
          rotation: 0,
          autoAlpha: 1,
          duration: 0.26,
          ease: 'expo.out',
          stagger: 0.025,
          transformOrigin: '14px 50%',
          clearProps: 'transform,opacity,visibility',
        }
      );
    },
    { scope: ref }
  );
  return (
    <div ref={ref} data-slot='workspace-fan' className='flex flex-col gap-1'>
      {children}
    </div>
  );
}

export interface WorkspaceSwitcherProps {
  workspace: WorkspaceId;
  /** Second line of the trigger — the company name. */
  companyName?: string;
}

/**
 * Workspace fan deck (signature, 84 SCR-009.02): the current workspace is the front swatch of a RAL fan
 * deck (enamel, name, RAL code), the other accessible workspaces peek out behind it. Opening fans the
 * swatches out from their common rivet; each swatch lists name + RAL code. "Wszystkie przestrzenie" → SCR-007.
 */
export function WorkspaceSwitcher({ workspace, companyName }: WorkspaceSwitcherProps) {
  const { t } = useTranslation();
  const subject = useAccessSubject();
  const { state } = useSidebar();
  const collapsed = state === 'collapsed';
  const others = accessibleWorkspaces(subject);
  const title = t(`${WORKSPACES[workspace].i18nKey}.title`);
  const accent = WORKSPACE_ACCENT[workspace];
  const peeks = others.filter(id => id !== workspace).slice(0, MAX_PEEKS);

  return (
    <DropdownMenu>
      <DropdownMenuTrigger
        aria-label={t('shell.switcher.label', { title })}
        data-workspace={workspace}
        className={cn(
          'group/deck relative isolate flex w-full flex-col text-left outline-none',
          'focus-visible:ring-2 focus-visible:ring-sidebar-ring focus-visible:ring-offset-2 focus-visible:ring-offset-sidebar',
          collapsed ? 'size-10 items-center justify-center rounded-sm' : 'rounded-md'
        )}
      >
        {collapsed ? (
          <AccentTile workspace={workspace} size='md' />
        ) : (
          <>
            {/* At rest the other workspaces' swatches peek out as thin enamel edges behind the front chip
                (decorative — the menu lists them). Opening the deck lifts them into the fan, so they fade out here. */}
            <span className={cn('relative block', peeks.length ? 'mt-2.5' : undefined)}>
              {peeks.map((id, i) => (
                <span
                  key={id}
                  aria-hidden
                  data-slot='workspace-peek'
                  className={cn(
                    'pointer-events-none absolute inset-0 rounded-md border border-sidebar/40',
                    'transition-opacity duration-(--dur-fast) ease-(--ease-out) group-data-[state=open]/deck:opacity-0',
                    WORKSPACE_ACCENT[id].bg
                  )}
                  style={{
                    zIndex: MAX_PEEKS - i,
                    transform: `translateY(${-(i + 1) * PEEK_STEP}px) rotate(${-(i + 1) * PEEK_TILT}deg)`,
                    transformOrigin: '12px 100%',
                  }}
                />
              ))}
              <span
                data-workspace-marker={workspace}
                className={cn(
                  'relative z-10 flex h-10 w-full items-center gap-2 rounded-md border border-sidebar/40 px-2.5',
                  'transition-[box-shadow] duration-(--dur-fast) ease-(--ease-out)',
                  'group-hover/deck:ring-1 group-hover/deck:ring-sidebar-accent-foreground/50 group-data-[state=open]/deck:ring-2 group-data-[state=open]/deck:ring-sidebar-primary',
                  accent.bg,
                  accent.fg
                )}
              >
                <Rivet />
                <span className='font-label truncate text-[0.8125rem] leading-none font-semibold tracking-[0.05em] uppercase'>
                  {title}
                </span>
                <RalCode workspace={workspace} />
                <ChevronsUpDown aria-hidden className='size-3.5 shrink-0 opacity-80' />
              </span>
            </span>
            {companyName ? (
              <span className='type-caption mt-1.5 truncate px-0.5 text-sidebar-foreground/70'>
                {companyName}
              </span>
            ) : null}
          </>
        )}
      </DropdownMenuTrigger>
      <DropdownMenuContent
        align='start'
        side={collapsed ? 'right' : 'bottom'}
        className='w-64 border-sidebar-border bg-sidebar p-2 text-sidebar-foreground data-[state=open]:animate-none'
      >
        <DropdownMenuLabel className='px-1 pt-0.5 pb-2 text-sidebar-foreground/60'>
          {t('shell.switcher.heading')}
        </DropdownMenuLabel>
        <FanDeck>
          {others.map(id => {
            const landing = getWorkspaceLanding(subject, id);
            if (!landing) return null;
            const tab = WORKSPACE_ACCENT[id];
            const current = id === workspace;
            return (
              <DropdownMenuItem
                key={id}
                asChild
                className='rounded-md bg-(--tab) p-0 text-(--tab-fg) focus:bg-(--tab) focus:text-(--tab-fg)'
                style={
                  {
                    '--tab': tab.swatch,
                    '--tab-fg':
                      tab.fg === 'text-signal-foreground'
                        ? 'var(--signal-foreground)'
                        : 'var(--primary-foreground)',
                  } as React.CSSProperties
                }
              >
                <Link
                  to={landing}
                  data-fan-tab
                  data-workspace={id}
                  aria-current={current ? 'true' : undefined}
                  className={cn(
                    'flex h-10 items-center gap-2 border border-sidebar/40 px-2.5',
                    'font-label text-[0.8125rem] leading-none font-semibold tracking-[0.05em] uppercase',
                    'data-[highlighted]:ring-2 data-[highlighted]:ring-sidebar-ring data-[highlighted]:ring-offset-2 data-[highlighted]:ring-offset-sidebar',
                    '[&_svg:not([class*=text-])]:text-current'
                  )}
                >
                  <Rivet />
                  <span className='truncate'>{t(`${WORKSPACES[id].i18nKey}.title`)}</span>
                  <RalCode workspace={id} />
                  {current ? <Check aria-hidden className='size-4' /> : null}
                </Link>
              </DropdownMenuItem>
            );
          })}
        </FanDeck>
        <DropdownMenuSeparator className='mx-0 my-2 bg-sidebar-border' />
        <DropdownMenuItem
          asChild
          className='text-sidebar-foreground focus:bg-sidebar-accent focus:text-sidebar-accent-foreground [&_svg:not([class*=text-])]:text-current'
        >
          <Link to='/workspace' className='gap-2'>
            <LayoutGrid aria-hidden className='size-4' />
            {t('shell.switcher.all')}
          </Link>
        </DropdownMenuItem>
      </DropdownMenuContent>
    </DropdownMenu>
  );
}

export { AccentTile as WorkspaceAccentTile };
