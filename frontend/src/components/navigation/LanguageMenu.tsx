import { Check, Languages } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { Button } from '@/components/ui/button';
import { DropdownMenu, DropdownMenuContent, DropdownMenuItem, DropdownMenuTrigger } from '@/components/ui/dropdown-menu';
import { useLocale } from '@/hooks/useLocale';
import { LOCALE_NAMES, SUPPORTED_LOCALES } from '@/types/generated-locale';

export interface LanguageMenuProps {
  /** `icon` (topbar IconButton · languages) or `label` ("PL / EN" button on SCR-001). */
  variant?: 'icon' | 'label';
  className?: string;
}

/** Interface language switch (84 SCR-001.03, global "Przełącznik języka pl/en"). */
export function LanguageMenu({ variant = 'icon', className }: LanguageMenuProps) {
  const { t } = useTranslation();
  const { locale, setLocale } = useLocale();
  const aria = t('shell.topbar.language', { name: LOCALE_NAMES[locale] });
  return (
    <DropdownMenu>
      <DropdownMenuTrigger asChild>
        {variant === 'icon' ? (
          <Button variant='ghost' size='icon' aria-label={aria} className={className}>
            <Languages aria-hidden />
          </Button>
        ) : (
          <Button variant='ghost' aria-label={aria} className={className}>
            <Languages aria-hidden />
            PL / EN
          </Button>
        )}
      </DropdownMenuTrigger>
      <DropdownMenuContent align='end' className='min-w-40'>
        {SUPPORTED_LOCALES.map((code) => (
          <DropdownMenuItem key={code} onSelect={() => setLocale(code)} className='gap-2'>
            <span className='flex-1'>{LOCALE_NAMES[code]}</span>
            <span className='type-mono text-muted-foreground uppercase'>{code}</span>
            {code === locale ? <Check aria-hidden className='size-4 text-primary' /> : null}
          </DropdownMenuItem>
        ))}
      </DropdownMenuContent>
    </DropdownMenu>
  );
}
