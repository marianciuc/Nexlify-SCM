import type { LucideIcon } from 'lucide-react';
import { useTranslation } from 'react-i18next';

import { Button } from '@/components/ui/button';
import { Spinner } from '@/components/ui/spinner';

export interface DrawerActionsProps {
  submitLabel: string;
  submitIcon?: LucideIcon;
  onCancel: () => void;
  /** Submits the drawer's form (`form` attribute) — Enter and the button share one path. */
  formId: string;
  pending?: boolean;
  destructive?: boolean;
}

/** Driver drawer footer (Figma Drawer 16:1459): ghost "Anuluj" + primary 48 px action on the right. */
export function DrawerActions({
  submitLabel,
  submitIcon: Icon,
  onCancel,
  formId,
  pending,
  destructive,
}: DrawerActionsProps) {
  const { t } = useTranslation();
  return (
    <div className='flex items-center justify-end gap-3'>
      <Button type='button' variant='ghost' size='lg' className='h-12 px-5' onClick={onCancel}>
        {t('driver.common.cancel')}
      </Button>
      <Button
        type='submit'
        form={formId}
        size='lg'
        variant={destructive ? 'destructive' : 'default'}
        className='h-12 min-w-0 px-5'
        disabled={pending}
        aria-busy={pending || undefined}
      >
        {pending ? <Spinner aria-hidden /> : Icon ? <Icon aria-hidden /> : null}
        <span className='truncate'>{submitLabel}</span>
      </Button>
    </div>
  );
}
