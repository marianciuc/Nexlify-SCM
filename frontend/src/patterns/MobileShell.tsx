import { Outlet } from '@tanstack/react-router';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { MobileBottomBar } from '@/components/navigation/MobileBottomBar';
import { MobileHeader } from '@/components/navigation/MobileHeader';
import { displayName } from '@/components/shell/session-helpers';
import useAuthStore from '@/service/auth/auth-store';

interface MobileShellContextValue {
  offline: boolean;
  register: () => () => void;
}

const MobileShellContext = React.createContext<MobileShellContextValue | null>(null);

/** Browser network state (Figma MobileHeader Network=Online/Offline). */
export function useOnlineStatus(): boolean {
  const [online, setOnline] = React.useState(() => (typeof navigator === 'undefined' ? true : navigator.onLine));
  React.useEffect(() => {
    const up = () => setOnline(true);
    const down = () => setOnline(false);
    window.addEventListener('online', up);
    window.addEventListener('offline', down);
    return () => {
      window.removeEventListener('online', up);
      window.removeEventListener('offline', down);
    };
  }, []);
  return online;
}

/** Offline flag of the surrounding MobileShell (false outside it). */
export function useMobileShellOffline(): boolean {
  return React.useContext(MobileShellContext)?.offline ?? false;
}

export interface MobileShellProps {
  /** Header title when the screen does not render its own {@link MobilePage}. */
  defaultTitle?: React.ReactNode;
  /** Content instead of the router Outlet. */
  children?: React.ReactNode;
}

/**
 * PAT-08 Driver mobile shell (27:3244): 390-wide column (centred on larger screens), no sidebar.
 * Screens render {@link MobilePage} for their header (← title · subtitle · Offline · ⋮) and the 72 px
 * bottom action bar; otherwise a default header with the workspace title is shown.
 */
export function MobileShell({ defaultTitle, children }: MobileShellProps) {
  const { t } = useTranslation();
  const online = useOnlineStatus();
  const user = useAuthStore((state) => state.userData);
  const [pages, setPages] = React.useState(0);
  const register = React.useCallback(() => {
    setPages((n) => n + 1);
    return () => setPages((n) => n - 1);
  }, []);
  const value = React.useMemo(() => ({ offline: !online, register }), [online, register]);

  return (
    <MobileShellContext.Provider value={value}>
      <a href='#main-content' className='skip-to-content'>
        {t('header.skipToContent')}
      </a>
      <div className='min-h-dvh bg-muted'>
        <div
          data-slot='mobile-shell'
          className='mx-auto flex min-h-dvh w-full max-w-[480px] flex-col bg-background sm:border-x sm:border-border'
        >
          {pages === 0 ? (
            <MobileHeader title={defaultTitle ?? t('workspace.driver.title')} subtitle={displayName(user)} offline={!online} />
          ) : null}
          {pages === 0 ? (
            <main id='main-content' tabIndex={-1} className='flex flex-1 flex-col gap-4 p-4 outline-none'>
              {children ?? <Outlet />}
            </main>
          ) : (
            (children ?? <Outlet />)
          )}
        </div>
      </div>
    </MobileShellContext.Provider>
  );
}
MobileShell.displayName = 'MobileShell';

export interface MobilePageProps {
  title: React.ReactNode;
  subtitle?: React.ReactNode;
  onBack?: () => void;
  /** Header actions instead of the ⋮ user menu. */
  headerActions?: React.ReactNode;
  /** Strip under the header (OfflineBanner). */
  banner?: React.ReactNode;
  /** Primary bottom action (Figma MobileBottomBar Single); with `bottomSecondary` → Split. */
  bottomAction?: React.ReactNode;
  bottomSecondary?: React.ReactNode;
  children: React.ReactNode;
}

/** One driver screen inside {@link MobileShell}: header + scrolling content + optional bottom bar. */
export function MobilePage({ title, subtitle, onBack, headerActions, banner, bottomAction, bottomSecondary, children }: MobilePageProps) {
  const ctx = React.useContext(MobileShellContext);
  const online = useOnlineStatus();
  React.useEffect(() => ctx?.register(), [ctx]);
  return (
    <>
      <MobileHeader title={title} subtitle={subtitle} onBack={onBack} offline={ctx ? ctx.offline : !online} actions={headerActions} />
      {banner}
      <main id='main-content' tabIndex={-1} className='flex flex-1 flex-col gap-4 p-4 outline-none'>
        {children}
      </main>
      {bottomAction ? <MobileBottomBar secondary={bottomSecondary}>{bottomAction}</MobileBottomBar> : null}
    </>
  );
}
MobilePage.displayName = 'MobilePage';
