package com.marianciuc.nexifly.orders.repository;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.marianciuc.nexifly.orders.domain.entity.PriceAgreementEn;

public interface PriceAgreementRepository extends JpaRepository<PriceAgreementEn, UUID> {
    List<PriceAgreementEn> findByBuyerCompanyIdAndOfferIdIn(UUID buyerCompanyId, java.util.Collection<String> offerIds);
}
