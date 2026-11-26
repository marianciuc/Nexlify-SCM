import { useNavigate } from '@tanstack/react-router';
import * as React from 'react';

import { SessionExpiryDialog } from '@/components/shell/SessionExpiryDialog';
import { useSessionTimeout } from '@/hooks/useSessionTimeout';
import useAuthStore from '@/service/auth/auth-store';

const TIMEOUT_MINUTES = 30;
const WARNING_MINUTES = 5;

/**
 * Idle session guard of the shell: after 25 min without activity DLG-001 counts down the last 5 min.
 * "Przedłuż sesję" refreshes the token; "Wyloguj" / timeout → SCR-001 (84 DLG-001.02).
 */
export function SessionTimeoutProvider({ children }: { children: React.ReactNode }) {
  const navigate = useNavigate();
  const [warningSince, setWarningSince] = React.useState<number | null>(null);
  const [now, setNow] = React.useState(() => Date.now());
  const [extending, setExtending] = React.useState(false);

  const onWarning = React.useCallback(() => setWarningSince(Date.now()), []);
  const onTimeout = React.useCallback(() => {
    setWarningSince(null);
    // Idle timeout ends the session exactly like "Wyloguj" (server logout + local tokens cleared).
    // Leave the protected route first: clearing the session on it would make the guard start a new sign-in.
    void navigate({ to: '/' }).finally(() => useAuthStore.getState().logout());
  }, [navigate]);

  const { resetTimer } = useSessionTimeout({ timeoutMinutes: TIMEOUT_MINUTES, warningMinutes: WARNING_MINUTES, onWarning, onTimeout });

  React.useEffect(() => {
    if (warningSince === null) return;
    const id = window.setInterval(() => setNow(Date.now()), 1000);
    return () => window.clearInterval(id);
  }, [warningSince]);

  const total = WARNING_MINUTES * 60;
  const secondsLeft = warningSince === null ? total : total - (now - warningSince) / 1000;

  const extend = async () => {
    setExtending(true);
    try {
      await useAuthStore.getState().refreshToken();
    } finally {
      setExtending(false);
      setWarningSince(null);
      resetTimer();
    }
  };

  const logout = () => {
    setWarningSince(null);
    void navigate({ to: '/' }).finally(() => useAuthStore.getState().logout());
  };

  return (
    <>
      {children}
      <SessionExpiryDialog
        open={warningSince !== null}
        secondsLeft={secondsLeft}
        totalSeconds={total}
        onExtend={() => void extend()}
        onLogout={logout}
        extending={extending}
      />
    </>
  );
}
