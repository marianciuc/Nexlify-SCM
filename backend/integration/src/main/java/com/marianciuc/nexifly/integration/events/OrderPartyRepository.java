package com.marianciuc.nexifly.integration.events;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface OrderPartyRepository extends JpaRepository<OrderPartyEn, UUID> {
}
