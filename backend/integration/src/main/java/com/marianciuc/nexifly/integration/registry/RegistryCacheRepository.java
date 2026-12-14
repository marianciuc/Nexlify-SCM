package com.marianciuc.nexifly.integration.registry;

import org.springframework.data.jpa.repository.JpaRepository;

public interface RegistryCacheRepository extends JpaRepository<RegistryCacheEn, RegistryCacheEn.Key> {
}
