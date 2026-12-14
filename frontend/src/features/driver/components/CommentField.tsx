import { useTranslation } from 'react-i18next';

import { Field } from '@/components/forms/FormField';
import { Textarea } from '@/components/ui/textarea';

const MAX = 500;

/** "Komentarz" textarea with the Figma `n / 500` counter (DLG-502/505/506). */
export function CommentField({
  value,
  onChange,
  placeholder,
}: {
  value: string;
  onChange: (v: string) => void;
  placeholder?: string;
}) {
  const { t } = useTranslation();
  return (
    <div className='relative'>
      <Field label={t('driver.common.comment')}>
        <Textarea
          rows={3}
          maxLength={MAX}
          value={value}
          placeholder={placeholder}
          onChange={e => onChange(e.target.value)}
          className='min-h-[72px] resize-none pb-6 text-base'
        />
      </Field>
      <span
        aria-hidden
        className='type-caption pointer-events-none absolute right-3 bottom-1.5 text-muted-foreground'
      >
        {value.length} / {MAX}
      </span>
    </div>
  );
}
