package com.marianciuc.nexifly.users.subscription;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface CompanySubscriptionHistoryRepository extends JpaRepository<CompanySubscriptionHistory, UUID> {
}
