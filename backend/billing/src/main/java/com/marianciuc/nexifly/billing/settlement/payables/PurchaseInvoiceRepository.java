package com.marianciuc.nexifly.billing.settlement.payables;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Supplier invoices and their corrections; always read inside a company (never a bare id from a request). */
public interface PurchaseInvoiceRepository extends JpaRepository<PurchaseInvoice, UUID> {

    Optional<PurchaseInvoice> findByIdAndCompanyId(UUID id, UUID companyId);

    /** A registered document of the supplier with this number other than {@code self} (null: none). */
    @Query("select count(p) > 0 from PurchaseInvoice p where p.companyId = :company and p.counterpartyId = :supplier"
            + " and p.number = :number and p.status = 'REGISTERED' and (:self is null or p.id <> :self)")
    boolean numberTaken(@Param("company") UUID company, @Param("supplier") UUID supplier,
                        @Param("number") String number, @Param("self") UUID self);

    /** Every correction of {@code originalIds}, live and cancelled, oldest first. */
    @Query("select p from PurchaseInvoice p where p.correctsId in :ids order by p.issueDate, p.createdAt, p.id")
    List<PurchaseInvoice> findCorrectionsOf(@Param("ids") Collection<UUID> originalIds);

    /** The live corrections of one invoice. */
    @Query("select p from PurchaseInvoice p where p.correctsId = :id and p.status = 'REGISTERED'"
            + " order by p.issueDate, p.createdAt, p.id")
    List<PurchaseInvoice> findLiveCorrectionsOf(@Param("id") UUID originalId);
}
