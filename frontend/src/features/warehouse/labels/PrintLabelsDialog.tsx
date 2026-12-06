import { Download, ExternalLink, Printer } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { isApiError } from '@/api/http';
import {
  LABEL_FORMATS,
  MAX_LABELS,
  useLabelsMutation,
  type LabelFormat,
  type LabelRequest,
  type LabelsPer,
} from '@/api/warehouse/labels';
import { InfoNote } from '@/components/feedback/Notice';
import { Field } from '@/components/forms/FormField';
import { FormDialog } from '@/components/overlays/FormDialog';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { RadioGroup, RadioGroupItem } from '@/components/ui/radio-group';
import { formatNumber } from '@/lib/format';

import { useWarehouseError } from '../shared/errors';

/** What the labels are printed for. Several items are printed with the same number of copies each. */
export type LabelSubject =
  | { kind: 'products'; items: Array<{ productId: string; name: string }> }
  | { kind: 'document'; documentId: string; number: string }
  | { kind: 'locations'; items: Array<{ locationId: string; name: string }> }
  | { kind: 'batches'; items: Array<{ batchId: string; name: string }> };

export interface PrintLabelsDialogProps {
  subject: LabelSubject;
  open: boolean;
  onOpenChange: (open: boolean) => void;
}

const FILE_NAME: Record<LabelSubject['kind'], string> = {
  products: 'etykiety-produkty.pdf',
  document: 'etykiety-produkty.pdf',
  locations: 'etykiety-lokalizacje.pdf',
  batches: 'etykiety-partie.pdf',
};

function toRequest(
  subject: LabelSubject,
  format: LabelFormat,
  copies: number,
  per: LabelsPer
): LabelRequest {
  switch (subject.kind) {
    case 'document':
      return { kind: 'productsOfDocument', format, documentId: subject.documentId, per };
    case 'products':
      return { kind: 'products', format, items: subject.items.map(i => ({ productId: i.productId, copies })) };
    case 'locations':
      return { kind: 'locations', format, items: subject.items.map(i => ({ locationId: i.locationId, copies })) };
    case 'batches':
      return { kind: 'batches', format, items: subject.items.map(i => ({ batchId: i.batchId, copies })) };
  }
}

/**
 * DLG-324 Drukuj etykiety: format of the sheet, number of copies (or, for a posted PZ, one label per line or per
 * unit) and the PDF itself. The PDF opens in a new tab and stays available here to open or download again; the
 * server's 400 (more than 2 000 labels, a document that is not a posted PZ) is shown with its own message.
 */
export function PrintLabelsDialog({ subject, open, onOpenChange }: PrintLabelsDialogProps) {
  const { t } = useTranslation();
  const mutation = useLabelsMutation();
  const toError = useWarehouseError();
  const [format, setFormat] = React.useState<LabelFormat>('A4_3X7');
  const [copiesText, setCopiesText] = React.useState('1');
  const [per, setPer] = React.useState<LabelsPer>('LINE');
  const [result, setResult] = React.useState<{ url: string; fileName: string } | null>(null);

  const dropResult = React.useCallback(() => {
    setResult(current => {
      if (current) URL.revokeObjectURL(current.url);
      return null;
    });
  }, []);

  // the blob URL lives only while the dialog is open (and is released with the component)
  React.useEffect(() => {
    if (!open) dropResult();
  }, [open, dropResult]);
  const resultRef = React.useRef(result);
  resultRef.current = result;
  React.useEffect(
    () => () => {
      if (resultRef.current) URL.revokeObjectURL(resultRef.current.url);
    },
    []
  );

  React.useEffect(() => {
    if (!open) return;
    setFormat('A4_3X7');
    setCopiesText('1');
    setPer('LINE');
    dropResult();
    mutation.reset();
    // eslint-disable-next-line react-hooks/exhaustive-deps -- reset only when the dialog opens
  }, [open]);

  const copies = /^\d+$/.test(copiesText.trim()) ? Number(copiesText.trim()) : null;
  const count = subject.kind === 'document' ? null : copies === null ? null : copies * subject.items.length;
  const copiesError =
    subject.kind === 'document'
      ? undefined
      : copies === null || copies < 1
        ? t('warehouse.labels.copiesInvalid')
        : count !== null && count > MAX_LABELS
          ? t('warehouse.labels.tooMany', { max: formatNumber(MAX_LABELS), total: formatNumber(count) })
          : undefined;

  const submit = () => {
    if (copiesError) return;
    mutation.mutate(toRequest(subject, format, copies ?? 1, per), {
      onSuccess: blob => {
        dropResult();
        const url = URL.createObjectURL(blob);
        setResult({ url, fileName: FILE_NAME[subject.kind] });
        // may be blocked by the browser: the links below stay
        window.open(url, '_blank', 'noopener');
      },
    });
  };

  // 400 / 404 of the label endpoints carry their own message (the limit, "only a posted PZ"): show it, not the generic text
  const error = (() => {
    if (!mutation.error) return null;
    if (isApiError(mutation.error) && (mutation.error.status === 400 || mutation.error.status === 404)) {
      return {
        title: t('warehouse.labels.failed'),
        description: mutation.error.detail || mutation.error.code,
      };
    }
    return toError(mutation.error);
  })();

  const description =
    subject.kind === 'document'
      ? t('warehouse.labels.descriptionDocument', { number: subject.number })
      : t('warehouse.labels.description', { count: subject.items.length, first: subject.items[0]?.name ?? '' });

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      title={t('warehouse.labels.title')}
      description={description}
      submitLabel={
        <>
          <Printer aria-hidden />
          {t('warehouse.labels.submit')}
        </>
      }
      onSubmit={submit}
      submitting={mutation.isPending}
      submitDisabled={Boolean(copiesError)}
      error={error}
    >
      <fieldset className='grid gap-2'>
        <legend className='type-body-strong mb-1 text-foreground'>{t('warehouse.labels.format')}</legend>
        <RadioGroup
          value={format}
          onValueChange={value => setFormat(value as LabelFormat)}
          aria-label={t('warehouse.labels.format')}
        >
          {LABEL_FORMATS.map(value => (
            <div key={value} className='flex items-start gap-2'>
              <RadioGroupItem value={value} id={`labels-format-${value}`} className='mt-1' />
              <Label htmlFor={`labels-format-${value}`} className='type-body flex flex-col gap-0.5 font-normal'>
                <span className='type-body-strong'>{t(`warehouse.labels.formats.${value}.name`)}</span>
                <span className='type-caption text-muted-foreground'>
                  {t(`warehouse.labels.formats.${value}.hint`)}
                </span>
              </Label>
            </div>
          ))}
        </RadioGroup>
      </fieldset>

      {subject.kind === 'document' ? (
        <fieldset className='grid gap-2'>
          <legend className='type-body-strong mb-1 text-foreground'>{t('warehouse.labels.per')}</legend>
          <RadioGroup value={per} onValueChange={value => setPer(value as LabelsPer)} aria-label={t('warehouse.labels.per')}>
            {(['LINE', 'UNIT'] as const).map(value => (
              <div key={value} className='flex items-center gap-2'>
                <RadioGroupItem value={value} id={`labels-per-${value}`} />
                <Label htmlFor={`labels-per-${value}`} className='type-body font-normal'>
                  {t(`warehouse.labels.perOptions.${value}`)}
                </Label>
              </div>
            ))}
          </RadioGroup>
        </fieldset>
      ) : (
        <Field
          label={t('warehouse.labels.copies')}
          hint={
            subject.items.length > 1
              ? t('warehouse.labels.copiesHintMany', { count: subject.items.length })
              : t('warehouse.labels.copiesHint', { max: formatNumber(MAX_LABELS) })
          }
          error={copiesError}
        >
          <Input
            inputMode='numeric'
            value={copiesText}
            onChange={e => setCopiesText(e.target.value)}
            aria-invalid={Boolean(copiesError)}
          />
        </Field>
      )}

      {result ? (
        <InfoNote icon={Printer} iconClassName='mt-0' className='items-center'>
          <span className='flex flex-wrap items-center gap-x-3 gap-y-1'>
            <span>{t('warehouse.labels.ready')}</span>
            <a
              href={result.url}
              target='_blank'
              rel="noopener noreferrer"
              className='inline-flex items-center gap-1 text-primary hover:underline'
            >
              <ExternalLink aria-hidden className='size-4' />
              {t('warehouse.labels.open')}
            </a>
            <a
              href={result.url}
              download={result.fileName}
              className='inline-flex items-center gap-1 text-primary hover:underline'
            >
              <Download aria-hidden className='size-4' />
              {t('warehouse.labels.download')}
            </a>
          </span>
        </InfoNote>
      ) : null}
    </FormDialog>
  );
}
