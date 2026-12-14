package com.marianciuc.nexifly.billing.payment;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PaymentRepository extends JpaRepository<Payment, UUID> {

    List<Payment> findByInvoiceIdIn(Collection<UUID> invoiceIds);

    List<Payment> findByInvoiceId(UUID invoiceId);

    List<Payment> findByOrderPaymentId(UUID orderPaymentId);

    Optional<Payment> findByInvoiceIdAndBankReference(UUID invoiceId, String bankReference);

    @Query("select p from Payment p where p.status in :statuses and p.bookedAt >= :from and p.bookedAt < :to")
    List<Payment> findBookedBetween(@Param("statuses") Collection<Payment.Status> statuses,
                                    @Param("from") Instant from, @Param("to") Instant to);
}
