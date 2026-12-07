package com.marianciuc.nexifly.billing.settlement;

import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface PaymentEntryRepository extends JpaRepository<PaymentEntry, UUID> {

    Optional<PaymentEntry> findByIdAndCompanyId(UUID id, UUID companyId);

    boolean existsByCompanyIdAndBankReferenceAndStatus(UUID companyId, String bankReference, EntryStatus status);

    boolean existsByRegisterId(UUID registerId);

    boolean existsByRegisterIdAndPaymentDateGreaterThanEqual(UUID registerId, LocalDate day);

    /** The live storno of an entry (at most one, {@code uq_pe_storno}). */
    Optional<PaymentEntry> findFirstByReversesEntryIdAndStatus(UUID reversesEntryId, EntryStatus status);
}
