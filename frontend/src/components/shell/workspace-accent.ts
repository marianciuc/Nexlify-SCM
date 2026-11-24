import type { WorkspaceId } from '@/lib/access';

/**
 * Static Tailwind classes per workspace marker token (`--ws-*`, vault 81 §2). Kept as literals so the
 * Tailwind scanner sees them; the colour is never the only cue (name + icon always shown).
 */
export const WORKSPACE_ACCENT: Record<WorkspaceId, { bg: string; text: string; bar: string }> = {
  buyer: { bg: 'bg-ws-buyer', text: 'text-ws-buyer', bar: 'before:bg-ws-buyer' },
  supplier: { bg: 'bg-ws-seller', text: 'text-ws-seller', bar: 'before:bg-ws-seller' },
  warehouse: { bg: 'bg-ws-warehouse', text: 'text-ws-warehouse', bar: 'before:bg-ws-warehouse' },
  logistics: { bg: 'bg-ws-logistics', text: 'text-ws-logistics', bar: 'before:bg-ws-logistics' },
  driver: { bg: 'bg-ws-driver', text: 'text-ws-driver', bar: 'before:bg-ws-driver' },
  platform: { bg: 'bg-ws-platform', text: 'text-ws-platform', bar: 'before:bg-ws-platform' },
  company: { bg: 'bg-ws-company', text: 'text-ws-company', bar: 'before:bg-ws-company' },
};
