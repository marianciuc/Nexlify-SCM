import {useMatchRoute, useNavigate, useRouterState} from '@tanstack/react-router';
import {useEffect, useState, type ReactNode} from 'react';

import {postLoginPath} from '@/components/shell/session-helpers';
import {toAccessSubject} from '@/lib/access';
import useAuthStore from '@/service/auth/auth-store';

const AuthProvider = ({children}: { children: ReactNode }) => {
    const {isAuthenticated, userData} = useAuthStore();
    const matchRoute = useMatchRoute();
    const pathname = useRouterState({select: (state) => state.location.pathname});
    const navigate = useNavigate();
    const [isLoading, setIsLoading] = useState(true);

    useEffect(() => {
        setIsLoading(true);
        useAuthStore
            .getState()
            .init()
            .finally(() => {
                setIsLoading(false);
            });
    }, []);

    useEffect(() => {
        // Wait for the stored session to be restored — otherwise a signed-in user on a route without a
        // guard (404, /notifications) is bounced to /auth/login and then to the post-login target.
        if (isLoading) return;
        // Every /auth/* screen is public (login, callback, registration + done, invitation password).
        const isAuthRoute = pathname.startsWith('/auth/');
        const isPublicHome = matchRoute({to: '/'});
        // Dev-only component gallery is public (renders nothing in production builds).
        const isDevGallery = import.meta.env.DEV && matchRoute({to: '/dev/components'});

        if (!isAuthenticated && !isAuthRoute && !isPublicHome && !isDevGallery) {
            navigate({to: '/auth/login'});
        }

        if (isAuthenticated && (pathname === '/auth/login' || pathname.replace(/\/$/, '') === '/auth/register')) {
            navigate({to: postLoginPath(toAccessSubject(userData))});
        }
    }, [isAuthenticated, isLoading, matchRoute, navigate, pathname, userData]);

    if (isLoading) {
        return <div className='h-dvh bg-background' aria-busy='true' />;
    }

    return <> {children}</>;
};

export default AuthProvider;
