import { createFileRoute, Link } from '@tanstack/react-router';
import { CircleAlert, Info, Lock, RefreshCw } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { fixturesEnabled } from '@/api/fixtures-mode';
import { Alert, AlertDescription, AlertTitle } from '@/components/ui/alert';
import { Button } from '@/components/ui/button';
import { buttonVariants } from '@/components/ui/button-variants';
import { Spinner } from '@/components/ui/spinner';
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
  const [failure, setFailure] = React.useState(() => ({ id: '7f3a-91c2', at: new Date() }));

  const start = React.useCallback(async () => {
    setPhase('redirecting');
    const url = getLoginUrl();
    if (await keycloakReachable(url)) {
      // `url` carries a fresh random `state` (auth-store). PKCE code_challenge needs the verifier in the
      // code exchange, which the auth service does not accept yet — TODO(api).
      window.location.assign(url);
      return;
    }
    setFailure({ id: Math.random().toString(16).slice(2, 6) + '-' + Math.random().toString(16).slice(2, 6), at: new Date() });
    setPhase('unavailable');
  }, [getLoginUrl]);

  React.useEffect(() => {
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

      <p className='type-caption flex items-start gap-2 rounded-md bg-muted px-3 py-2.5 text-muted-foreground'>
        <Lock aria-hidden className='mt-px size-4 shrink-0' />
        {t('auth.redirect.note')}
      </p>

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
