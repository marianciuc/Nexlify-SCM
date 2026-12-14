import {useTranslation} from 'react-i18next';

import {DEFAULT_LOCALE, SUPPORTED_LOCALES, type Locale, type TranslationPath} from '../types/generated-locale';

// Типизированный хук для переводов
export const useLocale = () => {
    const {t: originalT, i18n} = useTranslation();

    // Типизированная функция перевода
    const t = (key: TranslationPath, options?: Record<string, unknown>) => {
        return originalT(key, options);
    };

    // Функция для смены языка
    const setLocale = (locale: Locale) => {
        i18n.changeLanguage(locale);
    };

    // Текущая локаль (resolved: 'pl-PL' -> 'pl'; неизвестная -> pl)
    const resolved = (i18n.resolvedLanguage ?? i18n.language ?? DEFAULT_LOCALE).split('-')[0] as Locale;
    const locale: Locale = SUPPORTED_LOCALES.includes(resolved) ? resolved : DEFAULT_LOCALE;

    // Состояние загрузки
    const isLoading = !i18n.isInitialized;

    return {
        t,
        locale,
        setLocale,
        isLoading,
    };
};

// Хук для получения доступных языков
export const useAvailableLocales = () => {
    const {i18n} = useTranslation();
    const supportedLngs = i18n.options.supportedLngs;

    if (!supportedLngs || !Array.isArray(supportedLngs)) {
        return [];
    }

    return supportedLngs.filter((lng: string) => lng !== 'cimode') as Locale[];
};
