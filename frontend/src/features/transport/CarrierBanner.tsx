import { useTranslation } from 'react-i18next';

import { useCarrierScope } from '@/api/logistics/scope';
import useAuthStore from '@/service/auth/auth-store';

/**
 * Text of the carrier banner: "Panel logistyki platformy" for the platform fleet, "Transport własny — {firma}" for a
 * partner. The partner name is the carrier's pickup-point name, else the session's company name. Null while unknown.
 */
export function useCarrierBannerText(): string | null {
  const { t } = useTranslation();
  const scope = useCarrierScope();
  const sessionCompany = useAuthStore((state) => state.userData?.companyName);
  if (!scope.data) return null;
  if (scope.data.kind === 'PLATFORM') return t('transport.banner.platform');
  const company = scope.data.companyName ?? sessionCompany;
  return company ? t('transport.banner.partner', { company }) : t('transport.banner.partnerAnonymous');
}

/** Strip above the logistics / transport screens: whose fleet the user is looking at. */
export function CarrierBanner() {
  const text = useCarrierBannerText();
  if (!text) return null;
  return (
    <p data-testid='carrier-banner' className='type-caption font-medium text-muted-foreground'>
      {text}
    </p>
  );
}
CarrierBanner.displayName = 'CarrierBanner';
