package com.marianciuc.nexifly.billing.invoice;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface InvoiceRepository extends JpaRepository<Invoice, UUID> {

    List<Invoice> findByNumber(String number);

    List<Invoice> findByOrderIdOrderByKindAsc(UUID orderId);

    List<Invoice> findByOrderNumber(String orderNumber);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select i from Invoice i where i.orderId = :orderId order by i.kind")
    List<Invoice> lockByOrderId(@Param("orderId") UUID orderId);

    Optional<Invoice> findByOrderIdAndKind(UUID orderId, InvoiceKind kind);

    Optional<Invoice> findByTransferId(UUID transferId);

    List<Invoice> findByCorrectsInvoiceIdIn(Collection<UUID> ids);

    @Query("select i from Invoice i where i.buyerCompanyId = :company and i.kind in :kinds order by i.issuedAt desc, i.number")
    List<Invoice> findForBuyer(@Param("company") UUID company, @Param("kinds") Collection<InvoiceKind> kinds);

    @Query("select i from Invoice i where i.issuerCompanyId = :company and i.kind in :kinds order by i.issuedAt desc, i.number")
    List<Invoice> findForIssuer(@Param("company") UUID company, @Param("kinds") Collection<InvoiceKind> kinds);

    @Query("select i from Invoice i where i.status in :statuses and i.kind in :kinds and i.dueAt < :now")
    List<Invoice> findDue(@Param("statuses") Collection<InvoiceStatus> statuses, @Param("kinds") Collection<InvoiceKind> kinds,
                          @Param("now") Instant now);

    /** Marketplace invoices only: direct invoices are not platform business. */
    @Query("select i from Invoice i where i.issuedAt >= :from and i.issuedAt < :to and i.kind in ("
            + "com.marianciuc.nexifly.billing.invoice.InvoiceKind.GOODS, com.marianciuc.nexifly.billing.invoice.InvoiceKind.TRANSPORT, "
            + "com.marianciuc.nexifly.billing.invoice.InvoiceKind.COMMISSION, com.marianciuc.nexifly.billing.invoice.InvoiceKind.CORRECTION)")
    List<Invoice> findIssuedBetween(@Param("from") Instant from, @Param("to") Instant to);

    Optional<Invoice> findByKindAndIssuerCompanyIdAndBuyerCompanyIdAndPeriod(InvoiceKind kind, UUID issuer, UUID buyer, String period);

    long countByKindAndPeriod(InvoiceKind kind, String period);
}
