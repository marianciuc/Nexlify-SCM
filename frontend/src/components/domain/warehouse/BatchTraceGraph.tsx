import {
  Boxes,
  ChevronRight,
  Download,
  FileText,
  type LucideIcon,
  Package,
  Receipt,
  Route,
  Truck,
  Upload,
} from 'lucide-react';
import { useTranslation } from 'react-i18next';

import { cn } from '@/lib/utils';

/** Figma BatchTraceGraph `Direction`. */
export type TraceDirection = 'forward' | 'backward';

/** Node kind — document series (81 §4.2) or the traced batch itself. */
export type TraceNodeKind = 'batch' | 'PZ' | 'WZ' | 'MM' | 'FV' | 'ZAM' | 'CMR' | 'supplier';

export interface TraceNode {
  id: string;
  kind: TraceNodeKind;
  /** Document / batch number (mono), e.g. `PZ/2026/11/0031`, `LOT 24-1187`. */
  number: string;
  /** Second line, e.g. `120 szt. → Delikatesy`. */
  caption?: string;
  /** Click opens the document. */
  onSelect?: () => void;
}

export interface BatchTraceGraphProps {
  direction: TraceDirection;
  /** Left column — where the trace starts (Forward: receipt PZ, Backward: issue WZ). */
  origin: TraceNode;
  /** Middle — the traced batch (highlighted). */
  batch: TraceNode;
  /** Right column — Forward: WZ/MM it went to; Backward: PZ, supplier, invoice it came from. */
  related: TraceNode[];
  className?: string;
}

const KIND_ICON: Record<TraceNodeKind, LucideIcon> = {
  batch: Boxes,
  PZ: Download,
  WZ: Upload,
  MM: Route,
  FV: FileText,
  ZAM: Package,
  CMR: Truck,
  supplier: Receipt,
};

function NodeCard({ node, highlighted = false }: { node: TraceNode; highlighted?: boolean }) {
  const Icon = KIND_ICON[node.kind];
  const body = (
    <>
      <Icon className='size-4 shrink-0 text-foreground' aria-hidden />
      <span className='flex min-w-0 flex-col'>
        <span className='type-mono-strong truncate text-foreground'>{node.number}</span>
        {node.caption && (
          <span className='type-caption truncate text-muted-foreground'>{node.caption}</span>
        )}
      </span>
    </>
  );
  const cls = cn(
    // Wide enough for a full document number (`WZ/SZC1/2026/11/0311`) — never truncate it on desktop.
    'flex w-full items-center gap-2 rounded-md border px-2.5 py-2 text-left md:w-auto md:min-w-[200px] md:max-w-[280px]',
    highlighted ? 'border-primary bg-accent' : 'border-border bg-background'
  );
  if (node.onSelect) {
    return (
      <button
        type='button'
        onClick={node.onSelect}
        aria-current={highlighted ? 'true' : undefined}
        className={cn(
          cls,
          'cursor-pointer outline-none hover:bg-muted focus-visible:ring-2 focus-visible:ring-ring',
          highlighted && 'hover:bg-accent'
        )}
      >
        {body}
      </button>
    );
  }
  return (
    <div className={cls} aria-current={highlighted ? 'true' : undefined}>
      {body}
    </div>
  );
}

function Edge() {
  return (
    <div aria-hidden className='flex shrink-0 items-center justify-center py-1 md:px-2 md:py-0'>
      <span className='h-4 w-0.5 bg-border md:h-0.5 md:w-7' />
      <ChevronRight className='size-3.5 rotate-90 text-muted-foreground md:rotate-0' />
    </div>
  );
}

/**
 * Batch trace (Figma BatchTraceGraph 21:3062, SCR-304 / SCR-305): document → batch → documents as a
 * simple flex tree. Forward = where the batch went (WZ, MM); Backward = where it came from (PZ,
 * supplier, invoice). Numbers in mono; nodes open the document. Stacks vertically below `md`.
 */
export function BatchTraceGraph({
  direction,
  origin,
  batch,
  related,
  className,
}: BatchTraceGraphProps) {
  const { t } = useTranslation();
  return (
    <section
      data-slot='batch-trace-graph'
      data-direction={direction}
      aria-label={t(`ops.trace.${direction}`)}
      className={cn(
        'flex flex-col items-stretch rounded-lg border border-border bg-card p-5 md:w-fit md:flex-row md:items-center',
        className
      )}
    >
      <NodeCard node={origin} />
      <Edge />
      <NodeCard node={batch} highlighted />
      <Edge />
      <ul className='flex flex-col gap-3'>
        {related.map(node => (
          <li key={node.id}>
            <NodeCard node={node} />
          </li>
        ))}
      </ul>
    </section>
  );
}
