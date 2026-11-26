package com.marianciuc.nexifly.integration.connection;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface MappingProfileRepository extends JpaRepository<MappingProfileEn, UUID> {

    Optional<MappingProfileEn> findFirstByConnectionIdAndEntityOrderByVersionDesc(UUID connectionId, String entity);
}
