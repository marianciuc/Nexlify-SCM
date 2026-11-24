/**
 * The single status registry (vault 81 §3): every state machine → status code → tone + lucide icon + i18n key.
 * Labels live in `src/locales/{lng}/common.json` under `status.{machine}.{CODE}` (Polish copy from 81 §3).
 *
 * Statuses for which 81 gives no icon fall back to the tone's default icon (the icon used by the Figma
 * `StatusChip` set 11:558), so colour is never the only signal (WCAG 1.4.1).
 *
 * Do not add local status → tone maps in routes — add the machine here.
 */
import {
    AlarmClock,
    Award,
    BadgeCheck,
    Ban,
    CalendarCheck,
    CircleCheck,
    CircleDashed,
    CircleDot,
    CircleX,
    Clock,
    CreditCard,
    FileDiff,
    FilePen,
    FileText,
    Forklift,
    Grid3x3,
    Hourglass,
    Info,
    ListOrdered,
    Loader,
    Lock,
    type LucideIcon,
    Megaphone,
    Merge,
    MessageSquareWarning,
    MessagesSquare,
    PackageCheck,
    PackageOpen,
    PackageX,
    Pause,
    Route,
    Send,
    ShieldAlert,
    ShieldCheck,
    ShieldQuestion,
    Star,
    TimerOff,
    TriangleAlert,
    Truck,
} from 'lucide-react';

export const STATUS_TONES = ['neutral', 'info', 'progress', 'warning', 'success', 'danger', 'muted'] as const;
export type StatusTone = (typeof STATUS_TONES)[number];

/** Default icon per tone (Figma StatusChip set 11:558). */
export const TONE_ICON: Record<StatusTone, LucideIcon> = {
    neutral: CircleDot,
    info: Info,
    progress: Loader,
    warning: Clock,
    success: CircleCheck,
    danger: TriangleAlert,
    muted: CircleX,
};

type Def = readonly [StatusTone, LucideIcon?];

/** 81 §3, row by row. Keys are API status codes. */
const MACHINES = {
    order: {
        DRAFT: ['neutral', FilePen],
        SUBMITTED: ['info', Send],
        RESERVED: ['info', PackageCheck],
        AWAITING_PAYMENT: ['warning', Clock],
        PAYMENT_FAILED: ['danger', CreditCard],
        PAID: ['success', BadgeCheck],
        IN_PROCESSING: ['progress', PackageOpen],
        SHIPPED: ['progress', Truck],
        DELIVERED: ['success', PackageCheck],
        COMPLETED: ['success', CircleCheck],
        DISPUTED: ['danger', MessageSquareWarning],
        CANCELLED: ['muted', CircleX],
        CANCELLED_OUT_OF_STOCK: ['muted', PackageX],
        RISK_REVIEW: ['warning', ShieldAlert],
    },
    shipment: {
        AWAITING_READINESS: ['neutral', Hourglass],
        READY_FOR_PLANNING: ['info', PackageCheck],
        PLANNED: ['info', CalendarCheck],
        PICKED_UP: ['progress', Truck],
        DELIVERED: ['success', CircleCheck],
        DELIVERY_FAILED: ['danger', TriangleAlert],
        CANCELLED: ['muted', CircleX],
    },
    invoice: {
        ISSUED: ['info', FileText],
        PARTIALLY_PAID: ['warning', CircleDashed],
        PAID: ['success', CircleCheck],
        OVERDUE: ['danger', AlarmClock],
        CANCELLED: ['muted', CircleX],
        CORRECTED: ['neutral', FileDiff],
    },
    planningRun: {
        QUEUED: ['neutral', ListOrdered],
        MATRIX: ['progress', Grid3x3],
        SOLVING: ['progress', Loader],
        PROPOSED: ['info', Route],
        APPROVED: ['success', CircleCheck],
        REJECTED: ['muted', CircleX],
        FAILED: ['danger', TriangleAlert],
    },
    trip: {
        DRAFT: ['neutral', FilePen],
        APPROVED: ['info'],
        IN_PROGRESS: ['progress', Truck],
        COMPLETED: ['success'],
        CANCELLED: ['muted'],
    },
    dockSlot: {
        PROPOSED: ['warning', Clock],
        CONFIRMED: ['info', CalendarCheck],
        IN_LOADING: ['progress', Forklift],
        LOADED: ['success'],
        SHORT_LOADED: ['danger'],
        CANCELLED: ['muted'],
    },
    transfer: {
        PROPOSED: ['neutral'],
        PLANNED: ['info', CalendarCheck],
        SCHEDULED: ['info', CalendarCheck],
        IN_TRANSIT: ['progress', Truck],
        RECEIVED: ['success'],
        RECEIVED_WITH_DISCREPANCY: ['warning', TriangleAlert],
        DISMISSED: ['muted'],
        FAILED: ['danger'],
        CANCELLED: ['muted'],
    },
    rfq: {
        DRAFT: ['neutral', FilePen],
        PUBLISHED: ['info', Megaphone],
        CLOSED: ['warning', Lock],
        NEGOTIATING: ['progress', MessagesSquare],
        AWARDED: ['success', Award],
        CANCELLED: ['muted'],
    },
    bid: {
        SUBMITTED: ['info', Send],
        SHORTLISTED: ['progress', Star],
        COUNTERED: ['warning', MessagesSquare],
        ACCEPTED: ['success'],
        PARTIALLY_ACCEPTED: ['success', CircleDashed],
        REJECTED: ['muted'],
        WITHDRAWN: ['muted'],
        EXPIRED: ['muted', TimerOff],
    },
    masterProduct: {
        PROVISIONAL: ['warning', ShieldQuestion],
        ACTIVE: ['success'],
        MERGED: ['muted', Merge],
        REJECTED: ['danger', CircleX],
        DISCONTINUED: ['muted'],
    },
    productProposal: {
        SUBMITTED: ['info', Send],
        AUTO_LINKED: ['success'],
        IN_REVIEW: ['warning'],
        PROVISIONAL_CREATED: ['warning', ShieldQuestion],
        APPROVED: ['success'],
        LINKED: ['success'],
        REJECTED: ['danger', CircleX],
    },
    offer: {
        DRAFT: ['neutral', FilePen],
        ACTIVE: ['success'],
        PAUSED: ['warning', Pause],
        ARCHIVED: ['muted'],
    },
    reservation: {
        ACTIVE: ['info'],
        CONVERTED_TO_HARD: ['progress', Lock],
        CONSUMED: ['muted', PackageCheck],
        RELEASED: ['muted'],
        EXPIRED: ['muted', TimerOff],
    },
    stocktake: {
        OPEN: ['neutral'],
        COUNTING: ['progress'],
        COUNTED: ['info'],
        APPROVED: ['success'],
        POSTED: ['success', BadgeCheck],
        CANCELLED: ['muted'],
    },
    kyb: {
        NOT_VERIFIED: ['neutral'],
        PENDING: ['warning', Hourglass],
        VERIFIED: ['success', ShieldCheck],
        REJECTED: ['danger', CircleX],
        BLOCKED: ['danger', Ban],
        REVERIFICATION_DUE: ['warning', ShieldAlert],
    },
    import: {
        RECEIVED: ['neutral'],
        VALIDATING: ['progress'],
        APPLYING: ['progress'],
        COMPLETED: ['success'],
        COMPLETED_WITH_ERRORS: ['warning', TriangleAlert],
        REJECTED: ['danger', CircleX],
        FAILED: ['danger'],
    },
    dispute: {
        OPEN: ['warning', MessageSquareWarning],
        UNDER_REVIEW: ['progress'],
        RESOLVED_ACCEPTED: ['success'],
        RESOLVED_CREDIT: ['success', FileDiff],
        RESOLVED_REFUND: ['success', CreditCard],
    },
    warehouseDocument: {
        DRAFT: ['neutral', FilePen],
        POSTED: ['success'],
        CANCELLED: ['muted'],
    },
} as const satisfies Record<string, Record<string, Def>>;

type Machines = typeof MACHINES;
export type StatusMachine = keyof Machines;
export type StatusCode<M extends StatusMachine> = keyof Machines[M] & string;

export interface StatusMeta {
    tone: StatusTone;
    icon: LucideIcon;
    /** i18n key: `status.{machine}.{CODE}` */
    labelKey: string;
}

export type StatusRegistry = {[M in StatusMachine]: Record<StatusCode<M>, StatusMeta>};

export const STATUS_MACHINES = Object.keys(MACHINES) as StatusMachine[];

export const STATUS_META: StatusRegistry = Object.fromEntries(
    STATUS_MACHINES.map(machine => [
        machine,
        Object.fromEntries(
            Object.entries(MACHINES[machine] as Record<string, Def>).map(([code, [tone, icon]]) => [
                code,
                {tone, icon: icon ?? TONE_ICON[tone], labelKey: `status.${machine}.${code}`},
            ])
        ),
    ])
) as StatusRegistry;

/** Metadata for a status, or `undefined` for an unknown code (e.g. a new backend status). */
export function getStatusMeta<M extends StatusMachine>(machine: M, status: string): StatusMeta | undefined {
    return (STATUS_META[machine] as Record<string, StatusMeta>)[status];
}

/** All codes of a machine, in 81 §3 order (lifecycle order). */
export function statusCodes<M extends StatusMachine>(machine: M): StatusCode<M>[] {
    return Object.keys(STATUS_META[machine]) as StatusCode<M>[];
}
