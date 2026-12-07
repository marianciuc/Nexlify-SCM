package com.marianciuc.nexifly.billing.direct;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface InvoiceAdvanceRepository extends JpaRepository<InvoiceAdvance, UUID> {

    List<InvoiceAdvance> findByInvoiceId(UUID invoiceId);

    List<InvoiceAdvance> findByInvoiceIdIn(Collection<UUID> invoiceIds);

    /** Deductions of the given advances made by settlement invoices that are not cancelled. */
    @Query("""
            select a from InvoiceAdvance a where a.advanceInvoiceId in :advances and exists (
                select 1 from Invoice i where i.id = a.invoiceId
                and i.status <> com.marianciuc.nexifly.billing.invoice.InvoiceStatus.CANCELLED)""")
    List<InvoiceAdvance> findLiveByAdvanceInvoiceIdIn(@Param("advances") Collection<UUID> advances);
}
