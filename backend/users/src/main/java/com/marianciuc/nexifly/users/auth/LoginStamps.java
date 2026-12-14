package com.marianciuc.nexifly.users.auth;

import com.marianciuc.nexifly.users.domain.AppUser;
import java.time.Instant;
import java.util.UUID;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

/**
 * Login timestamp only: a bulk update that bypasses the entity version, so concurrent logins of the same user
 * (several tabs, E2E helpers) never fail with an optimistic-lock conflict on {@code users.version}.
 */
interface LoginStamps extends Repository<AppUser, UUID> {

    @Modifying(flushAutomatically = true)
    @Transactional
    @Query("update AppUser u set u.lastLoginAt = :at where u.id = :id")
    int touch(@Param("id") UUID id, @Param("at") Instant at);
}
