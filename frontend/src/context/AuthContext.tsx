import {useMatchRoute, useNavigate} from '@tanstack/react-router';
import {useEffect, useState, type ReactNode} from 'react';

import {getDefaultWorkspacePath} from '@/lib/workspace-routing';
import useAuthStore from '@/service/auth/auth-store';

const AuthProvider = ({children}: { children: ReactNode }) => {
    const {isAuthenticated, userData} = useAuthStore();
    const matchRoute = useMatchRoute();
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
        const isAuthRoute =
            matchRoute({to: '/auth/login'}) ||
            matchRoute({to: '/auth/register'}) ||
            matchRoute({to: '/auth/callback'});
        const isPublicHome = matchRoute({to: '/'});
        // Dev-only component gallery is public (renders nothing in production builds).
        const isDevGallery = import.meta.env.DEV && matchRoute({to: '/dev/components'});

        if (!isAuthenticated && !isAuthRoute && !isPublicHome && !isDevGallery) {
            navigate({to: '/auth/login'});
        }

        if (isAuthenticated && (matchRoute({to: '/auth/login'}) || matchRoute({to: '/auth/register'}))) {
            navigate({to: getDefaultWorkspacePath(userData)});
        }
    }, [isAuthenticated, matchRoute, navigate, userData]);

    if (isLoading) {
        return <div className='flex items-center justify-center h-screen'>Loading...</div>;
    }

    return <> {children}</>;
};

export default AuthProvider;
