package com.marianciuc.nexifly.users.subscription;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Lives here, not in {@code domain.Repositories}: domain.. stays free of Spring (T-ARCH-01, like {@code credit}). */
public interface CompanySubscriptionRepository extends JpaRepository<CompanySubscription, UUID> {

    @Query("select s from CompanySubscription s where s.publishedVersion < s.version")
    List<CompanySubscription> findUnpublished();

    /** Touches only {@code published_version} and never moves it backwards (a concurrent change may be newer). */
    @Modifying
    @Query("""
            update CompanySubscription s set s.publishedVersion = :version
            where s.companyId = :companyId and s.publishedVersion < :version""")
    int markPublished(@Param("companyId") UUID companyId, @Param("version") long version);
}
