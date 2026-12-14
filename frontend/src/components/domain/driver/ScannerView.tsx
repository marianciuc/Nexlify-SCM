import { Camera, CircleAlert, CircleCheck, Keyboard, ScanBarcode } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { cn } from '@/lib/utils';

/** Figma ScannerView `State` + `unsupported` (no camera / BarcodeDetector — manual entry only). */
export type ScannerState = 'scanning' | 'success' | 'error' | 'permissionDenied' | 'unsupported';

export interface ScannerViewProps {
  /** Valid code read by the camera or typed manually. */
  onDetected?: (code: string) => void;
  /**
   * Business check (e.g. "Ta paleta nie należy do przystanku 3"). Return an error message to show the
   * Error state, or `null` to accept. Runs after the format check.
   */
  validate?: (code: string) => string | null;
  /** Format check for manual entry. Default: SSCC — 18 digits, optionally prefixed with AI `00`. */
  isValidFormat?: (code: string) => boolean;
  /** Force a visual state (gallery, parent-controlled flows). Camera is not started when forced. */
  state?: ScannerState;
  /** Code shown in the Success state when `state` is forced. */
  code?: string;
  /** Message shown in the Error state when `state` is forced. */
  errorMessage?: string;
  /** Start the camera (default true). */
  camera?: boolean;
  /** Barcode formats for BarcodeDetector. */
  formats?: string[];
  /** Hint in the Scanning state (defaults to the SSCC copy). */
  hint?: string;
  className?: string;
}

/** `(00) 0590…` → digits only. */
export function normalizeScannedCode(raw: string): string {
  return raw.replace(/\(\d{2}\)/g, m => m.slice(1, 3)).replace(/[^0-9A-Za-z]/g, '');
}

/** SSCC: 18 digits, or 20 with the `00` application identifier. */
export function isSscc(code: string): boolean {
  return /^\d{18}$/.test(code) || /^00\d{18}$/.test(code);
}

interface DetectedBarcode {
  rawValue: string;
}
interface BarcodeDetectorLike {
  detect: (source: CanvasImageSource) => Promise<DetectedBarcode[]>;
}
type BarcodeDetectorCtor = new (options?: { formats?: string[] }) => BarcodeDetectorLike;

function barcodeDetector(): BarcodeDetectorCtor | null {
  if (typeof window === 'undefined') return null;
  return ((window as unknown as { BarcodeDetector?: BarcodeDetectorCtor }).BarcodeDetector ??
    null) as BarcodeDetectorCtor | null;
}

const DEFAULT_FORMATS = ['code_128', 'ean_13', 'qr_code', 'data_matrix'];
const RESUME_AFTER_MS = 1800;

/**
 * Barcode scanner (Figma ScannerView 19:3419, SCR-503 / DLG-207): camera preview (black in both themes),
 * target frame, result pill. Uses `getUserMedia` + `BarcodeDetector` when available; manual code entry
 * ("Wpisz kod ręcznie", 84 SCR-503.01) is always offered and is the only path without camera access.
 */
export function ScannerView({
  onDetected,
  validate,
  isValidFormat = isSscc,
  state: forcedState,
  code: forcedCode,
  errorMessage: forcedError,
  camera = true,
  formats = DEFAULT_FORMATS,
  hint,
  className,
}: ScannerViewProps) {
  const { t } = useTranslation();
  const videoRef = React.useRef<HTMLVideoElement>(null);
  const [status, setStatus] = React.useState<ScannerState>('scanning');
  const [streaming, setStreaming] = React.useState(false);
  const [lastCode, setLastCode] = React.useState<string | null>(null);
  const [message, setMessage] = React.useState<string | null>(null);
  const [manualOpen, setManualOpen] = React.useState(false);
  const [manualValue, setManualValue] = React.useState('');
  const [manualError, setManualError] = React.useState<string | null>(null);
  const pausedRef = React.useRef(false);
  /** State to return to after a result: `scanning` with a camera, the no-camera state otherwise. */
  const idleRef = React.useRef<ScannerState>('scanning');
  const manualId = React.useId();
  const manualErrorId = React.useId();

  const forced = forcedState !== undefined;
  const state = forcedState ?? status;
  const shownCode = forced ? forcedCode : lastCode;
  const shownError = forced ? forcedError : message;

  const validateRef = React.useRef(validate);
  validateRef.current = validate;
  const onDetectedRef = React.useRef(onDetected);
  onDetectedRef.current = onDetected;

  const handleCode = React.useCallback((raw: string): boolean => {
    const code = normalizeScannedCode(raw);
    const problem = validateRef.current?.(code) ?? null;
    setLastCode(code);
    pausedRef.current = true;
    if (problem) {
      setMessage(problem);
      setStatus('error');
      navigator.vibrate?.([60, 40, 60]);
    } else {
      setMessage(null);
      setStatus('success');
      navigator.vibrate?.(80);
      onDetectedRef.current?.(code);
    }
    window.setTimeout(() => {
      pausedRef.current = false;
      setStatus(s => (s === 'success' || s === 'error' ? idleRef.current : s));
    }, RESUME_AFTER_MS);
    return !problem;
  }, []);

  // Camera + detector loop.
  React.useEffect(() => {
    if (forced || !camera) return;
    const Detector = barcodeDetector();
    if (!navigator.mediaDevices?.getUserMedia || !Detector) {
      idleRef.current = 'unsupported';
      setStatus('unsupported');
      return;
    }
    let cancelled = false;
    let stream: MediaStream | null = null;
    let timer = 0;
    const detector = new Detector({ formats });

    const tick = async () => {
      const video = videoRef.current;
      if (cancelled || !video) return;
      if (!pausedRef.current && video.readyState >= 2) {
        try {
          const found = await detector.detect(video);
          if (!cancelled && found[0]?.rawValue && !pausedRef.current) handleCode(found[0].rawValue);
        } catch {
          // Frame not ready — try the next one.
        }
      }
      timer = window.setTimeout(tick, 250);
    };

    navigator.mediaDevices
      .getUserMedia({ video: { facingMode: 'environment' }, audio: false })
      .then(s => {
        if (cancelled) {
          s.getTracks().forEach(track => track.stop());
          return;
        }
        stream = s;
        const video = videoRef.current;
        if (video) {
          video.srcObject = s;
          void video.play().catch(() => undefined);
        }
        setStreaming(true);
        idleRef.current = 'scanning';
        setStatus('scanning');
        void tick();
      })
      .catch((err: unknown) => {
        if (cancelled) return;
        const name = (err as { name?: string })?.name;
        const next: ScannerState =
          name === 'NotAllowedError' || name === 'SecurityError'
            ? 'permissionDenied'
            : 'unsupported';
        idleRef.current = next;
        setStatus(next);
      });

    return () => {
      cancelled = true;
      window.clearTimeout(timer);
      stream?.getTracks().forEach(track => track.stop());
      setStreaming(false);
    };
  }, [forced, camera, formats, handleCode]);

  const submitManual = (e: React.FormEvent) => {
    e.preventDefault();
    const code = normalizeScannedCode(manualValue);
    if (!isValidFormat(code)) {
      setManualError(t('ops.scanner.invalid'));
      return;
    }
    setManualError(null);
    if (handleCode(code)) {
      setManualValue('');
      setManualOpen(false);
    }
  };

  const noCamera = state === 'permissionDenied' || state === 'unsupported';

  return (
    <div
      data-slot='scanner-view'
      data-state={state}
      className={cn('flex w-full flex-col gap-3', className)}
    >
      <div
        role='region'
        aria-label={t('ops.scanner.viewfinder')}
        // Camera background is intentionally not tokenised: black in both themes (Figma note).
        className='relative flex h-[300px] w-full flex-col items-center justify-center gap-3 overflow-hidden rounded-lg bg-steel-950 px-6'
      >
        {!noCamera && (
          <video
            ref={videoRef}
            muted
            playsInline
            aria-hidden
            className={cn('absolute inset-0 size-full object-cover', !streaming && 'hidden')}
          />
        )}

        {noCamera ? (
          <div className='relative flex flex-col items-center gap-2 text-center text-steel-50'>
            <Camera className='size-6' aria-hidden />
            <p className='type-body-strong'>
              {t(
                state === 'permissionDenied'
                  ? 'ops.scanner.permissionTitle'
                  : 'ops.scanner.unsupportedTitle'
              )}
            </p>
            <p className='type-caption text-steel-200'>
              {t(
                state === 'permissionDenied'
                  ? 'ops.scanner.permissionBody'
                  : 'ops.scanner.unsupportedBody'
              )}
            </p>
            {!manualOpen && (
              <Button
                type='button'
                variant='secondary'
                className='mt-2 h-12 bg-steel-100 text-steel-950 hover:bg-steel-200'
                onClick={() => setManualOpen(true)}
              >
                {t('ops.scanner.manual')}
              </Button>
            )}
          </div>
        ) : (
          <>
            <div
              aria-hidden
              className={cn(
                'relative h-[140px] w-[240px] max-w-full rounded-lg border-3',
                state === 'scanning' && 'border-steel-50',
                state === 'success' && 'border-status-success-fg',
                state === 'error' && 'border-destructive'
              )}
            >
              {state === 'scanning' && (
                <span className='absolute inset-x-[7px] top-1/2 h-0.5 -translate-y-1/2 bg-destructive motion-safe:animate-pulse' />
              )}
            </div>
            <p
              role='status'
              aria-live='assertive'
              className={cn(
                'type-caption-strong relative flex max-w-full items-center gap-1.5 rounded-full bg-background px-3 py-1.5',
                state === 'scanning' && 'text-foreground',
                state === 'success' && 'text-status-success-fg',
                state === 'error' && 'text-destructive'
              )}
            >
              {state === 'scanning' && <ScanBarcode className='size-4 shrink-0' aria-hidden />}
              {state === 'success' && <CircleCheck className='size-4 shrink-0' aria-hidden />}
              {state === 'error' && <CircleAlert className='size-4 shrink-0' aria-hidden />}
              <span className='truncate'>
                {state === 'scanning' && (hint ?? t('ops.scanner.aim'))}
                {state === 'success' && `${t('ops.scanner.success', { code: shownCode ?? '' })} ✓`}
                {state === 'error' && shownError}
              </span>
            </p>
          </>
        )}
      </div>

      {manualOpen ? (
        <form onSubmit={submitManual} className='flex flex-col gap-2' noValidate>
          <label htmlFor={manualId} className='type-body-strong text-foreground'>
            {t('ops.scanner.manualLabel')}
          </label>
          <Input
            id={manualId}
            size='lg'
            inputMode='numeric'
            autoComplete='off'
            autoFocus
            className='font-mono'
            placeholder={t('ops.scanner.manualPlaceholder')}
            value={manualValue}
            aria-invalid={manualError ? true : undefined}
            aria-describedby={manualError ? manualErrorId : undefined}
            onChange={e => setManualValue(e.target.value)}
          />
          {manualError && (
            <p id={manualErrorId} className='type-caption text-destructive'>
              {manualError}
            </p>
          )}
          <div className='flex gap-2'>
            {!noCamera && (
              <Button
                type='button'
                variant='outline'
                className='h-12 flex-1'
                onClick={() => setManualOpen(false)}
              >
                {t('ops.scanner.cancel')}
              </Button>
            )}
            <Button type='submit' className='h-12 flex-1'>
              {t('ops.scanner.submit')}
            </Button>
          </div>
        </form>
      ) : (
        !noCamera && (
          <Button
            type='button'
            variant='outline'
            className='h-12 w-full'
            onClick={() => setManualOpen(true)}
          >
            <Keyboard aria-hidden />
            {t('ops.scanner.manual')}
          </Button>
        )
      )}
    </div>
  );
}
