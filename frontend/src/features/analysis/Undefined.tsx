import { useTranslation } from 'react-i18next';

import { DASH } from './analysis-format';

/**
 * An undefined number: the dash with the reason as its hint (`title`, and read out by screen readers). `reason` is the
 * code the API sent next to the null (`wapeReason`, `maseReason`, …); a code without copy gets the generic hint, the
 * code itself is never shown.
 */
export function Undefined({ reason }: { reason?: string | null }) {
  const { t } = useTranslation();
  const hint = t(`analysis.reasons.${reason ?? 'generic'}`, { defaultValue: t('analysis.reasons.generic') });
  return (
    <span title={hint} aria-label={`${DASH} ${hint}`}>
      {DASH}
    </span>
  );
}
