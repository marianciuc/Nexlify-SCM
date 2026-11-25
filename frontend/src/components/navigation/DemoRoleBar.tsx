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

import { toast } from '@/components/overlays/toast';
import { useLocale } from '@/hooks/useLocale';
import type { Capability, Role, WorkspaceId } from '@/lib/access';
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
}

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

/** Sign in as a demo persona (dev/demo entry point; no backend call). */
export function applyDemoPersona(role: DemoRoleConfig): void {
    useEnvironmentStore.getState().setTenant({
        id: role.company.id,
        name: role.company.name,
        nip: role.company.nip,
        country: 'PL',
        warehouseCode: `WH-${role.company.id.toUpperCase()}-01`,
        warehouseName: `${role.company.name} — magazyn główny`,
    });

    const [firstName = 'Demo', ...rest] = role.persona.split(' ');
    const userData = {
        id: `usr-${role.id}`,
        email: `${role.id}@demo.nexlify.pl`,
        firstName,
        lastName: rest.join(' ') || 'User',
        companyName: role.company.name,
        companyId: role.company.id,
        roles: [...role.roles],
        companyCapabilities: [...role.company.capabilities],
    };
    useAuthStore.setState({ userData, isAuthenticated: true, accessToken: `opq_demo_token_${role.id}` });
    // Persist like a real session so a reload keeps the persona (auth-store init reads these keys).
    try {
        localStorage.setItem('access_token', `opq_demo_token_${role.id}`);
        localStorage.setItem('user_data', JSON.stringify(userData));
    } catch {
        // Storage unavailable (private mode): the in-memory session still works.
    }
}

export const DemoRoleBar: React.FC = () => {
    const { t } = useLocale();
    const navigate = useNavigate();
    const currentUserId = useAuthStore((state) => state.userData?.id);
    const [isMinimized, setIsMinimized] = useState(false);

    const isDemoEnabled =
        typeof window !== 'undefined' &&
        (import.meta.env.VITE_DEMO_MODE === 'true' ||
            window.localStorage.getItem('nexlify_demo_mode') === 'true');

    const activeRole = DEMO_ROLES.find((r) => `usr-${r.id}` === currentUserId) ?? DEMO_ROLES[0]!;

    const handleSwitchRole = (role: DemoRoleConfig) => {
        applyDemoPersona(role);
        navigate({ to: role.targetRoute });
        toast.success(t('common.success'), {
            description: `${role.persona} • ${role.company.name} (NIP: ${role.company.nip})`,
        });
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
                    className="flex items-center gap-2 px-3 py-1.5 rounded-full bg-slate-950/90 text-white border border-slate-700 shadow-2xl backdrop-blur-md text-xs hover:bg-slate-900 transition-all"
                >
                    <span className="relative flex h-2 w-2">
                        <span className="animate-ping absolute inline-flex h-full w-full rounded-full bg-emerald-400 opacity-75" />
                        <span className="relative inline-flex rounded-full h-2 w-2 bg-emerald-500" />
                    </span>
                    <span className="font-bold font-mono text-[10px] uppercase tracking-wider text-slate-300">
                        Demo · {activeRole.shortLabel}
                    </span>
                    <ChevronUp className="h-3.5 w-3.5 text-slate-400" />
                </button>
            </div>
        );
    }

    return (
        <aside
            aria-label="Demo role selector"
            className="fixed bottom-4 left-1/2 -translate-x-1/2 z-[9999] pointer-events-auto transition-all duration-300"
        >
            <div className="flex items-center gap-2 p-1.5 px-3 rounded-full bg-slate-950/92 backdrop-blur-xl border border-slate-700/80 shadow-2xl text-white">
                <div className="hidden sm:flex items-center gap-1.5 pr-2 border-r border-slate-800 text-xs font-semibold">
                    <Sparkles className="h-3.5 w-3.5 text-amber-400" />
                    <span className="text-[11px] font-bold text-slate-300 uppercase tracking-wider">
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
                                className={`flex items-center gap-1.5 px-3 py-1.5 rounded-full text-xs font-bold transition-all ${
                                    isActive
                                        ? 'bg-emerald-600 text-white shadow-lg ring-2 ring-white/30 scale-105'
                                        : 'text-slate-300 hover:text-white hover:bg-slate-800/80'
                                }`}
                            >
                                <Icon className="h-3.5 w-3.5" />
                                <span>{role.shortLabel}</span>
                                <span className="hidden md:inline-block text-[9px] font-mono opacity-70 bg-black/30 px-1 py-0.5 rounded">
                                    {role.hotkey}
                                </span>
                            </button>
                        );
                    })}
                </div>

                <div className="hidden lg:flex items-center gap-1.5 pl-2 border-l border-slate-800 text-[10px] text-slate-400 font-mono truncate max-w-xs">
                    <Building2 className="h-3 w-3 text-slate-400 shrink-0" />
                    <span className="truncate">{activeRole.company.name}</span>
                </div>

                <button
                    onClick={() => setIsMinimized(true)}
                    className="p-1.5 rounded-full hover:bg-slate-800 text-slate-400 hover:text-white transition-colors"
                    title="Minimize"
                >
                    <ChevronDown className="h-3.5 w-3.5" />
                </button>
            </div>
        </aside>
    );
};

export default DemoRoleBar;