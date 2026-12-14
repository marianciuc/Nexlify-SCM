package com.marianciuc.nexifly.billing.commission;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface CommissionRateChangeRepository extends JpaRepository<CommissionRateChange, UUID> {

    List<CommissionRateChange> findAllByOrderByValidFromDescCreatedAtDesc();

    List<CommissionRateChange> findByCategoryIdOrderByValidFromDescCreatedAtDesc(String categoryId);
}
