package com.marianciuc.nexifly.integration.apikey;

import java.util.UUID;

/**
 * Spring event: something outside the connections changed what a company's API keys may do (a new plan from
 * {@code CompanyEntitlementsChanged}, a blocked company); {@code ApiKeySync} re-publishes the company's Redis entries.
 * Lives in the leaf package {@code apikey} so that publishers need no dependency on {@code connection}.
 */
public record ApiKeysStale(UUID companyId) {
}
