import { createFileRoute, Link } from '@tanstack/react-router';
import { CircleAlert, Info, Lock, RefreshCw } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { fixturesEnabled } from '@/api/fixtures-mode';
import { InfoNote } from '@/components/feedback/Notice';
import { Alert, AlertDescription, AlertTitle } from '@/components/ui/alert';
import { Button } from '@/components/ui/button';
import { buttonVariants } from '@/components/ui/button-variants';
import { Spinner } from '@/components/ui/spinner';
import { clientReference } from '@/lib/client-ref';
import { formatDateTime } from '@/lib/format';
import { AuthLayout } from '@/patterns/AuthLayout';
import useAuthStore from '@/service/auth/auth-store';

type LoginSearch = { error?: 'unavailable' };

export const Route = createFileRoute('/auth/login')({
  validateSearch: (search: Record<string, unknown>): LoginSearch =>
    search.error === 'unavailable' ? { error: 'unavailable' } : {},
  component: LoginRedirectPage,
});

type Phase = 'redirecting' | 'unavailable' | 'demo';

/** Is the Keycloak realm reachable? (OIDC discovery document, 4 s timeout.) */
async function keycloakReachable(loginUrl: string): Promise<boolean> {
  const url = new URL(loginUrl);
  const realm = url.pathname.split('/protocol/')[0];
  const controller = new AbortController();
  const timer = window.setTimeout(() => controller.abort(), 4000);
  try {
    const response = await fetch(`${url.origin}${realm}/.well-known/openid-configuration`, { signal: controller.signal });
    return response.ok;
  } catch {
    return false;
  } finally {
    window.clearTimeout(timer);
  }
}

/**
 * SCR-002 Przekierowanie do logowania: starts the Keycloak (OIDC) sign-in and is visible only while
 * redirecting or when the login service is down (X1). In fixture/demo mode it does not leave the SPA —
 * the demo personas (DemoRoleBar) sign in instead.
 */
function LoginRedirectPage() {
  const { t } = useTranslation();
  const search = Route.useSearch();
  const getLoginUrl = useAuthStore((state) => state.getKeycloakLoginUrl);
  const [phase, setPhase] = React.useState<Phase>(() =>
    search.error === 'unavailable' ? 'unavailable' : fixturesEnabled() ? 'demo' : 'redirecting'
  );
  const [failure, setFailure] = React.useState(() => ({ id: clientReference(), at: new Date() }));

  const start = React.useCallback(async () => {
    setPhase('redirecting');
    const url = await getLoginUrl();
    if (await keycloakReachable(url)) {
      // `url` carries a fresh random `state` and, unless VITE_SSO_PKCE=false, an S256 `code_challenge` (auth-store).
      window.location.assign(url);
      return;
    }
    setFailure({ id: clientReference(), at: new Date() });
    setPhase('unavailable');
  }, [getLoginUrl]);

  // StrictMode (dev) mounts effects twice: a second start() would overwrite the stored `state` / PKCE verifier while
  // the first redirect may already be leaving with the old pair → the callback fails as "session expired".
  const autoStarted = React.useRef(false);
  React.useEffect(() => {
    if (autoStarted.current) return;
    autoStarted.current = true;
    if (phase === 'redirecting') void start();
    // Only on mount: retries go through the button.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  return (
    <AuthLayout
      title={t('auth.redirect.title')}
      footnote={
        phase === 'unavailable' ? (
          t('auth.redirect.errorId', { id: failure.id, time: formatDateTime(failure.at) })
        ) : (
          <>
            {t('auth.redirect.noAccount')}{' '}
            <Link to='/auth/register' className='font-medium text-primary underline-offset-4 hover:underline'>
              {t('auth.redirect.registerLink')}
            </Link>
          </>
        )
      }
    >
      {phase === 'unavailable' ? (
        <Alert tone='danger'>
          <CircleAlert aria-hidden />
          <AlertTitle className='line-clamp-none'>{t('auth.redirect.unavailableTitle')}</AlertTitle>
          <AlertDescription>{t('auth.redirect.unavailableText')}</AlertDescription>
        </Alert>
      ) : null}
      {phase === 'demo' ? (
        <Alert tone='info'>
          <Info aria-hidden />
          <AlertTitle className='line-clamp-none'>{t('auth.redirect.demoTitle')}</AlertTitle>
          <AlertDescription>{t('auth.redirect.demoText')}</AlertDescription>
        </Alert>
      ) : null}
      {phase === 'redirecting' ? (
        <p role='status' className='type-body flex items-center gap-2 text-muted-foreground'>
          <Spinner aria-hidden />
          {t('auth.redirect.redirecting')}
        </p>
      ) : null}

      <InfoNote icon={Lock}>{t('auth.redirect.note')}</InfoNote>

      <div className='flex flex-wrap items-center justify-end gap-2'>
        <Link to='/' className={buttonVariants({ variant: 'ghost' })}>
          {t('auth.redirect.home')}
        </Link>
        {phase === 'demo' ? (
          <Button onClick={() => void start()}>{t('auth.redirect.continue')}</Button>
        ) : (
          <Button onClick={() => void start()} loading={phase === 'redirecting'}>
            <RefreshCw aria-hidden />
            {t('auth.redirect.retry')}
          </Button>
        )}
      </div>
    </AuthLayout>
  );
}
