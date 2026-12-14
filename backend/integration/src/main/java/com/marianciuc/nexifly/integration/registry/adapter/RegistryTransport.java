package com.marianciuc.nexifly.integration.registry.adapter;

import com.marianciuc.nexifly.integration.registry.RegistryName;

/**
 * HTTP-level access to one registry: MOCK ({@link MockRegistryTransport}, WireMock-style stubs) or LIVE
 * ({@link LiveRegistryTransport}). Adapters build only the path from validated identifiers, never the host (A10).
 */
public interface RegistryTransport {

    Reply get(RegistryName registry, String pathAndQuery);

    record Reply(int status, String body) {
        public boolean ok() {
            return status >= 200 && status < 300;
        }

        public boolean notFound() {
            return status == 404;
        }
    }
}
