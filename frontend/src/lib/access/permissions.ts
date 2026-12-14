/**
 * Operation matrix from vault 10-Requirements/03 §5.1 (edition 2, ADR-031).
 * The UI uses it to hide what the server would reject; the server still enforces every rule.
 *
 * Rules: 'all' ✅ · 'own' 🔒own (own company) · 'side' 🔒side (party to the deal) ·
 * 'assigned' 🔒assigned (assigned driver) · 'read' 👁 (read-only).
 * `can('x')` requires a write rule; `can('x:read')` accepts read-only access too.
 */
import type { RoleCode } from './roles';

export type AccessRule = 'all' | 'own' | 'side' | 'assigned' | 'read';

const OWN_COMPANY_SIDE = { OWN: 'side', BUY: 'side', SAL: 'side', WOP: 'side', WSV: 'side', CFN: 'side' } as const;

export const PERMISSION_MATRIX = {
  'catalog.view': {
    OWN: 'all', BUY: 'all', SAL: 'all', WOP: 'all', WSV: 'all', CFN: 'all',
    ADM: 'all', VER: 'all', CAT: 'all', PLN: 'all', DSP: 'all', FIN: 'all', MOD: 'all',
  },
  'product.propose': { SAL: 'own' },
  'catalog.moderate': { CAT: 'all', ADM: 'read', MOD: 'read' },
  'offer.manage': { OWN: 'own', SAL: 'own', CFN: 'read', MOD: 'read' },
  'price.belowMargin': { OWN: 'own' },
  'commission.rate': { ADM: 'all', FIN: 'all' },
  'warehouse.manage': { OWN: 'own', WOP: 'own', WSV: 'own', PLN: 'read', DSP: 'read', MOD: 'read' },
  /** Edit, archive, restore, units and stock levels of a product (`Roles.PRODUCT_WRITE`). */
  'product.manage': { OWN: 'own', WSV: 'own' },
  /** Create a product (`Roles.PRODUCT_CREATE`: the operator may too, e.g. while receiving goods). */
  'product.create': { OWN: 'own', WSV: 'own', WOP: 'own' },
  /** Move a batch to another location (`Roles.BATCH_MOVE`). */
  'batch.move': { OWN: 'own', WSV: 'own', WOP: 'own' },
  'stock.view': { OWN: 'own', SAL: 'own', WOP: 'own', WSV: 'own', CFN: 'own', MOD: 'read' },
  'stock.viewCost': { OWN: 'own', SAL: 'own', WSV: 'own', CFN: 'own' },
  /** Label PDFs (`LabelController`: `PRODUCT_READ` = admin, supervisor, operator, sales manager, finance). */
  'labels.print': { OWN: 'own', WSV: 'own', WOP: 'own', SAL: 'own', CFN: 'own' },
  /** Direct sales and purchases (WS-2, `Roles.TRADE_READ`): counterparties, orders, documents of an order. */
  'trade.read': { OWN: 'own', WSV: 'own', WOP: 'own', SAL: 'own', BUY: 'own', CFN: 'own' },
  /** Create and edit counterparties (`Roles.COUNTERPARTY_WRITE`). */
  'counterparty.manage': { OWN: 'own', WSV: 'own', SAL: 'own', BUY: 'own' },
  /** Sales orders and trade price lists (`Roles.SALES_WRITE`). */
  'sales.manage': { OWN: 'own', WSV: 'own', SAL: 'own' },
  /** Purchase orders (`Roles.PURCHASE_WRITE`). */
  'purchase.manage': { OWN: 'own', WSV: 'own', BUY: 'own' },
  /** Purchase-order PDF (`Roles.PURCHASE_PDF`: it prints prices). */
  'purchase.pdf': { OWN: 'own', WSV: 'own', BUY: 'own', CFN: 'own' },
  /** Sales and purchase reports (`Roles.TRADE_REPORT`). */
  'trade.report': { OWN: 'own', WSV: 'own', SAL: 'own', BUY: 'own', CFN: 'own' },
  /** Trade prices, margins and turnover: the keys are absent from the API answers of a plain warehouse operator. */
  'trade.price.view': { OWN: 'own', WSV: 'own', SAL: 'own', BUY: 'own', CFN: 'own' },
  /** Direct invoices of the company's own sales orders (WS-3, billing `DirectInvoiceRoles.READ`: no buttons for WSV). */
  'invoice.read': { OWN: 'own', WSV: 'own', SAL: 'own', CFN: 'own' },
  /** Issue, cancel and correct direct invoices (`DirectInvoiceRoles.ISSUE`). */
  'invoice.manage': { OWN: 'own', SAL: 'own', CFN: 'own' },
  /** Invoice settings: payment method, VAT-exemption basis (`DirectInvoiceRoles.SETTINGS_WRITE`). */
  'invoice.settings': { OWN: 'own', CFN: 'own' },
  /** KSeF switch and credentials (`KsefRoles.KSEF_ADMIN`: the company admin only; CFN reads). */
  'ksef.manage': { OWN: 'own' },
  /** Cash desk, payment journal and rozrachunki (WS-4, billing `SettlementRoles.READ`): no purchaser, no operator. */
  'finance.read': { OWN: 'own', CFN: 'own', SAL: 'own', WSV: 'own' },
  /** KP/KW, bank payments, allocations, release, cancel in the open period, "Wezwanie do zapłaty" (`SettlementRoles.OPERATE`). */
  'finance.operate': { OWN: 'own', CFN: 'own', SAL: 'own', WSV: 'own' },
  /** Cash registers, closing a cash report (RK), storno (`SettlementRoles.MANAGE`). */
  'finance.manage': { OWN: 'own', CFN: 'own' },
  /** Reopening a closed cash report (`SettlementRoles.REOPEN`: the company admin only). */
  'finance.reopen': { OWN: 'own' },
  /** Reading supplier invoices (`SettlementRoles.PAYABLES_READ`: the purchaser reads them, but no payments). */
  'payables.read': { OWN: 'own', CFN: 'own', SAL: 'own', WSV: 'own', BUY: 'own' },
  /** Register, edit, correct and cancel supplier invoices (`SettlementRoles.PAYABLES`). */
  'payables.manage': { OWN: 'own', CFN: 'own', WSV: 'own', BUY: 'own' },
  /** The finance action log (`SettlementRoles.AUDIT`). */
  'finance.audit': { OWN: 'own', CFN: 'own' },
  /** Forecast, replenishment, stock health, purchase prices and costs (WS-5, analytics `ForecastRoles.READ`): no operator. */
  'analysis.read': { OWN: 'own', WSV: 'own', SAL: 'own', CFN: 'own', BUY: 'own' },
  /** "Przelicz teraz", forecast settings of the company and of a product (`ForecastRoles.MANAGE`). */
  'analysis.manage': { OWN: 'own', WSV: 'own', BUY: 'own' },
  'warehouseDocs.manage': { WOP: 'own', WSV: 'own' },
  'warehouseDocs.approve': { WSV: 'own', CFN: 'own' },
  /** Accept / dismiss a mix-up hint (`Roles.MIXUP_DECIDE`: supervisor, finance, company admin). */
  'mixup.decide': { OWN: 'own', WSV: 'own', CFN: 'own' },
  /** Opening-stock import (integration `OpeningStockController`: company admin, warehouse supervisor). */
  'openingStock.import': { OWN: 'own', WSV: 'own' },
  'rebalance.approve': { OWN: 'own', WSV: 'own', PLN: 'read' },
  'checkout': { OWN: 'own', BUY: 'own', CFN: 'own' },
  'rfq.manage': { OWN: 'own', BUY: 'own', MOD: 'read' },
  'rfq.bid': { OWN: 'own', SAL: 'own', MOD: 'read' },
  'order.view': { ...OWN_COMPANY_SIDE, PLN: 'all', DSP: 'all', FIN: 'all', MOD: 'all' },
  'fulfillment.manage': { WOP: 'side', WSV: 'side', DSP: 'read' },
  'riskReview.decide': { FIN: 'all', MOD: 'all' },
  'planning.run': { PLN: 'all', DSP: 'all', FLM: 'own', OWN: 'own', MOD: 'read' },
  'planning.settings': { PLN: 'all', ADM: 'read', DSP: 'read', FLM: 'own', OWN: 'own' },
  'fleet.manage': { PLN: 'all', DSP: 'all', FLM: 'own', OWN: 'own', ADM: 'read', MOD: 'read' },
  'trip.execute': { DSP: 'all', DRV: 'assigned', FDR: 'assigned' },
  /** Section "Transport" of a partner company: fleet, drivers, depots, planning, trips (WS-6; COMPANY_ADMIN acts as FLEET_MANAGER). */
  'transport.manage': { FLM: 'own', OWN: 'own' },
  'hub.operate': { HUB: 'all', PLN: 'read', DSP: 'read' },
  'transportDocs.view': { ...OWN_COMPANY_SIDE, PLN: 'all', DSP: 'all', HUB: 'all', DRV: 'assigned', FDR: 'assigned', FLM: 'own', MOD: 'all' },
  'invoice.view': { OWN: 'side', BUY: 'side', SAL: 'side', CFN: 'side', FIN: 'all', MOD: 'all' },
  'transfer.goods': { OWN: 'own', SAL: 'own', CFN: 'own' },
  'transfer.platform': { FIN: 'all' },
  'dispute.resolve': { MOD: 'all', FIN: 'read' },
  'profit.view': { OWN: 'own', SAL: 'own', WSV: 'own', CFN: 'own' },
  'platformRevenue.view': { ADM: 'all', PLN: 'all', FIN: 'all' },
  'risk.viewOwn': { OWN: 'own', BUY: 'own', CFN: 'own' },
  'risk.viewAny': { VER: 'all', FIN: 'all', MOD: 'all' },
  'kyb.submit': { OWN: 'own' },
  'kyb.review': { VER: 'all', ADM: 'read', MOD: 'read' },
  'company.block': { MOD: 'all' },
  'company.users': { OWN: 'own', MOD: 'read' },
  'platform.users': { ADM: 'all' },
  'integrations.manage': { OWN: 'own' },
  'audit.view': { ADM: 'all', MOD: 'all' },
  'notifications.view': {
    OWN: 'all', BUY: 'all', SAL: 'all', WOP: 'all', WSV: 'all', CFN: 'all', ADM: 'all', VER: 'all',
    CAT: 'all', PLN: 'all', DSP: 'all', HUB: 'all', DRV: 'all', FLM: 'all', FDR: 'all', FIN: 'all', MOD: 'all',
  },
} as const satisfies Record<string, Partial<Record<RoleCode, AccessRule>>>;

export type MatrixPermission = keyof typeof PERMISSION_MATRIX;
