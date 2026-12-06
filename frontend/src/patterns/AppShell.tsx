import { Outlet, useNavigate, useRouterState } from '@tanstack/react-router';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useCompanyStatusQuery } from '@/api/account';
import { AppSidebar } from '@/components/app-sidebar';
import { SessionTimeoutProvider } from '@/components/auth/SessionTimeoutProvider';
import { Topbar } from '@/components/navigation/Topbar';
import { CompanyStatusBanner, useCompanyBannerVisible } from '@/components/shell/CompanyStatusBanner';
import { rememberWorkspace } from '@/components/shell/session-helpers';
import { SidebarInset, SidebarProvider } from '@/components/ui/sidebar';
import { ROLE_BY_CODE, canOpenPath, findScreen, useAccessSubject, type WorkspaceId } from '@/lib/access';

import { StateFrame } from './StateFrame';

/** Tablet (≤ 1024) starts with the collapsed sidebar (Figma Sidebar description). */
const TABLET_QUERY = '(max-width: 1024px)';

function useSidebarOpenState() {
  const [open, setOpen] = React.useState(() => (typeof window === 'undefined' ? true : !window.matchMedia(TABLET_QUERY).matches));
  React.useEffect(() => {
    const media = window.matchMedia(TABLET_QUERY);
    const onChange = () => setOpen(!media.matches);
    media.addEventListener('change', onChange);
    return () => media.removeEventListener('change', onChange);
  }, []);
  return [open, setOpen] as const;
}

export interface AppShellProps {
  /** Workspace whose sidebar, marker and first breadcrumb are shown. */
  workspace: WorkspaceId;
  /** Accessible name of the topbar banner landmark. */
  bannerAriaLabel?: string;
  /** Content instead of the router Outlet (404 / error screens rendered inside the shell). */
  children?: React.ReactNode;
}

/** The screen the user may not open → SCR-010 inside the shell (82 §3: "prямой переход → SCR-010"). */
function ScreenAccessGate({ children }: { children: React.ReactNode }) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const subject = useAccessSubject();
  const location = useRouterState({ select: (s) => s.location });
  if (canOpenPath(subject, location.pathname, location.search as Record<string, unknown>)) return <>{children}</>;
  const screen = findScreen(location.pathname, location.search as Record<string, unknown>);
  const role = screen?.roles[0];
  return (
    <StateFrame
      type='noPermission'
      title={t('shell.states.noPermissionTitle')}
      requiredRole={role ? t(`shell.roles.long.${role}`, { defaultValue: ROLE_BY_CODE[role] }) : undefined}
      permissionHint={t('shell.states.whoGrantsText')}
      onBack={() => void navigate({ to: '/workspace' })}
    />
  );
}

/**
 * PAT-01 / SCR-009 Szkielet aplikacji: Sidebar 256 (64 collapsed) + main [Topbar 56 + content 32/28 px
 * padding]. Company status banner (NOT_VERIFIED / PENDING / REVERIFICATION_DUE / BLOCKED), skip-link,
 * idle-session dialog (DLG-001). Used by every desktop workspace layout route.
 */
export function AppShell({ workspace, bannerAriaLabel, children }: AppShellProps) {
  const { t } = useTranslation();
  const [open, setOpen] = useSidebarOpenState();
  const subject = useAccessSubject();
  const company = useCompanyStatusQuery();
  const bannerVisible = useCompanyBannerVisible(company.data?.status);

  React.useEffect(() => rememberWorkspace(workspace), [workspace]);

  const verificationHref = canOpenPath(subject, '/company/verification') ? '/company/verification' : null;

  return (
    <SessionTimeoutProvider>
      <SidebarProvider
        open={open}
        onOpenChange={setOpen}
        style={{ '--sidebar-width': '16rem', '--sidebar-width-icon': '4rem' } as React.CSSProperties}
      >
        <a href='#main-content' className='skip-to-content'>
          {t('header.skipToContent')}
        </a>
        <AppSidebar workspace={workspace} />
        <SidebarInset className='min-w-0 overflow-x-clip'>
          <Topbar workspace={workspace} ariaLabel={bannerAriaLabel} />
          <main id='main-content' tabIndex={-1} className='flex min-w-0 flex-1 flex-col gap-6 overflow-x-clip px-4 py-5 outline-none md:px-8 md:py-7'>
            {company.data && bannerVisible ? (
              <CompanyStatusBanner
                status={company.data.status}
                reverificationDueAt={company.data.reverificationDueAt}
                verificationHref={verificationHref}
              />
            ) : null}
            <ScreenAccessGate>{children ?? <Outlet />}</ScreenAccessGate>
          </main>
        </SidebarInset>
      </SidebarProvider>
    </SessionTimeoutProvider>
  );
}
AppShell.displayName = 'AppShell';
