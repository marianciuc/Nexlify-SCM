package com.marianciuc.nexifly.users.subscription;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Lives here, not in {@code domain.Repositories}: domain.. stays free of Spring (T-ARCH-01, like {@code credit}). */
public interface CompanySubscriptionRepository extends JpaRepository<CompanySubscription, UUID> {

    /**
     * The row under {@code SELECT … FOR UPDATE}: every read-modify-write of a subscription (version bump, limit checks)
     * goes through it, so concurrent changes of one company are serialised. Needs an active transaction.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from CompanySubscription s where s.companyId = :companyId")
    Optional<CompanySubscription> findForUpdate(@Param("companyId") UUID companyId);

    @Query("select s from CompanySubscription s where s.publishedVersion < s.version")
    List<CompanySubscription> findUnpublished();

    /** Touches only {@code published_version} and never moves it backwards (a concurrent change may be newer). */
    @Modifying
    @Query("""
            update CompanySubscription s set s.publishedVersion = :version
            where s.companyId = :companyId and s.publishedVersion < :version""")
    int markPublished(@Param("companyId") UUID companyId, @Param("version") long version);
}
