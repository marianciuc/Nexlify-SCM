package com.marianciuc.nexifly.users.support;

import java.time.Clock;
import java.util.UUID;

import com.marianciuc.nexifly.commons.context.CorrelationId;
import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.commons.context.TenantContext;
import com.marianciuc.nexifly.users.domain.AppUser;
import com.marianciuc.nexifly.users.domain.AuditEntry;
import com.marianciuc.nexifly.users.domain.Repositories.AppUserRepository;
import com.marianciuc.nexifly.users.domain.Repositories.AuditEntryRepository;
import org.springframework.stereotype.Component;

/** Writes immutable audit rows for administrative actions (SCR-725). Call inside the business transaction. */
@Component
public class AuditLog {

    private final AuditEntryRepository entries;
    private final AppUserRepository users;
    private final Clock clock;

    public AuditLog(AuditEntryRepository entries, AppUserRepository users, Clock clock) {
        this.entries = entries;
        this.users = users;
        this.clock = clock;
    }

    public void record(String action, String object) {
        CurrentUser current = TenantContext.current().orElse(null);
        AuditEntry e = new AuditEntry();
        e.setId(UUID.randomUUID());
        e.setAt(clock.instant());
        e.setAction(action);
        e.setObject(object == null ? "" : object);
        e.setCorrelationId(CorrelationId.currentOrNew().toString());
        if (current == null) {
            e.setActor("system");
        } else {
            e.setActor(users.findById(current.userId()).map(AppUser::fullName).filter(n -> !n.isBlank())
                    .orElse(current.userId().toString()));
            e.setRole(current.roles().stream().map(Role::parse).flatMap(java.util.Optional::stream)
                    .filter(Role::platformOnly).map(Role::code).findFirst().orElse(null));
        }
        entries.save(e);
    }

    public String actorName() {
        return TenantContext.current()
                .flatMap(c -> users.findById(c.userId()).map(AppUser::fullName))
                .filter(n -> !n.isBlank())
                .orElse("system");
    }
}
