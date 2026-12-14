package com.marianciuc.nexifly.integration.importing;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ExternalRefRepository extends JpaRepository<ExternalRefEn, ExternalRefEn.Key> {
}
