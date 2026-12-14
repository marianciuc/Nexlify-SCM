import { CircleAlert, CircleCheck, FileText, FileUp, RefreshCw, X } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { Progress } from '@/components/ui/progress';
import { formatNumber } from '@/lib/format';
import { cn } from '@/lib/utils';

/** Figma `FileUpload` (10:908) states. */
export type FileUploadState = 'Empty' | 'DragOver' | 'Uploading' | 'Done' | 'Error';

export const DEFAULT_ACCEPT = ['application/pdf', 'image/jpeg', 'image/png'] as const;
export const DEFAULT_MAX_BYTES = 10 * 1024 * 1024;

const TYPE_LABEL: Record<string, string> = {
  'application/pdf': 'PDF',
  'image/jpeg': 'JPG',
  'image/png': 'PNG',
  'text/csv': 'CSV',
  'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet': 'XLSX',
  'application/json': 'JSON',
  'application/edifact': 'EDIFACT',
};
const EXTENSIONS: Record<string, string[]> = {
  'application/pdf': ['pdf'],
  'image/jpeg': ['jpg', 'jpeg'],
  'image/png': ['png'],
  'text/csv': ['csv'],
  'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet': ['xlsx'],
  'application/json': ['json'],
  'application/edifact': ['edi', 'edifact'],
};

/** `accept` attribute: MIME types plus their extensions (browsers map few MIME types such as EDIFACT to files). */
const acceptAttribute = (accept: readonly string[]) =>
  [...accept, ...accept.flatMap(type => (EXTENSIONS[type] ?? []).map(ext => `.${ext}`))].join(',');

/** `3 565 158` → `3,4 MB` (1 decimal), `840 kB`. */
export function formatFileSize(bytes: number): string {
  if (bytes >= 1024 * 1024) return `${formatNumber(bytes / (1024 * 1024), { maximumFractionDigits: 1 })} MB`;
  return `${formatNumber(Math.max(1, Math.round(bytes / 1024)), { maximumFractionDigits: 0 })} kB`;
}

export const acceptedTypesLabel = (accept: readonly string[]) =>
  accept.map(type => TYPE_LABEL[type] ?? type.split('/').pop()?.toUpperCase()).join(', ');

export type FileRejection = { code: 'too-large'; size: string; limit: string } | { code: 'bad-type'; types: string };

/** Validates type (MIME or extension) and size. Returns `null` when the file is accepted. */
export function validateFile(
  file: Pick<File, 'name' | 'size' | 'type'>,
  { accept = DEFAULT_ACCEPT, maxBytes = DEFAULT_MAX_BYTES }: { accept?: readonly string[]; maxBytes?: number } = {}
): FileRejection | null {
  const ext = file.name.split('.').pop()?.toLowerCase() ?? '';
  const typeOk = accept.includes(file.type) || accept.some(type => EXTENSIONS[type]?.includes(ext));
  if (!typeOk) return { code: 'bad-type', types: acceptedTypesLabel(accept) };
  if (file.size > maxBytes) return { code: 'too-large', size: formatFileSize(file.size), limit: formatFileSize(maxBytes) };
  return null;
}

export interface UploadItem {
  id: string;
  name: string;
  /** Bytes. */
  size: number;
  status: 'uploading' | 'done' | 'error';
  /** 0–100 while uploading. */
  progress?: number;
  /** Error reason (upload failed / server rejected). */
  error?: string;
}

export interface FileUploadProps extends Omit<React.ComponentProps<'div'>, 'onSelect' | 'children'> {
  /** Files being uploaded / uploaded, controlled by the parent (it owns the HTTP upload). */
  items?: UploadItem[];
  /** Called with files that passed validation. */
  onFilesSelected: (files: File[]) => void;
  /** Called for each rejected file (the component also lists it with the reason). */
  onFileRejected?: (file: File, rejection: FileRejection) => void;
  onCancel?: (id: string) => void;
  onRemove?: (id: string) => void;
  onRetry?: (id: string) => void;
  accept?: readonly string[];
  maxBytes?: number;
  multiple?: boolean;
  disabled?: boolean;
  /** Accessible name of the drop zone (defaults to "Dodaj plik"). */
  label?: string;
  id?: string;
  'aria-describedby'?: string;
  'aria-invalid'?: boolean;
}

/**
 * Drop zone with validation (PDF/JPG/PNG ≤ 10 MB by default). Empty → DragOver → Uploading → Done | Error.
 * Single mode hides the zone once a file is present; multi mode lists files under the zone.
 */
export function FileUpload({
  items = [],
  onFilesSelected,
  onFileRejected,
  onCancel,
  onRemove,
  onRetry,
  accept = DEFAULT_ACCEPT,
  maxBytes = DEFAULT_MAX_BYTES,
  multiple = false,
  disabled = false,
  label,
  className,
  id,
  'aria-describedby': describedBy,
  'aria-invalid': ariaInvalid,
  ...props
}: FileUploadProps) {
  const { t } = useTranslation();
  const inputRef = React.useRef<HTMLInputElement>(null);
  const [dragOver, setDragOver] = React.useState(false);
  const [rejected, setRejected] = React.useState<Array<{ id: string; name: string; size: number; reason: string }>>([]);
  const dragDepth = React.useRef(0);

  const reasonText = (r: FileRejection) =>
    r.code === 'too-large'
      ? t('form.fileUpload.tooLarge', { size: r.size, limit: r.limit })
      : t('form.fileUpload.badType', { types: r.types });

  const handleFiles = (list: FileList | null) => {
    if (!list || disabled) return;
    const files = Array.from(list).slice(0, multiple ? undefined : 1);
    const ok: File[] = [];
    const bad: typeof rejected = [];
    for (const file of files) {
      const rejection = validateFile(file, { accept, maxBytes });
      if (rejection) {
        bad.push({ id: `${file.name}-${file.size}-${Date.now()}`, name: file.name, size: file.size, reason: reasonText(rejection) });
        onFileRejected?.(file, rejection);
      } else {
        ok.push(file);
      }
    }
    setRejected(prev => (multiple ? [...prev, ...bad] : bad));
    if (ok.length) onFilesSelected(ok);
  };

  const open = () => {
    if (!disabled) inputRef.current?.click();
  };

  const rows: Array<UploadItem & { local?: boolean }> = [
    ...items,
    ...rejected.map(r => ({ id: r.id, name: r.name, size: r.size, status: 'error' as const, error: r.reason, local: true })),
  ];
  const showZone = multiple || rows.length === 0;
  const constraints = t('form.fileUpload.constraints', { types: acceptedTypesLabel(accept), size: formatFileSize(maxBytes) });

  return (
    <div data-slot='file-upload' className={cn('grid w-full gap-2', className)} {...props}>
      <input
        ref={inputRef}
        type='file'
        className='sr-only'
        tabIndex={-1}
        aria-hidden='true'
        accept={acceptAttribute(accept)}
        multiple={multiple}
        disabled={disabled}
        onChange={e => {
          handleFiles(e.target.files);
          e.target.value = '';
        }}
      />
      {showZone ? (
        <div
          id={id}
          role='button'
          tabIndex={disabled ? -1 : 0}
          aria-label={`${label ?? t('form.fileUpload.label')}. ${constraints}`}
          aria-describedby={describedBy}
          aria-invalid={ariaInvalid}
          aria-disabled={disabled || undefined}
          data-state={dragOver ? 'DragOver' : 'Empty'}
          onClick={open}
          onKeyDown={e => {
            if (e.key === 'Enter' || e.key === ' ') {
              e.preventDefault();
              open();
            }
          }}
          onDragEnter={e => {
            e.preventDefault();
            dragDepth.current += 1;
            if (!disabled) setDragOver(true);
          }}
          onDragOver={e => e.preventDefault()}
          onDragLeave={() => {
            dragDepth.current = Math.max(0, dragDepth.current - 1);
            if (dragDepth.current === 0) setDragOver(false);
          }}
          onDrop={e => {
            e.preventDefault();
            dragDepth.current = 0;
            setDragOver(false);
            handleFiles(e.dataTransfer.files);
          }}
          className={cn(
            'flex cursor-pointer flex-col items-center gap-2 rounded-md border border-dashed px-4 py-5 text-center outline-none transition-colors focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2',
            dragOver ? 'border-2 border-primary bg-accent' : 'border-input bg-background hover:bg-accent/50',
            ariaInvalid && !dragOver && 'border-destructive',
            disabled && 'cursor-not-allowed opacity-50'
          )}
        >
          <FileUp aria-hidden='true' className={cn('size-6', dragOver ? 'text-primary' : 'text-muted-foreground')} />
          <p className='type-body-strong text-foreground'>
            {dragOver ? t('form.fileUpload.drop') : t(multiple ? 'form.fileUpload.promptMulti' : 'form.fileUpload.prompt')}
          </p>
          <p className='type-caption text-muted-foreground'>{constraints}</p>
        </div>
      ) : null}

      {rows.length ? (
        <ul className='grid gap-2' aria-live='polite'>
          {rows.map(item => (
            <FileRow
              key={item.id}
              item={item}
              onCancel={onCancel}
              onRemove={item.local ? id => setRejected(prev => prev.filter(r => r.id !== id)) : onRemove}
              onRetry={item.local ? () => open() : onRetry}
            />
          ))}
        </ul>
      ) : null}
    </div>
  );
}

FileUpload.displayName = 'FileUpload';

function FileRow({
  item,
  onCancel,
  onRemove,
  onRetry,
}: {
  item: UploadItem;
  onCancel?: (id: string) => void;
  onRemove?: (id: string) => void;
  onRetry?: (id: string) => void;
}) {
  const { t } = useTranslation();
  const error = item.status === 'error';
  const progress = Math.round(item.progress ?? 0);
  const iconButton =
    'inline-flex size-7 shrink-0 items-center justify-center rounded-md text-muted-foreground outline-none hover:bg-accent hover:text-foreground focus-visible:ring-2 focus-visible:ring-ring [&_svg]:size-4';

  const meta =
    item.status === 'uploading'
      ? t('form.fileUpload.uploading', {
          done: formatFileSize((item.size * progress) / 100),
          total: formatFileSize(item.size),
          percent: progress,
        })
      : item.status === 'done'
        ? t('form.fileUpload.done', { size: formatFileSize(item.size) })
        : item.error;

  return (
    <li
      data-state={item.status === 'uploading' ? 'Uploading' : item.status === 'done' ? 'Done' : 'Error'}
      className={cn('grid gap-2 rounded-md border bg-card px-4 py-3', error ? 'border-destructive' : 'border-input')}
    >
      <div className='flex items-center gap-2'>
        {error ? (
          <CircleAlert aria-hidden='true' className='size-5 shrink-0 text-destructive' />
        ) : (
          <FileText aria-hidden='true' className='size-5 shrink-0 text-muted-foreground' />
        )}
        <div className='min-w-0 flex-1'>
          <p className='truncate type-body-strong text-foreground'>{item.name}</p>
          <p className={cn('type-caption', error ? 'text-destructive' : 'text-muted-foreground')}>{meta}</p>
        </div>
        {item.status === 'uploading' && onCancel ? (
          <button type='button' className={iconButton} onClick={() => onCancel(item.id)} aria-label={t('form.fileUpload.cancel', { name: item.name })}>
            <X aria-hidden='true' />
          </button>
        ) : null}
        {item.status === 'done' ? (
          <>
            <CircleCheck aria-hidden='true' className='size-4 shrink-0 text-status-success-fg' />
            {onRemove ? (
              <button type='button' className={iconButton} onClick={() => onRemove(item.id)} aria-label={t('form.fileUpload.remove', { name: item.name })}>
                <X aria-hidden='true' />
              </button>
            ) : null}
          </>
        ) : null}
        {error && onRetry ? (
          <button type='button' className={iconButton} onClick={() => onRetry(item.id)} aria-label={t('form.fileUpload.retry', { name: item.name })}>
            <RefreshCw aria-hidden='true' />
          </button>
        ) : null}
      </div>
      {item.status === 'uploading' ? (
        <Progress value={progress} aria-label={item.name} className='h-1.5 bg-muted' />
      ) : null}
    </li>
  );
}
