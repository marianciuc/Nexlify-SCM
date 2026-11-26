package com.marianciuc.nexifly.billing.finance;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface BankTransferRepository extends JpaRepository<BankTransfer, UUID> {

    List<BankTransfer> findAllByOrderByBookedAtDescImportedAtDesc();
}
