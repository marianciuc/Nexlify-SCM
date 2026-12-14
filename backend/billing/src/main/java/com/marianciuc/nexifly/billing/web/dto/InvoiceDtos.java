package com.marianciuc.nexifly.billing.web.dto;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;

/** {@code frontend/src/api/orders/buyer-docs-types.ts} — field names and unions 1:1. Money = decimal strings. */
public final class InvoiceDtos {

    private InvoiceDtos() {
    }

    /** {@code InvoiceParty}. */
    public record InvoiceParty(String name, String nip, String iban) {
    }

    /** {@code BuyerInvoiceLine}. */
    public record BuyerInvoiceLine(String name, Number quantity, String unit, String unitPrice, Number vatRate, String net) {
    }

    /** {@code BuyerInvoicePayment}: method card|p24|transfer, status BOOKED|PENDING. */
    public record BuyerInvoicePayment(String id, String at, String method, String reference, String amount, String status) {
    }

    /** {@code BuyerInvoiceCorrection}: gross is negative. */
    public record BuyerInvoiceCorrection(String number, String gross, String at, String disputeNumber) {
    }

    /** {@code BuyerInvoice}: {@code id} = number (the route param), kind GOODS|TRANSPORT|CORRECTION. */
    public record BuyerInvoice(
            String id,
            String number,
            String kind,
            InvoiceParty issuer,
            String orderId,
            String orderNumber,
            String sellerName,
            String issuedAt,
            String saleDate,
            String dueAt,
            List<BuyerInvoiceLine> lines,
            String net,
            String vat,
            String gross,
            String paid,
            String balance,
            String status,
            List<BuyerInvoicePayment> payments,
            List<BuyerInvoiceCorrection> corrections,
            @JsonInclude(JsonInclude.Include.NON_NULL) String correctsNumber,
            String ksef,
            boolean payable) {
    }

    /** {@code BuyerCreditProfile} (SCR-125). */
    public record BuyerCreditProfile(String kybRisk, boolean kybVerified, String tier, int paymentWindowHours) {
    }
}
