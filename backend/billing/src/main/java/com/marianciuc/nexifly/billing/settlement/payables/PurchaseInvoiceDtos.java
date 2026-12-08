package com.marianciuc.nexifly.billing.settlement.payables;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.billing.settlement.SettlementDtos.AllocationView;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.PartyRef;

/**
 * Request and response records of the supplier invoice register (spec §7.4). Amounts are strings ({@code "1230.00"},
 * corrections signed), dates ISO strings in views. The frontend fixture honesty test parses this file: keep every
 * record {@code public} and without annotations.
 */
public final class PurchaseInvoiceDtos {

    private PurchaseInvoiceDtos() {
    }

    public record PurchaseInvoiceInput(UUID counterpartyId, String number, String ksefNumber, LocalDate issueDate,
                                       LocalDate receivedDate, LocalDate dueDate, String net, String vat, String gross,
                                       Boolean splitPayment, UUID purchaseOrderId, String note) {
    }

    /** A supplier's correction: signed amounts (a credit note is negative) and the reason. */
    public record PurchaseCorrectionInput(String number, LocalDate issueDate, String net, String vat, String gross,
                                          String reason) {
    }

    public record PurchaseInvoiceView(String id, String kind, String status, String number, String ksefNumber,
                                      PartyRef counterparty, String issueDate, String receivedDate, String dueDate,
                                      String net, String vat, String gross, String adjustments, String payable,
                                      String settled, String open, String paymentStatus, Integer daysOverdue,
                                      boolean splitPayment, OrderRef purchaseOrder, String note,
                                      List<PurchaseCorrectionRef> corrections, List<AllocationView> allocations,
                                      String createdAt, String createdByEmail, String cancelledAt, String cancelReason,
                                      PurchaseActions actions) {
    }

    public record OrderRef(String id, String number) {
    }

    public record PurchaseCorrectionRef(String id, String number, String issueDate, String gross, String reason,
                                        String status) {
    }

    public record PurchaseActions(boolean canEdit, boolean canEditAmounts, boolean canCorrect, boolean canCancel,
                                  boolean canPay, boolean canRefund) {
    }

    public record PurchaseInvoiceSummary(String id, String kind, String status, String number, String counterpartyId,
                                         String counterpartyName, String issueDate, String dueDate, String gross,
                                         String payable, String open, String paymentStatus, Integer daysOverdue,
                                         String purchaseOrderNumber) {
    }
}
