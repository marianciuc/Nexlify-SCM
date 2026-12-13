package com.marianciuc.nexifly.logistic.domain.repo;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.marianciuc.nexifly.logistic.domain.Enums.DocumentKind;
import com.marianciuc.nexifly.logistic.domain.TransportDocumentEn;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TransportDocumentRepository extends JpaRepository<TransportDocumentEn, UUID> {
    Optional<TransportDocumentEn> findByCarrierCompanyIdAndNumber(UUID carrierCompanyId, String number);

    List<TransportDocumentEn> findByTripIdOrderByCreatedAt(UUID tripId);

    List<TransportDocumentEn> findByTripIdInOrderByCreatedAt(Collection<UUID> tripIds);

    List<TransportDocumentEn> findByTripIdAndKind(UUID tripId, DocumentKind kind);
}
