import { createFileRoute, Link, useNavigate } from '@tanstack/react-router';
import { CircleAlert, KeyRound, LayoutGrid, ShieldCheck, UserRound } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { consumeNonce, consumeOAuthState, consumePkceVerifier, pkceEnabled } from '@/components/auth/oidc-state';
import { postLoginPath } from '@/components/shell/session-helpers';
import { StatusChecklist, type ChecklistState } from '@/components/shell/StatusChecklist';
import { Alert, AlertDescription, AlertTitle } from '@/components/ui/alert';
import { buttonVariants } from '@/components/ui/button-variants';
import { Progress } from '@/components/ui/progress';
import { toAccessSubject } from '@/lib/access';
import { AuthLayout } from '@/patterns/AuthLayout';
import useAuthStore from '@/service/auth/auth-store';

export const Route = createFileRoute('/auth/callback')({
  component: AuthCallbackPage,
});

const STEPS = [
  { id: 'state', icon: ShieldCheck },
  { id: 'token', icon: KeyRound },
  { id: 'profile', icon: UserRound },
  { id: 'workspace', icon: LayoutGrid },
] as const;

type Failure = { kind: 'expired' | 'denied' | 'failed'; detail?: string } | null;

/**
 * SCR-004 Kończenie logowania: state check → code exchange (opaque tokens) → /auth/me → workspace
 * choice by roles (84 SCR-004.01/02 → SCR-007). X1: state mismatch "Sesja logowania wygasła" (UI-03).
 */
function AuthCallbackPage() {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const loginWithCode = useAuthStore((state) => state.loginWithCode);
  const [done, setDone] = React.useState(0);
  const [failure, setFailure] = React.useState<Failure>(null);
  const started = React.useRef(false);

  React.useEffect(() => {
    if (started.current) return;
    started.current = true;
    let timer: number | undefined;

    const run = async () => {
      const params = new URLSearchParams(window.location.search);
      const error = params.get('error');
      if (error) {
        consumeOAuthState(null);
        consumePkceVerifier();
        consumeNonce();
        setFailure({ kind: 'denied', detail: params.get('error_description') ?? error });
        return;
      }
      const code = params.get('code');
      // Fail closed: a missing stored state, a missing returned state or a mismatch all reject the callback.
      const stateOk = consumeOAuthState(params.get('state'));
      // PKCE: the verifier is single-use; when PKCE is on, a callback without one is rejected as well.
      const codeVerifier = consumePkceVerifier();
      // OIDC nonce: single-use as well; users checks it against the ID token, a callback without one is rejected.
      const nonce = consumeNonce();
      if (!code || !stateOk || !nonce || (pkceEnabled() && !codeVerifier)) {
        setFailure({ kind: 'expired' });
        return;
      }
      setDone(1);
      try {
        await loginWithCode(code, `${window.location.origin}/auth/callback`, codeVerifier, nonce);
      } catch (err) {
        setFailure({ kind: 'failed', detail: err instanceof Error ? err.message : undefined });
        return;
      }
      setDone(3);
      const target = postLoginPath(toAccessSubject(useAuthStore.getState().userData));
      timer = window.setTimeout(() => {
        setDone(4);
        void navigate({ to: target });
      }, 600);
    };

    void run();
    return () => window.clearTimeout(timer);
  }, [loginWithCode, navigate]);

  const stateOf = (index: number): ChecklistState => {
    if (index < done) return 'ok';
    if (failure && index === done) return 'error';
    return index === done ? 'running' : 'todo';
  };

  return (
    <AuthLayout title={done === STEPS.length ? t('auth.callback.done') : t('auth.callback.title')}>
      {failure ? (
        <Alert tone='danger'>
          <CircleAlert aria-hidden />
          <AlertTitle className='line-clamp-none'>
            {failure.kind === 'expired'
              ? t('auth.callback.expiredTitle')
              : failure.kind === 'denied'
                ? t('auth.callback.deniedTitle')
                : t('auth.callback.failedTitle')}
          </AlertTitle>
          <AlertDescription>
            {failure.kind === 'expired' ? t('auth.callback.expiredText') : (failure.detail ?? t('auth.callback.failedText'))}
          </AlertDescription>
        </Alert>
      ) : null}

      <div className='grid gap-1.5'>
        <div className='type-caption flex justify-between text-muted-foreground'>
          <span>{t('auth.callback.progress')}</span>
          <span className='type-caption-strong text-foreground'>{t('auth.callback.progressCount', { done, total: STEPS.length })}</span>
        </div>
        <Progress value={(done / STEPS.length) * 100} aria-label={t('auth.callback.progress')} className='h-1.5 bg-muted' />
      </div>

      <StatusChecklist
        live
        items={STEPS.map((step, i) => ({ id: step.id, icon: step.icon, label: t(`auth.callback.steps.${step.id}`), state: stateOf(i) }))}
      />

      {failure ? (
        <div className='flex justify-end'>
          <Link to='/auth/login' className={buttonVariants()}>
            {t('auth.callback.loginAgain')}
          </Link>
        </div>
      ) : null}
    </AuthLayout>
  );
}
