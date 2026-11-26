package com.marianciuc.nexifly.notification.domain;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface RecipientRepository extends JpaRepository<RecipientEn, UUID> {

    List<RecipientEn> findByCompanyIdAndActiveTrue(UUID companyId);
}
