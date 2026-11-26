import { useNavigate } from '@tanstack/react-router';
import {
    Building2,
    ChevronDown,
    ChevronUp,
    ClipboardCheck,
    Landmark,
    Route as RouteIcon,
    ShoppingCart,
    Sparkles,
    Store,
    Tags,
    Truck,
    Warehouse,
} from 'lucide-react';
import React, { useState, useEffect } from 'react';

import { fixturesEnabled } from '@/api/fixtures-mode';
import { toast } from '@/components/overlays/toast';
import { useLocale } from '@/hooks/useLocale';
import type { Capability, Role, WorkspaceId } from '@/lib/access';
import { queryClient } from '@/lib/query-client';
import useAuthStore from '@/service/auth/auth-store';
import useEnvironmentStore from '@/service/env/environment-store';

export interface DemoCompany {
    id: string;
    name: string;
    nip: string;
    capabilities: Capability[];
}

export interface DemoRoleConfig {
    /** Persona id (stable, used as `usr-<id>`). */
    id: string;
    /** Workspace the persona lands in. */
    workspace: WorkspaceId;
    shortLabel: string;
    persona: string;
    company: DemoCompany;
    roles: Role[];
    targetRoute: string;
    icon: React.ComponentType<{ className?: string }>;
    hotkey: string;
    /** Seeded backend account used for a real login against the gateway (backend/README.md, profile `local`). */
    account: string;
}

/**
 * Shared password of the seeded demo accounts (backend/README.md, profile `local` only). This module is loaded
 * only in dev builds (`__root.tsx` lazy-imports it behind `import.meta.env.DEV`), so it never ships to production.
 */
const DEMO_ACCOUNT_PASSWORD = 'Demo1234!';

/** Demo companies from the Figma prototype (80-Design: Hurtownia Bracia Nowak, ChemPol S.A.) + the platform operator. */
export const DEMO_COMPANIES = {
    nowak: { id: 'cmp-nowak', name: 'Hurtownia Bracia Nowak Sp. j.', nip: '7792433421', capabilities: ['BUY'] },
    chempol: { id: 'cmp-chempol', name: 'ChemPol S.A.', nip: '5252248481', capabilities: ['BUY', 'SELL'] },
    platform: {
        id: 'cmp-nexlify',
        name: 'Nexlify Platforma Sp. z o.o.',
        nip: '5213870271',
        capabilities: ['PLATFORM', 'CARRY'],
    },
} as const satisfies Record<string, DemoCompany>;

// One persona per role set (82 §2). Labels stay in code: they describe specific demo personas, not UI copy.
export const DEMO_ROLES: DemoRoleConfig[] = [
    {
        id: 'buyer',
        account: 'purchaser@baltyk.pl',
        workspace: 'buyer',
        shortLabel: 'Zakupy',
        persona: 'Anna Nowak',
        company: DEMO_COMPANIES.nowak,
        roles: ['PURCHASER'],
        targetRoute: '/buyer/catalog',
        icon: ShoppingCart,
        hotkey: 'Alt+1',
    },
    {
        id: 'owner',
        account: 'admin@baltyk.pl',
        workspace: 'company',
        shortLabel: 'Firma',
        persona: 'Jan Nowak',
        company: DEMO_COMPANIES.nowak,
        roles: ['COMPANY_ADMIN'],
        targetRoute: '/company/onboarding',
        icon: Building2,
        hotkey: 'Alt+2',
    },
    {
        id: 'seller',
        account: 'sales@agropol.pl',
        workspace: 'supplier',
        shortLabel: 'Sprzedaż',
        persona: 'Piotr Zieliński',
        company: DEMO_COMPANIES.chempol,
        roles: ['SALES_MANAGER'],
        targetRoute: '/supplier/dashboard',
        icon: Store,
        hotkey: 'Alt+3',
    },
    {
        id: 'warehouse',
        account: 'supervisor@agropol.pl',
        workspace: 'warehouse',
        shortLabel: 'Magazyn',
        persona: 'Marta Wójcik',
        company: DEMO_COMPANIES.chempol,
        roles: ['WAREHOUSE_OPERATOR', 'WAREHOUSE_SUPERVISOR'],
        targetRoute: '/supplier/inventory/stock',
        icon: Warehouse,
        hotkey: 'Alt+4',
    },
    {
        id: 'planner',
        account: 'planner@nexlify.pl',
        workspace: 'logistics',
        shortLabel: 'Logistyka',
        persona: 'Krzysztof Lewandowski',
        company: DEMO_COMPANIES.platform,
        roles: ['LOGISTICS_PLANNER', 'LOGISTICS_OPERATOR'],
        targetRoute: '/logistics/planner',
        icon: RouteIcon,
        hotkey: 'Alt+5',
    },
    {
        id: 'driver',
        account: 'driver@nexlify.pl',
        workspace: 'driver',
        shortLabel: 'Kierowca',
        persona: 'Tomasz Kamiński',
        company: DEMO_COMPANIES.platform,
        roles: ['DRIVER'],
        targetRoute: '/driver/today',
        icon: Truck,
        hotkey: 'Alt+6',
    },
    {
        id: 'verifier',
        account: 'verification@nexlify.pl',
        workspace: 'platform',
        shortLabel: 'Weryfikacja',
        persona: 'Ewa Mazur',
        company: DEMO_COMPANIES.platform,
        roles: ['VERIFICATION_OFFICER'],
        targetRoute: '/admin',
        icon: ClipboardCheck,
        hotkey: 'Alt+7',
    },
    {
        id: 'catalog',
        account: 'catalog@nexlify.pl',
        workspace: 'platform',
        shortLabel: 'Katalog',
        persona: 'Michał Dąbrowski',
        company: DEMO_COMPANIES.platform,
        roles: ['CATALOG_MODERATOR'],
        targetRoute: '/admin',
        icon: Tags,
        hotkey: 'Alt+8',
    },
    {
        id: 'finance',
        account: 'finance@nexlify.pl',
        workspace: 'platform',
        shortLabel: 'Finanse',
        persona: 'Katarzyna Wiśniewska',
        company: DEMO_COMPANIES.platform,
        roles: ['FINANCE_OFFICER'],
        targetRoute: '/admin',
        icon: Landmark,
        hotkey: 'Alt+9',
    },
];

/**
 * Sign in as a demo persona (dev builds only).
 * - Fixture mode (`VITE_FIXTURES=true`, offline demo / unit tests): an in-memory fixture session without any token.
 * - Live mode: a real `POST /api/v1/auth/login` with the persona's seeded account; tokens come from the gateway.
 */
export async function applyDemoPersona(role: DemoRoleConfig): Promise<void> {
    if (!fixturesEnabled()) {
        await useAuthStore.getState().login({ email: role.account, password: DEMO_ACCOUNT_PASSWORD });
        return;
    }

    useEnvironmentStore.getState().setTenant({
        id: role.company.id,
        name: role.company.name,
        nip: role.company.nip,
        country: 'PL',
        warehouseCode: `WH-${role.company.id.toUpperCase()}-01`,
        warehouseName: `${role.company.name} — magazyn główny`,
    });

    const [firstName = 'Demo', ...rest] = role.persona.split(' ');
    useAuthStore.getState().startFixtureSession({
        id: `usr-${role.id}`,
        email: role.account,
        firstName,
        lastName: rest.join(' ') || 'User',
        companyName: role.company.name,
        companyId: role.company.id,
        roles: [...role.roles],
        companyCapabilities: [...role.company.capabilities],
    });
}

export const DemoRoleBar: React.FC = () => {
    const { t } = useLocale();
    const navigate = useNavigate();
    const currentUser = useAuthStore((state) => state.userData);
    const [isMinimized, setIsMinimized] = useState(false);

    const isDemoEnabled =
        import.meta.env.DEV &&
        typeof window !== 'undefined' &&
        (import.meta.env.VITE_DEMO_MODE === 'true' ||
            window.localStorage.getItem('nexlify_demo_mode') === 'true');

    const activeRole =
        DEMO_ROLES.find((r) => `usr-${r.id}` === currentUser?.id || r.account === currentUser?.email?.toLowerCase()) ??
        DEMO_ROLES[0]!;

    const handleSwitchRole = (role: DemoRoleConfig) => {
        // Leave the current role's screen first: otherwise its mounted queries refetch under the new identity
        // and answer 403 before the redirect to the new role's start route.
        void navigate({ to: '/' })
            .then(async () => {
                await queryClient.cancelQueries();
                queryClient.clear();
                await applyDemoPersona(role);
            })
            .then(
            () => {
                const user = useAuthStore.getState().userData;
                navigate({ to: role.targetRoute });
                toast.success(t('common.success'), {
                    description: `${user?.firstName ?? ''} ${user?.lastName ?? ''} • ${user?.companyName ?? role.account}`,
                });
            },
            (error: unknown) => {
                // Dev-only tool: the message stays in code like the persona labels.
                toast.error(`Demo login failed: ${role.account}`, {
                    description: error instanceof Error ? error.message : String(error),
                });
            },
        );
    };

    useEffect(() => {
        if (!isDemoEnabled) return;

        const handleKeyDown = (e: KeyboardEvent) => {
            if (e.altKey && !e.ctrlKey && !e.metaKey) {
                const slot = e.key;
                const found = DEMO_ROLES.find((r) => r.hotkey.endsWith(`+${slot}`));
                if (found) {
                    e.preventDefault();
                    handleSwitchRole(found);
                }
            }
        };

        window.addEventListener('keydown', handleKeyDown);
        return () => window.removeEventListener('keydown', handleKeyDown);
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [isDemoEnabled]);

    if (!isDemoEnabled) {
        return null;
    }

    if (isMinimized) {
        return (
            <div className="fixed bottom-4 right-4 z-[9999] pointer-events-auto">
                <button
                    onClick={() => setIsMinimized(false)}
                    className="flex h-8 items-center gap-2 rounded-md border border-basalt-700 bg-basalt-950 px-3 text-basalt-50 shadow-lg outline-none transition-colors hover:bg-basalt-900 focus-visible:ring-2 focus-visible:ring-signal focus-visible:ring-offset-2"
                >
                    <span aria-hidden className="size-2.5 rounded-sm swatch-solid [--swatch:var(--signal)]" />
                    <span className="type-label text-basalt-200">
                        Demo · {activeRole.shortLabel}
                    </span>
                    <ChevronUp aria-hidden className="h-3.5 w-3.5 text-basalt-400" />
                </button>
            </div>
        );
    }

    return (
        <aside
            aria-label="Demo role selector"
            className="fixed bottom-4 left-1/2 -translate-x-1/2 z-[9999] pointer-events-auto"
        >
            <div className="flex items-center gap-2 rounded-lg border border-basalt-700 bg-basalt-950 p-1.5 px-2 text-basalt-50 shadow-lg">
                <div className="hidden sm:flex items-center gap-1.5 pr-2 border-r border-basalt-800">
                    <Sparkles aria-hidden className="h-3.5 w-3.5 text-signal" />
                    <span className="type-label text-basalt-200">
                        Demo
                    </span>
                </div>

                <div className="flex items-center gap-1 flex-wrap justify-center max-w-[90vw]">
                    {DEMO_ROLES.map((role) => {
                        const Icon = role.icon;
                        const isActive = activeRole.id === role.id;

                        return (
                            <button
                                key={role.id}
                                onClick={() => handleSwitchRole(role)}
                                title={`${role.persona} · ${role.roles.join(', ')} · ${role.company.name} [${role.hotkey}]`}
                                className={`flex h-8 items-center gap-1.5 rounded-md px-2.5 type-caption-strong outline-none transition-colors focus-visible:ring-2 focus-visible:ring-signal ${
                                    isActive
                                        ? 'bg-signal text-signal-foreground'
                                        : 'text-basalt-200 hover:bg-basalt-800 hover:text-basalt-50'
                                }`}
                            >
                                <Icon aria-hidden className="h-3.5 w-3.5" />
                                <span>{role.shortLabel}</span>
                                <span className="hidden md:inline-block font-mono text-[10px] leading-none opacity-70 border border-current/40 px-1 py-0.5 rounded-sm">
                                    {role.hotkey}
                                </span>
                            </button>
                        );
                    })}
                </div>

                <div className="hidden lg:flex items-center gap-1.5 pl-2 border-l border-basalt-800 type-caption text-basalt-400 truncate max-w-xs">
                    <Building2 aria-hidden className="h-3 w-3 shrink-0" />
                    <span className="truncate">{activeRole.company.name}</span>
                </div>

                <button
                    onClick={() => setIsMinimized(true)}
                    className="flex size-8 items-center justify-center rounded-md text-basalt-400 outline-none transition-colors hover:bg-basalt-800 hover:text-basalt-50 focus-visible:ring-2 focus-visible:ring-signal"
                    title="Minimize"
                >
                    <ChevronDown aria-hidden className="h-3.5 w-3.5" />
                </button>
            </div>
        </aside>
    );
};

export default DemoRoleBar;