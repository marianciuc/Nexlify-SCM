package com.marianciuc.nexifly.integration.registry;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

import com.marianciuc.nexifly.integration.registry.adapter.RegistryTransports;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Runs the registry adapters for one NIP (note 24 §5.5): white list, REGON and VIES in parallel, then KRS or CEIDG
 * by the legal form REGON reports; every call has its own timeout (10 s) and ends as FOUND / NOT_FOUND / UNAVAILABLE.
 * The 24 h cache is consulted first unless {@code refresh} (monitoring wants fresh data).
 */
public class RegistryCheckRunner {

    private static final Logger log = LoggerFactory.getLogger(RegistryCheckRunner.class);

    private final RegistryPorts.VatWhiteListPort whiteList;
    private final RegistryPorts.RegonPort regon;
    private final RegistryPorts.KrsPort krs;
    private final RegistryPorts.CeidgPort ceidg;
    private final RegistryPorts.ViesPort vies;
    private final RegistryTransports transports;
    private final RegistryCache cache;
    private final ExecutorService executor;
    private final Duration timeout;
    private final Clock clock;

    public RegistryCheckRunner(RegistryPorts.VatWhiteListPort whiteList, RegistryPorts.RegonPort regon,
                               RegistryPorts.KrsPort krs, RegistryPorts.CeidgPort ceidg, RegistryPorts.ViesPort vies,
                               RegistryTransports transports, RegistryCache cache, ExecutorService executor,
                               Duration timeout, Clock clock) {
        this.whiteList = whiteList;
        this.regon = regon;
        this.krs = krs;
        this.ceidg = ceidg;
        this.vies = vies;
        this.transports = transports;
        this.cache = cache;
        this.executor = executor;
        this.timeout = timeout;
        this.clock = clock;
    }

    /** Full KYB check: VAT_WHITELIST, REGON, KRS or CEIDG, VIES (VIES is always asked; users scores it only for euTrade). */
    public List<RegistryResult> check(String nip, String iban, boolean refresh) {
        CompletableFuture<RegistryResult> wl = async(() -> whiteList(nip, iban, refresh));
        CompletableFuture<RegistryResult> rg = async(() -> call(RegistryName.REGON, nip, refresh, () -> regon.find(nip)));
        CompletableFuture<RegistryResult> vi = async(() -> call(RegistryName.VIES, nip, refresh, () -> vies.check(nip)));
        RegistryResult w = wl.join();
        RegistryResult r = rg.join();
        String krsNumber = krsNumber(r, w);
        boolean soleTrader = r.record() != null && "F".equals(r.record().entityType());
        RegistryResult k;
        if (soleTrader || (krsNumber == null && r.status() != RegistryResult.Status.FOUND)) {
            k = call(RegistryName.CEIDG, nip, refresh, () -> ceidg.find(nip));
        } else if (krsNumber != null) {
            k = call(RegistryName.KRS, krsNumber, refresh, () -> krs.extract(krsNumber));
        } else {
            k = RegistryResult.notFound(RegistryName.KRS, transports.mode(RegistryName.KRS), clock.instant());
        }
        List<RegistryResult> out = new ArrayList<>(List.of(w, r, k, vi.join()));
        return List.copyOf(out);
    }

    /** Synchronous lookup for onboarding and bank-account changes: white list + REGON. */
    public List<RegistryResult> lookup(String nip, String iban) {
        CompletableFuture<RegistryResult> wl = async(() -> whiteList(nip, iban, false));
        CompletableFuture<RegistryResult> rg = async(() -> call(RegistryName.REGON, nip, false, () -> regon.find(nip)));
        return List.of(wl.join(), rg.join());
    }

    private RegistryResult whiteList(String nip, String iban, boolean refresh) {
        String nrb = iban == null ? "" : iban.replaceAll("\\s", "").toUpperCase();
        return call(RegistryName.VAT_WHITELIST, nip + "|" + nrb, refresh, () -> whiteList.check(nip, iban));
    }

    private static String krsNumber(RegistryResult regonResult, RegistryResult whiteListResult) {
        String fromRegon = regonResult.record() == null ? null : regonResult.record().krs();
        if (fromRegon != null) {
            return fromRegon;
        }
        return whiteListResult.record() == null ? null : whiteListResult.record().krs();
    }

    private CompletableFuture<RegistryResult> async(Supplier<RegistryResult> task) {
        return CompletableFuture.supplyAsync(task, executor);
    }

    RegistryResult call(RegistryName registry, String key, boolean refresh, Supplier<Optional<RegistryRecord>> adapter) {
        String mode = transports.mode(registry);
        if (!refresh) {
            Optional<RegistryResult> hit = cache.get(registry, key).filter(c -> mode.equals(c.mode()));
            if (hit.isPresent()) {
                return hit.get().asCached();
            }
        }
        Future<Optional<RegistryRecord>> f = executor.submit(adapter::get);
        RegistryResult result;
        try {
            Optional<RegistryRecord> rec = f.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
            result = rec.map(r -> RegistryResult.found(registry, mode, clock.instant(), r))
                    .orElseGet(() -> RegistryResult.notFound(registry, mode, clock.instant()));
        } catch (TimeoutException e) {
            f.cancel(true);
            log.warn("Registry {} ({}) timed out after {} ms", registry, mode, timeout.toMillis());
            return RegistryResult.unavailable(registry, mode, clock.instant(), "TIMEOUT");
        } catch (ExecutionException e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            log.warn("Registry {} ({}) unavailable: {}", registry, mode, cause.toString());
            return RegistryResult.unavailable(registry, mode, clock.instant(),
                    cause instanceof RegistryUnavailableException ? cause.getMessage() : "ERROR");
        } catch (InterruptedException e) {
            f.cancel(true);
            Thread.currentThread().interrupt();
            return RegistryResult.unavailable(registry, mode, clock.instant(), "INTERRUPTED");
        }
        cache.put(key, result);
        return result;
    }
}
