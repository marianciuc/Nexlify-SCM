import { RotateCcw } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { cn } from '@/lib/utils';

/** Figma SignaturePad `State`. */
export type SignatureState = 'empty' | 'signed';

export interface SignatureValue {
  /** PNG data URL of the signature (black ink, transparent background) or `null` when empty. */
  dataUrl: string | null;
  /** Recipient name typed in capitals / print. */
  name: string;
  /** `true` when the signature was produced from the typed name (keyboard alternative). */
  typed: boolean;
}

export interface SignaturePadHandle {
  clear: () => void;
  isEmpty: () => boolean;
  toDataURL: () => string | null;
}

export interface SignaturePadProps {
  label?: string;
  /** Controlled recipient name. */
  name?: string;
  defaultName?: string;
  onNameChange?: (name: string) => void;
  /** Fires after every finished stroke, on "Podpisz wpisanym imieniem" and on clear. */
  onChange?: (value: SignatureValue) => void;
  /** Validation message (X state of SCR-505: signature or name empty). */
  error?: string;
  disabled?: boolean;
  /** Canvas height in px (Figma 180). */
  height?: number;
  ref?: React.Ref<SignaturePadHandle>;
  className?: string;
}

type Point = { x: number; y: number };

/** Ink colour of the exported PNG — a document artefact, independent of the UI theme. */
const EXPORT_INK = '#000000';
const LINE_WIDTH = 2.5;

function getContext(canvas: HTMLCanvasElement | null): CanvasRenderingContext2D | null {
  if (!canvas) return null;
  try {
    return canvas.getContext('2d');
  } catch {
    return null;
  }
}

function drawStrokes(ctx: CanvasRenderingContext2D, strokes: Point[][], ink: string) {
  ctx.strokeStyle = ink;
  ctx.fillStyle = ink;
  ctx.lineWidth = LINE_WIDTH;
  ctx.lineCap = 'round';
  ctx.lineJoin = 'round';
  for (const stroke of strokes) {
    const [first, ...rest] = stroke;
    if (!first) continue;
    if (rest.length === 0) {
      ctx.beginPath();
      ctx.arc(first.x, first.y, LINE_WIDTH / 2, 0, Math.PI * 2);
      ctx.fill();
      continue;
    }
    ctx.beginPath();
    ctx.moveTo(first.x, first.y);
    // Quadratic smoothing through segment midpoints.
    let prev = first;
    rest.forEach((q, i) => {
      if (i > 0) ctx.quadraticCurveTo(prev.x, prev.y, (prev.x + q.x) / 2, (prev.y + q.y) / 2);
      prev = q;
    });
    ctx.lineTo(prev.x, prev.y);
    ctx.stroke();
  }
}

function drawTyped(ctx: CanvasRenderingContext2D, text: string, ink: string, baseline: number) {
  ctx.fillStyle = ink;
  ctx.font = 'italic 500 28px "IBM Plex Sans", sans-serif';
  ctx.textBaseline = 'alphabetic';
  ctx.fillText(text, 44, baseline - 8);
}

/**
 * Recipient signature (Figma SignaturePad 19:3317, SCR-505 / DLG-316): full-width canvas with pointer
 * events (finger, stylus, mouse), baseline with ×, printed name and "Wyczyść podpis". Keyboard
 * alternative: type the name and use "Podpisz wpisanym imieniem". Exports a PNG data URL.
 */
export function SignaturePad({
  label,
  name: nameProp,
  defaultName = '',
  onNameChange,
  onChange,
  error,
  disabled = false,
  height = 180,
  ref,
  className,
}: SignaturePadProps) {
  const { t } = useTranslation();
  const canvasRef = React.useRef<HTMLCanvasElement>(null);
  const strokesRef = React.useRef<Point[][]>([]);
  const drawingRef = React.useRef(false);
  const [innerName, setInnerName] = React.useState(defaultName);
  const name = nameProp ?? innerName;
  const [typedName, setTypedName] = React.useState<string | null>(null);
  const [state, setState] = React.useState<SignatureState>('empty');
  const nameId = React.useId();
  const errorId = React.useId();
  const baseline = height - 41;

  const inkColor = () =>
    canvasRef.current ? getComputedStyle(canvasRef.current).color || EXPORT_INK : EXPORT_INK;

  const redraw = React.useCallback(() => {
    const canvas = canvasRef.current;
    const ctx = getContext(canvas);
    if (!canvas || !ctx) return;
    const dpr = window.devicePixelRatio || 1;
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    ctx.clearRect(0, 0, canvas.width, canvas.height);
    const ink = inkColor();
    drawStrokes(ctx, strokesRef.current, ink);
    if (typedName) drawTyped(ctx, typedName, ink, baseline);
  }, [typedName, baseline]);

  // Keep the backing store in sync with the CSS size (DPR-aware) and redraw.
  React.useEffect(() => {
    const canvas = canvasRef.current;
    if (!canvas) return;
    const resize = () => {
      const dpr = window.devicePixelRatio || 1;
      const w = canvas.clientWidth;
      if (!w) return;
      canvas.width = Math.round(w * dpr);
      canvas.height = Math.round(height * dpr);
      redraw();
    };
    resize();
    if (typeof ResizeObserver === 'undefined') return;
    const ro = new ResizeObserver(resize);
    ro.observe(canvas);
    // Theme switch changes the ink colour.
    const mo = new MutationObserver(redraw);
    mo.observe(document.documentElement, { attributes: true, attributeFilter: ['class'] });
    return () => {
      ro.disconnect();
      mo.disconnect();
    };
  }, [height, redraw]);

  const exportPng = React.useCallback((): string | null => {
    const canvas = canvasRef.current;
    if (!canvas || (strokesRef.current.length === 0 && !typedName)) return null;
    try {
      const out = document.createElement('canvas');
      const scale = 2;
      out.width = (canvas.clientWidth || canvas.width) * scale;
      out.height = height * scale;
      const ctx = getContext(out);
      if (!ctx) return null;
      ctx.scale(scale, scale);
      drawStrokes(ctx, strokesRef.current, EXPORT_INK);
      if (typedName) drawTyped(ctx, typedName, EXPORT_INK, baseline);
      return out.toDataURL('image/png');
    } catch {
      return null;
    }
  }, [typedName, height, baseline]);

  const emit = (dataUrl: string | null, typed: boolean) => onChange?.({ dataUrl, name, typed });

  const clear = React.useCallback(() => {
    strokesRef.current = [];
    drawingRef.current = false;
    setTypedName(null);
    setState('empty');
    const canvas = canvasRef.current;
    const ctx = getContext(canvas);
    if (canvas && ctx) {
      ctx.setTransform(1, 0, 0, 1, 0, 0);
      ctx.clearRect(0, 0, canvas.width, canvas.height);
    }
  }, []);

  React.useImperativeHandle(
    ref,
    () => ({ clear, isEmpty: () => state === 'empty', toDataURL: exportPng }),
    [clear, state, exportPng]
  );

  const pointOf = (e: React.PointerEvent<HTMLCanvasElement>): Point => {
    const rect = e.currentTarget.getBoundingClientRect();
    return { x: e.clientX - rect.left, y: e.clientY - rect.top };
  };

  const handleDown = (e: React.PointerEvent<HTMLCanvasElement>) => {
    if (disabled) return;
    e.preventDefault();
    e.currentTarget.setPointerCapture?.(e.pointerId);
    if (typedName) {
      setTypedName(null);
      strokesRef.current = [];
    }
    drawingRef.current = true;
    strokesRef.current.push([pointOf(e)]);
    setState('signed');
    redraw();
  };

  const handleMove = (e: React.PointerEvent<HTMLCanvasElement>) => {
    if (!drawingRef.current) return;
    const stroke = strokesRef.current[strokesRef.current.length - 1];
    if (!stroke) return;
    stroke.push(pointOf(e));
    const ctx = getContext(canvasRef.current);
    const a = stroke[stroke.length - 2];
    const b = stroke[stroke.length - 1];
    if (!ctx || !a || !b) return;
    const dpr = window.devicePixelRatio || 1;
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    ctx.strokeStyle = inkColor();
    ctx.lineWidth = LINE_WIDTH;
    ctx.lineCap = 'round';
    ctx.beginPath();
    ctx.moveTo(a.x, a.y);
    ctx.lineTo(b.x, b.y);
    ctx.stroke();
  };

  const handleUp = (e: React.PointerEvent<HTMLCanvasElement>) => {
    if (!drawingRef.current) return;
    drawingRef.current = false;
    e.currentTarget.releasePointerCapture?.(e.pointerId);
    redraw();
    emit(exportPng(), false);
  };

  // Typed signature: drawn after state commits so export sees it.
  React.useEffect(() => {
    if (typedName === null) return;
    redraw();
    onChange?.({ dataUrl: exportPng(), name, typed: true });
    // eslint-disable-next-line react-hooks/exhaustive-deps -- fire once per typed signature
  }, [typedName]);

  const signWithTyped = () => {
    const text = name.trim();
    if (!text) return;
    strokesRef.current = [];
    setTypedName(text);
    setState('signed');
  };

  const handleClear = () => {
    clear();
    emit(null, false);
  };

  const setName = (next: string) => {
    if (nameProp === undefined) setInnerName(next);
    onNameChange?.(next);
  };

  const signed = state === 'signed';

  return (
    <div
      data-slot='signature-pad'
      data-state={state}
      className={cn('flex w-full flex-col gap-2', className)}
    >
      <span className='type-body-strong text-foreground'>{label ?? t('ops.signature.label')}</span>
      <div
        className={cn(
          'relative w-full overflow-hidden rounded-lg bg-background',
          signed ? 'border border-input' : 'border border-dashed border-input',
          error && 'border-destructive',
          disabled && 'opacity-50'
        )}
        style={{ height }}
      >
        {!signed && (
          <span
            aria-hidden
            className='type-body pointer-events-none absolute inset-x-0 top-1/2 -translate-y-1/2 px-4 text-center text-muted-foreground'
          >
            {t('ops.signature.placeholder')}
          </span>
        )}
        <span
          aria-hidden
          className='type-body-lg pointer-events-none absolute left-[19px] text-muted-foreground'
          style={{ top: baseline - 26 }}
        >
          ×
        </span>
        <span
          aria-hidden
          className='pointer-events-none absolute right-[19px] left-[19px] h-px bg-border'
          style={{ top: baseline }}
        />
        <canvas
          ref={canvasRef}
          role='img'
          aria-label={signed ? t('ops.signature.signed') : t('ops.signature.canvas')}
          aria-describedby={error ? errorId : undefined}
          onPointerDown={handleDown}
          onPointerMove={handleMove}
          onPointerUp={handleUp}
          onPointerCancel={handleUp}
          className='absolute inset-0 size-full touch-none text-foreground'
          style={{ cursor: disabled ? 'not-allowed' : 'crosshair' }}
        />
      </div>
      <div className='flex w-full items-start gap-2'>
        <Input
          id={nameId}
          size='lg'
          value={name}
          disabled={disabled}
          aria-label={t('ops.signature.nameLabel')}
          placeholder={t('ops.signature.nameLabel')}
          autoComplete='name'
          aria-invalid={error ? true : undefined}
          onChange={e => setName(e.target.value)}
          className='min-w-0 flex-1'
        />
        <Button
          type='button'
          variant='outline'
          size='icon-lg'
          aria-label={t('ops.signature.clear')}
          title={t('ops.signature.clear')}
          disabled={disabled || !signed}
          onClick={handleClear}
        >
          <RotateCcw aria-hidden />
        </Button>
      </div>
      <Button
        type='button'
        variant='outline'
        className='sr-only h-12 focus-visible:not-sr-only'
        disabled={disabled || !name.trim()}
        onClick={signWithTyped}
      >
        {t('ops.signature.useTyped')}
      </Button>
      {error && (
        <p id={errorId} className='type-caption text-destructive'>
          {error}
        </p>
      )}
    </div>
  );
}
