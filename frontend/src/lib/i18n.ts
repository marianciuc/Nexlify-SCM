import i18n from 'i18next';
import LanguageDetector from 'i18next-browser-languagedetector';
import {initReactI18next} from 'react-i18next';

import {i18nConfig} from './i18n-config';
import {buildResources} from './i18n-resources';

/** Initialise i18next with the statically bundled, merged per-workspace resources. */
export const initI18n = async () => {
    await i18n
        .use(LanguageDetector)
        .use(initReactI18next)
        .init({
            ...i18nConfig,
            resources: buildResources(),
        });

    const syncHtmlLang = (lng: string) => {
        if (typeof document !== 'undefined') document.documentElement.lang = lng;
    };
    syncHtmlLang(i18n.resolvedLanguage ?? i18n.language);
    i18n.on('languageChanged', syncHtmlLang);

    return i18n;
};

export default i18n;
