package com.marianciuc.nexifly.notification.domain;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface PreferencesRepository extends JpaRepository<PreferencesEn, UUID> {
}
