package com.marianciuc.nexifly.logistic.crew;

import java.util.UUID;

import com.marianciuc.nexifly.logistic.domain.CrewRatesEn;
import org.springframework.data.jpa.repository.JpaRepository;

/** Kept next to its service: {@code domain..} is Spring-free (T-ARCH-01a). */
public interface CrewRatesRepository extends JpaRepository<CrewRatesEn, UUID> {
}
