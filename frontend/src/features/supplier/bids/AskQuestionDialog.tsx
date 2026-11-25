import { Eye } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useAskRfqQuestionMutation, type SellerRfq } from '@/api/rfq';
import { InfoNote } from '@/components/feedback/Notice';
import { CountedTextarea } from '@/components/forms/CountedTextarea';
import { Field } from '@/components/forms/FormField';
import { FormDialog } from '@/components/overlays/FormDialog';
import { toast } from '@/components/overlays/toast';
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from '@/components/ui/select';


const ALL = '__all__';

/** DLG-211 Pytanie do kupującego (84 DLG-211.01 Wyślij pytanie → toast, .02 Anuluj). */
export function AskQuestionDialog({ rfq, open, onOpenChange }: { rfq: SellerRfq; open: boolean; onOpenChange: (open: boolean) => void }) {
  const { t } = useTranslation();
  const ask = useAskRfqQuestionMutation(rfq.id);
  const [lineId, setLineId] = React.useState<string>(ALL);
  const [text, setText] = React.useState('');
  const [touched, setTouched] = React.useState(false);

  React.useEffect(() => {
    if (open) {
      setLineId(ALL);
      setText('');
      setTouched(false);
    }
  }, [open]);

  const error = touched && !text.trim() ? t('supplier.sales.ask.required') : undefined;

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      title={t('supplier.sales.ask.title')}
      description={`${rfq.number} · ${rfq.title}`}
      submitLabel={t('supplier.sales.ask.submit')}
      submitting={ask.isPending}
      error={ask.error ? { title: t('supplier.sales.common.errorTitle'), description: t('supplier.sales.errors.generic') } : null}
      onSubmit={(event) => {
        event.preventDefault();
        setTouched(true);
        if (!text.trim()) return;
        ask.mutate(
          { text: text.trim(), lineId: lineId === ALL ? null : lineId },
          {
            onSuccess: () => {
              toast.success(t('supplier.sales.ask.sent'));
              onOpenChange(false);
            },
          },
        );
      }}
    >
      <Field label={t('supplier.sales.ask.line')}>
        <Select value={lineId} onValueChange={setLineId}>
          <SelectTrigger className='w-full sm:w-60'>
            <SelectValue />
          </SelectTrigger>
          <SelectContent>
            <SelectItem value={ALL}>{t('supplier.sales.ask.lineAll')}</SelectItem>
            {rfq.lines.map((line) => (
              <SelectItem key={line.id} value={line.id}>
                {line.name}
              </SelectItem>
            ))}
          </SelectContent>
        </Select>
      </Field>
      <Field label={t('supplier.sales.ask.question')} required error={error}>
        <CountedTextarea
          maxLength={500}
          value={text}
          placeholder={t('supplier.sales.ask.placeholder')}
          onChange={(event) => setText(event.target.value)}
          onBlur={() => setTouched(true)}
        />
      </Field>
      <InfoNote icon={Eye}>{t('supplier.sales.ask.note')}</InfoNote>
    </FormDialog>
  );
}
