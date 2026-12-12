import { Outlet } from '@tanstack/react-router';

import type { WorkspaceId } from '@/lib/access';
import { AppShell } from '@/patterns/AppShell';

import { CarrierBanner, useCarrierBannerText } from './CarrierBanner';

/** Shell of `/logistics` and `/transport`: the carrier banner above the screens, its text as the topbar landmark name. */
export function CarrierWorkspaceLayout({ workspace, fallbackLabel }: { workspace: WorkspaceId; fallbackLabel: string }) {
  const text = useCarrierBannerText();
  return (
    <AppShell workspace={workspace} bannerAriaLabel={text ?? fallbackLabel}>
      <CarrierBanner />
      <Outlet />
    </AppShell>
  );
}
