package com.marianciuc.nexifly.billing.connect;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface SellerAccountRepository extends JpaRepository<SellerAccount, UUID> {

    Optional<SellerAccount> findByAccountId(String accountId);
}
