package com.marianciuc.nexifly.orders.repository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.marianciuc.nexifly.orders.domain.entity.PriceAgreementEn;

public interface PriceAgreementRepository extends JpaRepository<PriceAgreementEn, UUID> {
    List<PriceAgreementEn> findByBuyerCompanyIdAndOfferIdIn(UUID buyerCompanyId, Collection<String> offerIds);

    /** Every period of one (buyer, seller, offer) agreement, oldest first. */
    List<PriceAgreementEn> findByBuyerCompanyIdAndSellerCompanyIdAndOfferIdOrderByValidFromAsc(
            UUID buyerCompanyId, UUID sellerCompanyId, String offerId);

    /** Agreements a company is a party of (buyer or seller), newest period first. */
    @Query("SELECT a FROM PriceAgreementEn a WHERE a.buyerCompanyId = :company OR a.sellerCompanyId = :company"
            + " ORDER BY a.offerId, a.validFrom DESC")
    List<PriceAgreementEn> findOfParty(@Param("company") UUID company);

    /**
     * Serialises upserts of one (buyer, seller, offer): the period checks read the other rows first, so two
     * concurrent imports must not both pass them (transaction-scoped advisory lock, released at commit).
     */
    @Query(value = "SELECT 1 FROM (SELECT pg_advisory_xact_lock(hashtextextended(:key, 0))) l", nativeQuery = true)
    Integer lockKey(@Param("key") String key);
}
