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
    Boxes,
    CalendarCheck,
    CalendarClock,
    Check,
    CircleCheck,
    CircleDashed,
    CircleDot,
    CircleX,
    Clock,
    CreditCard,
    ExternalLink,
    FileDiff,
    FilePen,
    FileText,
    FileUp,
    Forklift,
    Grid3x3,
    Hourglass,
    Inbox,
    Info,
    ListOrdered,
    Loader,
    Lock,
    type LucideIcon,
    Mail,
    MailQuestion,
    Megaphone,
    Merge,
    MessageSquareWarning,
    MessagesSquare,
    Package,
    PackageCheck,
    PackageOpen,
    PackageX,
    Pause,
    PenLine,
    Pencil,
    RefreshCw,
    Route,
    Send,
    ShieldAlert,
    ShieldCheck,
    ShieldQuestion,
    Star,
    Tag,
    TimerOff,
    TriangleAlert,
    Truck,
    Wrench,
    X,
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
        /** Seller-side draft (not sent yet). */
        DRAFT: ['neutral'],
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
        /** Case-level states of the SCR-711 queue: document request (DLG-711), blocking registry flag (37 §5). */
        NEEDS_INFO: ['info', MailQuestion],
        BLOCKING_FLAG: ['danger', Ban],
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
        DRAFT: ['neutral', Pencil],
        POSTED: ['success', Lock],
        CANCELLED: ['muted', Ban],
    },
} as const satisfies Record<string, Record<string, Def>>;

/**
 * Status sets of Figma screens that 81 §3 does not list (Figma chip tone + icon). Same rule: one place per set,
 * labels in `status.{machine}.{CODE}`.
 */
const SCREEN_MACHINES = {
    // logistics (SCR-404/407/408/411/414/416)
    deliveryRisk: {LOW: ['success', Check], MEDIUM: ['warning', TriangleAlert], HIGH: ['danger', TriangleAlert]},
    vehicle: {AVAILABLE: ['success', Check], ON_ROUTE: ['progress', Truck], SERVICE: ['warning', Wrench], RETIRED: ['muted', Ban]},
    fleetDriver: {ACTIVE: ['success', Check], ON_ROUTE: ['progress', Truck], INVITED: ['info', Mail], INACTIVE: ['muted', Pause]},
    transportDocument: {
        ISSUED: ['info', FileText],
        SIGNED: ['success', PenLine],
        DONE: ['success', CircleCheck],
        APPROVED: ['success', Lock],
        DELIVERED: ['success', CircleCheck],
    },
    poolTransfer: {INSERTED: ['success', Check], IN_POOL: ['info', CircleDashed], NOT_INSERTABLE: ['danger', TriangleAlert]},
    tripStop: {PENDING: ['neutral'], PICKED_UP: ['success'], DELIVERED: ['success'], DELIVERY_FAILED: ['danger']},
    // courier parcels (WS-7)
    courier: {
        CREATED: ['neutral', Clock],
        LABEL_READY: ['info', Tag],
        IN_TRANSIT: ['progress', Truck],
        OUT_FOR_DELIVERY: ['progress', Truck],
        READY_FOR_PICKUP: ['warning', PackageCheck],
        DELIVERED: ['success', CircleCheck],
        RETURNED: ['warning', RefreshCw],
        CANCELLED: ['muted', Ban],
        FAILED: ['danger', TriangleAlert],
    },
    // Sprzedaż (SCR-213/204/215/226)
    salesStage: {
        risk: ['danger', ShieldAlert],
        new: ['warning', Inbox],
        toPick: ['info', PackageOpen],
        ready: ['success', PackageCheck],
        shipped: ['progress', Truck],
        delivered: ['success', CircleCheck],
        completed: ['muted', BadgeCheck],
        disputed: ['danger', TriangleAlert],
        cancelled: ['muted', CircleX],
    },
    sellerInvoice: {PAID: ['success', CircleCheck], ISSUED: ['info', Hourglass], PARTIALLY_PAID: ['warning', CircleDashed], CORRECTED: ['neutral', FileText]},
    priceList: {ACTIVE: ['success', CircleCheck], DRAFT: ['neutral', Pencil], EXPIRED: ['muted', TimerOff]},
    /** `SCHEDULED` label takes `{date}`. */
    contract: {ACTIVE: ['success', CircleCheck], SCHEDULED: ['info', CalendarClock], ENDED: ['muted', CircleX]},
    // finance (SCR-731/732)
    commission: {ACCRUED: ['warning', Hourglass], INVOICED: ['success', Check], CORRECTION: ['info', FileDiff]},
    bankTransfer: {TO_ASSIGN: ['warning', ExternalLink], NO_MATCH: ['danger', CircleX], ASSIGNED: ['success', Check]},
    // warehouse (SCR-303/304/312/319)
    stocktakeLine: {
        PENDING: ['neutral', CircleDashed],
        MATCH: ['success', Check],
        TOLERANCE: ['success', Check],
        RECOUNT: ['warning', RefreshCw],
        RESERVED: ['danger', TriangleAlert],
        CONFIRMED: ['warning', FileDiff],
    },
    /** `AVAILABLE` = SCR-304 header wording of ACTIVE; `EXPIRING` derived (≤ 30 days to expiry). */
    batch: {
        ACTIVE: ['success', Check],
        AVAILABLE: ['success', Boxes],
        EXPIRING: ['warning', AlarmClock],
        BLOCKED: ['danger', Lock],
        CONSUMED: ['neutral', Package],
        RECALLED: ['danger', Megaphone],
    },
    loadingDocument: {READY: ['success', CircleCheck], TO_SIGN: ['neutral', PenLine], SIGNED: ['success', CircleCheck]},
    // platform (SCR-703/723)
    disputeQueue: {OPEN: ['info', Clock], UNDER_REVIEW: ['warning', Hourglass], OVERDUE: ['danger', Clock], RESOLVED: ['success', CircleCheck]},
    duplicatePair: {PENDING: ['warning', Merge], DIFFERENT: ['muted', X], MERGED: ['success']},
    // buyer RFQ wizard (SCR-116, DLG-112)
    /** `BELOW` label takes `{min}`. */
    rfqSeller: {INVITED: ['info', Mail], CATEGORY: ['neutral', Tag], OUT: ['muted', Ban], BELOW: ['muted', Ban]},
    csvLine: {MATCHED: ['success', CircleCheck], DESCRIPTIVE: ['info', FileText], NO_QUANTITY: ['danger', CircleX], NO_NAME: ['danger', CircleX]},
    // company workspace (SCR-802/803/804/806/810/811)
    companyDocument: {
        ACCEPTED: ['success', CircleCheck],
        UPLOADED: ['info', FileUp],
        REJECTED: ['danger', CircleX],
        MISSING: ['warning', CircleDashed],
        OPTIONAL: ['neutral', CircleDashed],
    },
    bankWhitelist: {MATCH: ['success'], CHECKING: ['warning'], MISMATCH: ['danger']},
    /** Labels have a feminine `_f` context; `INVITED_hours` adds the expiry. */
    employee: {ACTIVE: ['success', Check], INVITED: ['info', Mail], DEACTIVATED: ['neutral', Ban]},
    webhook: {ACTIVE: ['success', Check], RETRYING: ['warning', RefreshCw], DISABLED: ['neutral', Ban]},
    /** `RETRYING` label takes `{time}`; `RETRYING_plain` without it. */
    webhookDelivery: {DELIVERED: ['success', Check], RETRYING: ['warning', RefreshCw], FAILED: ['danger', CircleX]},
    integrationConnection: {ACTIVE: ['success', Check], REVOKED: ['neutral', Ban]},
} as const satisfies Record<string, Record<string, Def>>;

/** Every registered status set: 81 §3 machines + screen sets. */
const ALL_MACHINES = {...MACHINES, ...SCREEN_MACHINES};

type Machines = typeof ALL_MACHINES;
export type StatusMachine = keyof Machines;
export type StatusCode<M extends StatusMachine> = keyof Machines[M] & string;

export interface StatusMeta {
    tone: StatusTone;
    icon: LucideIcon;
    /** i18n key: `status.{machine}.{CODE}` */
    labelKey: string;
}

export type StatusRegistry = {[M in StatusMachine]: Record<StatusCode<M>, StatusMeta>};

export const STATUS_MACHINES = Object.keys(ALL_MACHINES) as StatusMachine[];

/** The state machines of vault 81 §3 (the rest are screen status sets). */
export const VAULT_MACHINES = Object.keys(MACHINES) as StatusMachine[];

export const STATUS_META: StatusRegistry = Object.fromEntries(
    STATUS_MACHINES.map(machine => [
        machine,
        Object.fromEntries(
            Object.entries(ALL_MACHINES[machine] as Record<string, Def>).map(([code, [tone, icon]]) => [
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

// ------------------------------------------------------------------------------- swatch form (RAL brief)

/** Swatch form = state (never colour alone): solid done/live · hatched pending · outline idle · struck cancelled. */
export type SwatchForm = 'solid' | 'hatched' | 'outline' | 'struck';

const STRUCK_CODE = /CANCEL|VOID|REJECT|EXPIR|WITHDRAW|REVOKED/;

/** Tone → swatch form; a muted status whose code means cancelled/void/rejected/expired/withdrawn is struck. */
export function swatchForm(tone: StatusTone, code?: string): SwatchForm {
    switch (tone) {
        case 'success':
        case 'info':
        case 'danger':
            return 'solid';
        case 'progress':
        case 'warning':
            return 'hatched';
        case 'muted':
            return code && STRUCK_CODE.test(code.toUpperCase()) ? 'struck' : 'outline';
        default:
            return 'outline';
    }
}

/** Utility class per swatch form (defined in styles.css). */
export const SWATCH_FORM_CLASS: Record<SwatchForm, string> = {
    solid: 'swatch-solid',
    hatched: 'swatch-hatched',
    outline: 'swatch-outline',
    struck: 'swatch-struck',
};

/**
 * Small-tile hatch (≤ 16 px): the `swatch-hatched` utility's 2/3 px rhythm blurs to a tint at 1x, so tiles draw
 * 2 px stripes on a 6 px period over a clear ground — two to three stripes that stay legible.
 */
export const SWATCH_TILE_HATCH = {
    backgroundColor: 'transparent',
    backgroundImage: 'repeating-linear-gradient(45deg, var(--swatch, currentColor) 0 1.5px, transparent 1.5px 3.5px)',
} as const;

/** Enamel CSS custom property per tone (the swatch tile colour). */
export const TONE_SWATCH: Record<StatusTone, string> = {
    neutral: 'var(--status-neutral-border)',
    info: 'var(--status-info-border)',
    progress: 'var(--status-progress-border)',
    warning: 'var(--status-warning-border)',
    success: 'var(--status-success-border)',
    danger: 'var(--status-danger-border)',
    muted: 'var(--status-muted-border)',
};
