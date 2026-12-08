package com.marianciuc.nexifly.analytics.forecast.service;

import java.util.UUID;

import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.commons.context.TenantContext;

/** Who started a run or changed a setting (spec §5.17); the nightly job is {@link #SYSTEM}. */
public record Actor(UUID id, String email) {

    public static final Actor SYSTEM = new Actor(null, "system");

    /** The caller of the request; a token without an e-mail is recorded by its user id. */
    public static Actor current() {
        CurrentUser user = TenantContext.require();
        String email = user.email() != null && !user.email().isBlank() ? user.email()
                : "user:" + user.userId();
        return new Actor(user.userId(), email);
    }
}
