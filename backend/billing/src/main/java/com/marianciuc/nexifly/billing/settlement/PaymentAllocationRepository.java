package com.marianciuc.nexifly.billing.settlement;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Allocations; every list is newest first ({@code created_at desc}, then id for a stable order). */
public interface PaymentAllocationRepository extends JpaRepository<PaymentAllocation, UUID> {

    Optional<PaymentAllocation> findByIdAndCompanyId(UUID id, UUID companyId);

    /** Live and released allocations where the payment is the source or the target. */
    @Query("select a from PaymentAllocation a where a.paymentId = :id or a.targetPaymentId = :id"
            + " order by a.createdAt desc, a.id desc")
    List<PaymentAllocation> findTouchingPayment(@Param("id") UUID paymentId);

    /** Live allocations where the payment is the source or the target. */
    @Query("select a from PaymentAllocation a where (a.paymentId = :id or a.targetPaymentId = :id)"
            + " and a.status = com.marianciuc.nexifly.billing.settlement.AllocationStatus.LIVE"
            + " order by a.createdAt desc, a.id desc")
    List<PaymentAllocation> findLiveTouchingPayment(@Param("id") UUID paymentId);

    @Query("select a from PaymentAllocation a where a.invoiceId = :id order by a.createdAt desc, a.id desc")
    List<PaymentAllocation> findOnInvoice(@Param("id") UUID invoiceId);

    @Query("select a from PaymentAllocation a where a.invoiceId = :id"
            + " and a.status = com.marianciuc.nexifly.billing.settlement.AllocationStatus.LIVE"
            + " order by a.createdAt desc, a.id desc")
    List<PaymentAllocation> findLiveOnInvoice(@Param("id") UUID invoiceId);

    @Query("select a from PaymentAllocation a where a.purchaseInvoiceId = :id order by a.createdAt desc, a.id desc")
    List<PaymentAllocation> findOnPurchaseInvoice(@Param("id") UUID purchaseInvoiceId);

    @Query("select a from PaymentAllocation a where a.purchaseInvoiceId = :id"
            + " and a.status = com.marianciuc.nexifly.billing.settlement.AllocationStatus.LIVE"
            + " order by a.createdAt desc, a.id desc")
    List<PaymentAllocation> findLiveOnPurchaseInvoice(@Param("id") UUID purchaseInvoiceId);
}
