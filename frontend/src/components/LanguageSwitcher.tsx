import { Globe } from 'lucide-react';
import React from 'react';

import { useLocale } from '../hooks/useLocale';
import { LOCALE_NAMES, SUPPORTED_LOCALES, type Locale } from '../types/generated-locale';

import { Button } from './ui/button';
import {
    DropdownMenu,
    DropdownMenuContent,
    DropdownMenuItem,
    DropdownMenuTrigger,
} from './ui/dropdown-menu';

export const LanguageSwitcher: React.FC<{ className?: string }> = ({ className }) => {
    const { t, locale, setLocale } = useLocale();

    const handleLocaleChange = (newLocale: Locale) => {
        setLocale(newLocale);
    };

    const shortCode = locale ? locale.toUpperCase() : 'PL';

    return (
        <DropdownMenu>
            <DropdownMenuTrigger asChild>
                <Button
                    variant="ghost"
                    size="sm"
                    className={`h-9 px-2 gap-1.5 type-caption-strong text-foreground transition-colors ${className || ''}`}
                    aria-label={t('header.languageCurrent', { name: LOCALE_NAMES[locale] ?? shortCode })}
                >
                    <Globe className="h-4 w-4 text-muted-foreground" />
                    <span className="font-semibold">{shortCode}</span>
                </Button>
            </DropdownMenuTrigger>
            <DropdownMenuContent align="end" className="min-w-40">
                {SUPPORTED_LOCALES.map((supportedLocale) => (
                    <DropdownMenuItem
                        key={supportedLocale}
                        onClick={() => handleLocaleChange(supportedLocale)}
                        className={`cursor-pointer ${
                            locale === supportedLocale
                                ? 'font-semibold text-primary bg-accent'
                                : ''
                        }`}
                    >
                        <span>{LOCALE_NAMES[supportedLocale]}</span>
                        <span className="ml-auto type-mono text-muted-foreground uppercase">
                            {supportedLocale}
                        </span>
                    </DropdownMenuItem>
                ))}
            </DropdownMenuContent>
        </DropdownMenu>
    );
};

export default LanguageSwitcher;