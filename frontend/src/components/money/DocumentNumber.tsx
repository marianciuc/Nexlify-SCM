import {
    ClipboardList,
    Copy,
    Download,
    FileDiff,
    FileText,
    type LucideIcon,
    Package,
    PackageMinus,
    PackagePlus,
    Receipt,
    Route,
    Truck,
    Upload,
} from 'lucide-react';
import * as React from 'react';
import {useTranslation} from 'react-i18next';

import {toast} from '@/components/overlays/toast';
import {cn} from '@/lib/utils';

/** Figma `DocumentNumber` (18:2993) types plus the remaining warehouse/finance series from 81 §4.2. */
export type DocumentType = 'ZAM' | 'PZ' | 'PZK' | 'WZ' | 'MM' | 'RW' | 'PW' | 'INW' | 'FV' | 'TR' | 'CMR';

const TYPE_ICON: Record<DocumentType, LucideIcon> = {
    ZAM: Package,
    PZ: Download,
    PZK: FileDiff,
    WZ: Upload,
    MM: Route,
    RW: PackageMinus,
    PW: PackagePlus,
    INW: ClipboardList,
    FV: Receipt,
    TR: Receipt,
    CMR: Truck,
};

const DOCUMENT_TYPES = Object.keys(TYPE_ICON) as DocumentType[];

/** `PZ/SZC1/2026/11/0042` → `PZ`; unknown prefixes → `undefined`. */
export function documentTypeOf(value: string): DocumentType | undefined {
    const prefix = value.split(/[/-]/)[0]?.toUpperCase();
    return DOCUMENT_TYPES.find(type => type === prefix);
}

export interface DocumentNumberProps extends Omit<React.ComponentProps<'span'>, 'children'> {
    /** Full number, e.g. `ZAM/2026/11/0142`. */
    value: string;
    /** Icon type; inferred from the prefix when omitted. */
    type?: DocumentType;
    /** Copy-to-clipboard button with a "Skopiowano" toast (Figma `copy` property, default on). */
    copy?: boolean;
    /** Makes the number a link to the document. */
    href?: string;
}

/** Document number in mono with type icon and copy button (vault 85 §2: `{TYPE}/{WH}/{YYYY}/{MM}/{seq}`). */
export function DocumentNumber({value, type, copy = true, href, className, ...props}: DocumentNumberProps) {
    const {t} = useTranslation();
    const Icon = TYPE_ICON[type ?? documentTypeOf(value) ?? 'ZAM'] ?? FileText;

    const onCopy = async () => {
        try {
            await navigator.clipboard.writeText(value);
            toast.success(t('form.document.copied', {number: value}));
        } catch {
            toast.error(t('form.document.copyFailed'));
        }
    };

    return (
        <span
            data-slot="document-number"
            className={cn('inline-flex items-center gap-1.5 rounded-sm px-1.5 py-0.5 text-foreground', className)}
            {...props}
        >
            <Icon aria-hidden="true" className="size-3.5 shrink-0 text-muted-foreground" />
            {href ? (
                <a href={href} className="type-mono-strong text-primary underline-offset-4 outline-none hover:underline focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2">
                    {value}
                </a>
            ) : (
                <span className="type-mono-strong">{value}</span>
            )}
            {copy ? (
                <button
                    type="button"
                    onClick={onCopy}
                    aria-label={t('form.document.copy', {number: value})}
                    title={t('form.document.copy', {number: value})}
                    className="inline-flex rounded-sm p-0.5 text-muted-foreground outline-none transition-colors duration-[140ms] hover:bg-accent hover:text-foreground focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2"
                >
                    <Copy aria-hidden="true" className="size-3.5" />
                </button>
            ) : null}
        </span>
    );
}

DocumentNumber.displayName = 'DocumentNumber';
