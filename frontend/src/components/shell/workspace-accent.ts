import type { WorkspaceId } from '@/lib/access';

/**
 * Static Tailwind classes per workspace enamel (`--ws-*`, vault 81 §2). Kept as literals so the Tailwind
 * scanner sees them; the colour is never the only cue (name + RAL code + icon always shown).
 *
 * - `bg` / `text` / `bar`: the enamel as fill, ink or `before:` fill.
 * - `fg`: readable ink on top of the enamel (signal yellow takes jet-black ink, the rest white).
 * - `ral`: the RAL code of the enamel, printed next to every swatch ("RAL 5015").
 * - `swatch`: CSS value for `--swatch` / inline styles.
 */
export interface WorkspaceAccent {
  bg: string;
  text: string;
  bar: string;
  fg: string;
  ral: string;
  swatch: string;
}

export const WORKSPACE_ACCENT: Record<WorkspaceId, WorkspaceAccent> = {
  buyer: { bg: 'bg-ws-buyer', text: 'text-ws-buyer', bar: 'before:bg-ws-buyer', fg: 'text-primary-foreground', ral: '5015', swatch: 'var(--ws-buyer)' },
  supplier: { bg: 'bg-ws-seller', text: 'text-ws-seller', bar: 'before:bg-ws-seller', fg: 'text-primary-foreground', ral: '4005', swatch: 'var(--ws-seller)' },
  warehouse: {
    bg: 'bg-ws-warehouse',
    text: 'text-ws-warehouse',
    bar: 'before:bg-ws-warehouse',
    fg: 'text-signal-foreground',
    ral: '1003',
    swatch: 'var(--ws-warehouse)',
  },
  logistics: {
    bg: 'bg-ws-logistics',
    text: 'text-ws-logistics',
    bar: 'before:bg-ws-logistics',
    fg: 'text-primary-foreground',
    ral: '6024',
    swatch: 'var(--ws-logistics)',
  },
  // Same enamel as the platform logistics: one product, another carrier (WS-6).
  transport: {
    bg: 'bg-ws-logistics',
    text: 'text-ws-logistics',
    bar: 'before:bg-ws-logistics',
    fg: 'text-primary-foreground',
    ral: '6024',
    swatch: 'var(--ws-logistics)',
  },
  driver: { bg: 'bg-ws-driver', text: 'text-ws-driver', bar: 'before:bg-ws-driver', fg: 'text-primary-foreground', ral: '2009', swatch: 'var(--ws-driver)' },
  platform: {
    bg: 'bg-ws-platform',
    text: 'text-ws-platform',
    bar: 'before:bg-ws-platform',
    fg: 'text-primary-foreground',
    ral: '3020',
    swatch: 'var(--ws-platform)',
  },
  company: { bg: 'bg-ws-company', text: 'text-ws-company', bar: 'before:bg-ws-company', fg: 'text-primary-foreground', ral: '7016', swatch: 'var(--ws-company)' },
};

/** RAL code of each workspace enamel (buyer 5015 · seller 4005 · warehouse 1003 · logistics 6024 · driver 2009 · platform 3020 · company 7016). */
export const WORKSPACE_RAL: Record<WorkspaceId, string> = Object.fromEntries(
  Object.entries(WORKSPACE_ACCENT).map(([id, accent]) => [id, accent.ral])
) as Record<WorkspaceId, string>;

/** Chain order of the workspaces (fan decks, pickers). */
export const WORKSPACE_ORDER: WorkspaceId[] = ['buyer', 'supplier', 'warehouse', 'logistics', 'transport', 'driver', 'platform', 'company'];
