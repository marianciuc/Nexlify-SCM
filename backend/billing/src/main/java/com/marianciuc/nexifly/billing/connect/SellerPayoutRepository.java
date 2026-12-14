package com.marianciuc.nexifly.billing.connect;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface SellerPayoutRepository extends JpaRepository<SellerPayout, String> {

    List<SellerPayout> findByCompanyIdOrderByCreatedAtDesc(UUID companyId);
}
