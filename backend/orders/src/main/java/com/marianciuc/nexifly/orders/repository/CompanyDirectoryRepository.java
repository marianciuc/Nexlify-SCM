package com.marianciuc.nexifly.orders.repository;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.marianciuc.nexifly.orders.domain.entity.CompanyDirectoryEn;

public interface CompanyDirectoryRepository extends JpaRepository<CompanyDirectoryEn, UUID> {

    Optional<CompanyDirectoryEn> findFirstByNip(String nip);
}
