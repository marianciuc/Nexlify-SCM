package com.marianciuc.nexifly.billing.ksef;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.marianciuc.nexifly.billing.ksef.KsefStateMachine.SubmissionState;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface KsefSubmissionRepository extends JpaRepository<KsefSubmission, UUID> {

    /** A due submission with what the job needs to order the sends of a company (its invoice's issue order). */
    interface Due {
        UUID getId();

        SubmissionState getState();

        UUID getCompanyId();

        Instant getIssuedAt();

        String getNumber();
    }

    Optional<KsefSubmission> findByInvoiceId(UUID invoiceId);

    /** The due submissions in the given states, oldest due first; served by {@code idx_ksef_submissions_due}. */
    @Query("""
            select s.id as id, s.state as state, s.companyId as companyId, i.issuedAt as issuedAt, i.number as number
            from KsefSubmission s, Invoice i
            where i.id = s.invoiceId and s.state in :states and s.nextAttemptAt <= :now
            order by s.nextAttemptAt, s.id""")
    List<Due> findDue(@Param("states") Collection<SubmissionState> states, @Param("now") Instant now, Pageable page);
}
