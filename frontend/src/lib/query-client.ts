import {QueryClient} from '@tanstack/react-query';

import {onFixturesModeChange} from '@/api/fixtures-mode';

export const queryClient = new QueryClient({
    defaultOptions: {
        queries: {
            retry: (failureCount, error: any) => {
                // Client errors (4xx ApiError) are final; retrying cannot change the answer.
                if (typeof error?.status === 'number' && error.status >= 400 && error.status < 500) {
                    return false;
                }
                // Retry up to 3 times for other errors
                return failureCount < 3;
            },
            staleTime: 5 * 60 * 1000, // 5 minutes
            gcTime: 10 * 60 * 1000, // 10 minutes (formerly cacheTime)
        },
        mutations: {
            retry: (failureCount, error: any) => {
                // Don't retry mutations on authentication errors
                if (error?.status === 401 || error?.status === 403) {
                    return false;
                }
                return failureCount < 2;
            },
        },
    },
});

// Switching between fixtures and the real API must never show data from the other source.
onFixturesModeChange(() => {
    void queryClient.resetQueries();
});
