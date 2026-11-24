import { useRouterState, useNavigate, Link } from '@tanstack/react-router';
import {
    ChevronDown,
    Check,
    ArrowRight,
    Package,
    ListChecks,
    Target,
    MapPin,
    BarChart3,
    Layers,
    Sparkles,
} from 'lucide-react';
import type { CSSProperties } from 'react';

import { Button } from '@/components/ui/button';
import {
    DropdownMenu,
    DropdownMenuContent,
    DropdownMenuGroup,
    DropdownMenuItem,
    DropdownMenuLabel,
    DropdownMenuSeparator,
    DropdownMenuTrigger,
} from '@/components/ui/dropdown-menu';
import { useLocale } from '@/hooks/useLocale';
import {
    WORKSPACES,
    WORKSPACE_ORDER,
    accessibleWorkspaces,
    canOpenPath,
    getWorkspaceLanding,
    resolveWorkspace,
    useAccessSubject,
    type AccessSubject,
    type WorkspaceDef,
    type WorkspaceId,
} from '@/lib/access';
import type { TranslationPath } from '@/types/generated-locale';

/** Marker colour of a workspace (token `--ws-*`, 81 §2) exposed as `--ws-marker` for the classes below. */
function markerStyle(ws: WorkspaceDef): CSSProperties {
    return { ['--ws-marker' as string]: `var(--${ws.marker})` } as CSSProperties;
}

const MARKER_ICON = 'text-[var(--ws-marker)]';
const MARKER_BOX = 'border-[var(--ws-marker)]';

export function getActiveWorkspace(pathname: string, search?: Record<string, unknown>): WorkspaceDef {
    return WORKSPACES[resolveWorkspace(pathname, search) ?? 'buyer'];
}

function landingFor(subject: AccessSubject, id: WorkspaceId): string {
    return getWorkspaceLanding(subject, id) ?? WORKSPACES[id].landing[0]!;
}

interface WorkspaceViewSwitcherProps {
    variant?: 'sidebar' | 'header' | 'compact';
    className?: string;
}

export function WorkspaceViewSwitcher({ variant = 'sidebar', className = '' }: WorkspaceViewSwitcherProps) {
    const { t } = useLocale();
    const location = useRouterState({ select: (state) => state.location });
    const navigate = useNavigate();
    const activeWorkspace = getActiveWorkspace(location.pathname, location.search as Record<string, unknown>);
    const ActiveIcon = activeWorkspace.icon;
    const subject = useAccessSubject();
    const accessible = accessibleWorkspaces(subject);
    const availableWorkspaces = WORKSPACE_ORDER.filter((id) => accessible.includes(id)).map((id) => WORKSPACES[id]);

    const handleSelectWorkspace = (targetUrl: string) => {
        navigate({ to: targetUrl });
    };

    const activeTitle = t(`${activeWorkspace.i18nKey}.title` as TranslationPath);
    const activeShort = t(`${activeWorkspace.i18nKey}.shortTitle` as TranslationPath);

    if (variant === 'compact') {
        return (
            <DropdownMenu>
                <DropdownMenuTrigger asChild>
                    <Button
                        variant="outline"
                        size="sm"
                        aria-label={t('workspace.switcher.current', { title: activeTitle })}
                        className={`h-8 gap-2 border-slate-200 dark:border-slate-800 px-2.5 text-xs font-medium shadow-2xs hover:bg-slate-100 dark:hover:bg-slate-800 ${className}`}
                    >
                        <ActiveIcon className={`h-4 w-4 ${MARKER_ICON}`} style={markerStyle(activeWorkspace)} />
                        <span className="font-semibold text-slate-800 dark:text-slate-200 hidden md:inline">
                            {activeShort}
                        </span>
                        <ChevronDown className="h-3 w-3 opacity-60" />
                    </Button>
                </DropdownMenuTrigger>
                <WorkspaceDropdownMenuContent
                    activeWorkspaceId={activeWorkspace.id}
                    onSelect={handleSelectWorkspace}
                    workspaces={availableWorkspaces}
                    subject={subject}
                />
            </DropdownMenu>
        );
    }

    return (
        <DropdownMenu>
            <DropdownMenuTrigger asChild>
                <button
                    type="button"
                    aria-label={t('workspace.switcher.current', { title: activeTitle })}
                    className={`w-full flex items-center justify-between p-2.5 rounded-lg border border-slate-200/90 dark:border-slate-800 bg-white/70 dark:bg-slate-900/70 hover:bg-slate-50 dark:hover:bg-slate-800/80 transition-all text-left shadow-2xs group cursor-pointer ${className}`}
                >
                    <div className="flex items-center gap-2.5 min-w-0">
                        <div
                            className={`w-8 h-8 rounded-md flex items-center justify-center shrink-0 border ${MARKER_BOX}`}
                            style={markerStyle(activeWorkspace)}
                        >
                            <ActiveIcon className={`h-4 w-4 ${MARKER_ICON}`} />
                        </div>
                        <div className="flex flex-col min-w-0">
                            <span className="text-xs font-bold text-slate-900 dark:text-slate-100 truncate">
                                {activeShort}
                            </span>
                            <span className="text-[10px] text-muted-foreground truncate">
                                {t('workspace.switcher.clickToChange')}
                            </span>
                        </div>
                    </div>
                    <ChevronDown className="h-3.5 w-3.5 text-slate-400 group-hover:text-slate-600 transition-colors" />
                </button>
            </DropdownMenuTrigger>

            <WorkspaceDropdownMenuContent
                activeWorkspaceId={activeWorkspace.id}
                onSelect={handleSelectWorkspace}
                workspaces={availableWorkspaces}
                subject={subject}
            />
        </DropdownMenu>
    );
}

function WorkspaceDropdownMenuContent({
    activeWorkspaceId,
    onSelect,
    workspaces,
    subject,
}: {
    activeWorkspaceId: string;
    onSelect: (url: string) => void;
    workspaces: WorkspaceDef[];
    subject: AccessSubject;
}) {
    const { t } = useLocale();
    return (
        <DropdownMenuContent
            align="start"
            className="w-72 p-2 shadow-2xl border-slate-200 dark:border-slate-800"
        >
            <DropdownMenuLabel className="text-[11px] font-bold text-slate-400 uppercase tracking-wider px-2 py-1 flex items-center justify-between">
                <span>{t('workspace.switcher.label')}</span>
                <Sparkles className="h-3 w-3 text-indigo-500" />
            </DropdownMenuLabel>

            <DropdownMenuGroup className="space-y-1 my-1">
                {workspaces.map((ws) => {
                    const isSelected = activeWorkspaceId === ws.id;
                    const Icon = ws.icon;
                    return (
                        <DropdownMenuItem
                            key={ws.id}
                            onClick={() => onSelect(landingFor(subject, ws.id))}
                            style={markerStyle(ws)}
                            className={`flex items-start justify-between p-2.5 cursor-pointer rounded-lg border transition-all ${
                                isSelected
                                    ? `${MARKER_BOX} bg-muted`
                                    : 'border-transparent hover:border-slate-200 dark:hover:border-slate-800 hover:bg-slate-100/60 dark:hover:bg-slate-800/60'
                            }`}
                        >
                            <div className="flex items-start gap-2.5 min-w-0">
                                <div
                                    className={`w-7 h-7 rounded-md flex items-center justify-center shrink-0 border ${MARKER_BOX} mt-0.5`}
                                >
                                    <Icon className={`h-3.5 w-3.5 ${MARKER_ICON}`} />
                                </div>
                                <div className="flex flex-col min-w-0">
                                    <span className="text-xs font-bold text-slate-900 dark:text-slate-100">
                                        {t(`${ws.i18nKey}.title` as TranslationPath)}
                                    </span>
                                    <span className="text-[10px] text-muted-foreground line-clamp-2 mt-0.5">
                                        {t(`${ws.i18nKey}.subtitle` as TranslationPath)}
                                    </span>
                                </div>
                            </div>
                            <div className="flex items-center shrink-0 ml-2">
                                {isSelected ? (
                                    <Check className="h-3.5 w-3.5 text-emerald-600" />
                                ) : (
                                    <ArrowRight className="h-3.5 w-3.5 text-slate-400 opacity-60" />
                                )}
                            </div>
                        </DropdownMenuItem>
                    );
                })}
            </DropdownMenuGroup>

            <DropdownMenuSeparator className="my-2" />

            <DropdownMenuLabel className="text-[11px] font-bold text-slate-400 uppercase tracking-wider px-2 py-0.5 flex items-center gap-1.5">
                <Layers className="h-3 w-3" />
                <span>{t('workspace.switcher.quickLinks')}</span>
            </DropdownMenuLabel>

            <div className="grid grid-cols-2 gap-1 p-1">
                {canOpenPath(subject, '/buyer/catalog') && (
                <Link
                    to="/buyer/catalog"
                    search={{ q: '', category: 'ALL', brand: 'ALL', manufacturer: 'ALL', stock: 'ALL' }}
                    className="flex items-center gap-1.5 p-1.5 rounded-md text-[11px] font-medium text-slate-700 dark:text-slate-300 hover:bg-slate-100 dark:hover:bg-slate-800 transition-colors"
                >
                    <Package className="h-3.5 w-3.5 text-blue-600" />
                    <span className="truncate">{t('nav.buyer.catalog')}</span>
                </Link>
                )}
                {canOpenPath(subject, '/buyer/orders') && (
                <Link
                    to="/buyer/orders"
                    className="flex items-center gap-1.5 p-1.5 rounded-md text-[11px] font-medium text-slate-700 dark:text-slate-300 hover:bg-slate-100 dark:hover:bg-slate-800 transition-colors"
                >
                    <ListChecks className="h-3.5 w-3.5 text-blue-600" />
                    <span className="truncate">{t('nav.buyer.orders')}</span>
                </Link>
                )}
                {canOpenPath(subject, '/supplier/orders') && (
                <Link
                    to="/supplier/orders"
                    className="flex items-center gap-1.5 p-1.5 rounded-md text-[11px] font-medium text-slate-700 dark:text-slate-300 hover:bg-slate-100 dark:hover:bg-slate-800 transition-colors"
                >
                    <ListChecks className="h-3.5 w-3.5 text-emerald-600" />
                    <span className="truncate">{t('nav.supplier.fulfillment')}</span>
                </Link>
                )}
                {canOpenPath(subject, '/buyer/requests') && (
                <Link
                    to="/buyer/requests"
                    className="flex items-center gap-1.5 p-1.5 rounded-md text-[11px] font-medium text-slate-700 dark:text-slate-300 hover:bg-slate-100 dark:hover:bg-slate-800 transition-colors"
                >
                    <Target className="h-3.5 w-3.5 text-indigo-600" />
                    <span className="truncate">{t('nav.buyer.rfq')}</span>
                </Link>
                )}
                {canOpenPath(subject, '/logistics/map') && (
                <Link
                    to="/logistics/map"
                    className="flex items-center gap-1.5 p-1.5 rounded-md text-[11px] font-medium text-slate-700 dark:text-slate-300 hover:bg-slate-100 dark:hover:bg-slate-800 transition-colors"
                >
                    <MapPin className="h-3.5 w-3.5 text-amber-600" />
                    <span className="truncate">{t('nav.logistics.map')}</span>
                </Link>
                )}
                {canOpenPath(subject, '/admin/analytics') && (
                <Link
                    to="/admin/analytics"
                    className="flex items-center gap-1.5 p-1.5 rounded-md text-[11px] font-medium text-slate-700 dark:text-slate-300 hover:bg-slate-100 dark:hover:bg-slate-800 transition-colors"
                >
                    <BarChart3 className="h-3.5 w-3.5 text-rose-600" />
                    <span className="truncate">{t('nav.admin.analytics')}</span>
                </Link>
                )}
            </div>
        </DropdownMenuContent>
    );
}

export default WorkspaceViewSwitcher;