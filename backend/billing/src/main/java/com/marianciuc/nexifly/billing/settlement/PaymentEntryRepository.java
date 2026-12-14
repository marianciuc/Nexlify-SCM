package com.marianciuc.nexifly.billing.settlement;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PaymentEntryRepository extends JpaRepository<PaymentEntry, UUID> {

    Optional<PaymentEntry> findByIdAndCompanyId(UUID id, UUID companyId);

    boolean existsByCompanyIdAndBankReferenceAndStatus(UUID companyId, String bankReference, EntryStatus status);

    boolean existsByRegisterId(UUID registerId);

    boolean existsByRegisterIdAndPaymentDateGreaterThanEqual(UUID registerId, LocalDate day);

    /** The live storno of an entry (at most one, {@code uq_pe_storno}). */
    Optional<PaymentEntry> findFirstByReversesEntryIdAndStatus(UUID reversesEntryId, EntryStatus status);

    /** The live stornos of several entries at once (the journal list marks reversed rows without a query per row). */
    List<PaymentEntry> findByReversesEntryIdInAndStatus(java.util.Collection<UUID> reversesEntryIds, EntryStatus status);

    /** A register's documents (posted and cancelled) dated in {@code [from, to]}, by date then number (cash report lines). */
    List<PaymentEntry> findByRegisterIdAndPaymentDateBetweenOrderByPaymentDateAscNumberAsc(UUID registerId, LocalDate from,
                                                                                          LocalDate to);

    /** Posted payments of a counterparty with something left to allocate, newest first (rozrachunki card). */
    @Query("""
            select e from PaymentEntry e where e.companyId = :company and e.counterpartyId = :counterparty
              and e.status = com.marianciuc.nexifly.billing.settlement.EntryStatus.POSTED
              and e.allocatedAmount < e.amount
            order by e.paymentDate desc, e.number desc""")
    List<PaymentEntry> findUnallocatedOf(@Param("company") UUID company, @Param("counterparty") UUID counterparty,
                                         Pageable page);

    /** The latest payments of a counterparty, any status (rozrachunki card). */
    List<PaymentEntry> findByCompanyIdAndCounterpartyIdOrderByPaymentDateDescNumberDesc(UUID companyId,
                                                                                       UUID counterpartyId,
                                                                                       Pageable page);
}
