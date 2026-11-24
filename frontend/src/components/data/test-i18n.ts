/** Test helper: initialise i18next with the real merged locale files in Polish (no language detector). */
import i18n from 'i18next';
import { initReactI18next } from 'react-i18next';

import { buildResources } from '@/lib/i18n-resources';

export async function initTestI18n(lng: 'pl' | 'en' = 'pl') {
  if (!i18n.isInitialized) {
    await i18n.use(initReactI18next).init({
      lng,
      fallbackLng: 'pl',
      resources: buildResources(),
      interpolation: { escapeValue: false },
    });
  } else if (i18n.language !== lng) {
    await i18n.changeLanguage(lng);
  }
  return i18n;
}
