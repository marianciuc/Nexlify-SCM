/**
 * Toast helpers on sonner (Figma `Toast` 11:857, vault 85 §6).
 *
 * - `toast.success / info / warning / error(title, {description})` — tone icon, auto-hide 4 s; `error` stays
 *   until dismissed (Figma: danger never hides itself).
 * - `toast.undo(title, {onUndo})` — "Cofnij" action; persists until dismissed or undone (85: "nie znika sam").
 * - `toast.error(title, {onRetry})` — "Ponów" action.
 *
 * Copy: past tense + object ("Zapisano cenę"). Never the only feedback of a mutation — data on screen must update.
 */
import i18n from 'i18next';
import {CircleAlert, CircleCheck, Info, TriangleAlert} from 'lucide-react';
import * as React from 'react';
import {type ExternalToast, toast as sonner} from 'sonner';

export type ToastTone = 'neutral' | 'success' | 'warning' | 'danger';

const TONE_ICON: Record<ToastTone, React.ReactNode> = {
    neutral: <Info aria-hidden="true" className="size-4.5 text-foreground" />,
    success: <CircleCheck aria-hidden="true" className="size-4.5 text-status-success-fg" />,
    warning: <TriangleAlert aria-hidden="true" className="size-4.5 text-status-warning-fg" />,
    danger: <CircleAlert aria-hidden="true" className="size-4.5 text-status-danger-fg" />,
};

/** Shared classes: description in muted caption, action as outline sm button (Figma). */
const CLASS_NAMES: ExternalToast['classNames'] = {
    toast: 'gap-3 !rounded-md border-border !bg-card shadow-lg',
    title: 'type-body-strong',
    description: '!text-muted-foreground type-caption',
    actionButton:
        '!h-8 !rounded-md !border !border-border !bg-card !px-3 !text-sm !font-medium !text-foreground hover:!bg-accent focus-visible:!ring-2 focus-visible:!ring-ring focus-visible:!ring-offset-2',
};

export const AUTO_HIDE_MS = 4000;

export interface ToastOptions {
    description?: React.ReactNode;
    id?: string | number;
    duration?: number;
    /** Per-toast position (driver app: `top-center`, so the toast never covers the bottom action bar). */
    position?: ExternalToast['position'];
}

function show(tone: ToastTone, title: React.ReactNode, options: ToastOptions & Pick<ExternalToast, 'action'> = {}) {
    return sonner(title, {
        id: options.id,
        description: options.description,
        duration: options.duration ?? (tone === 'danger' ? Number.POSITIVE_INFINITY : AUTO_HIDE_MS),
        closeButton: tone === 'danger' || options.duration === Number.POSITIVE_INFINITY,
        icon: TONE_ICON[tone],
        action: options.action,
        classNames: CLASS_NAMES,
        className: `toast-${tone}`,
        position: options.position,
    });
}

export const toast = {
    info: (title: React.ReactNode, options?: ToastOptions) => show('neutral', title, options),
    success: (title: React.ReactNode, options?: ToastOptions) => show('success', title, options),
    warning: (title: React.ReactNode, options?: ToastOptions) => show('warning', title, options),
    error: (title: React.ReactNode, options: ToastOptions & {onRetry?: () => void} = {}) =>
        show('danger', title, {
            ...options,
            action: options.onRetry ? {label: i18n.t('dialog.retry'), onClick: options.onRetry} : undefined,
        }),
    /** "Usunięto z koszyka · Cofnij" — persists until dismissed or undone. */
    undo: (title: React.ReactNode, options: ToastOptions & {onUndo: () => void; tone?: ToastTone}) =>
        show(options.tone ?? 'neutral', title, {
            ...options,
            duration: options.duration ?? Number.POSITIVE_INFINITY,
            action: {label: i18n.t('dialog.undo'), onClick: options.onUndo},
        }),
    dismiss: (id?: string | number) => sonner.dismiss(id),
};
