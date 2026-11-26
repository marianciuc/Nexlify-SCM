package com.marianciuc.nexifly.integration.webhook;

import com.marianciuc.nexifly.commons.error.ValidationException;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Locale;

/**
 * SSRF protection for outgoing webhooks (spec 24 §6, OWASP A01): only {@code https://} to public addresses.
 * Checked on save (literal IPs, local names, and the current DNS answer) and again right before each send after
 * DNS resolution; redirects are never followed by the transport.
 */
public class SsrfGuard {

    public static final String CODE = "WEBHOOK_URL_FORBIDDEN";

    @FunctionalInterface
    public interface Resolver {
        InetAddress[] resolve(String host) throws UnknownHostException;
    }

    private final List<String> allowedHosts;
    private final boolean allowHttp;
    private final Resolver resolver;

    public SsrfGuard(List<String> allowedHosts, boolean allowHttp, Resolver resolver) {
        this.allowedHosts = allowedHosts.stream().map(h -> h.toLowerCase(Locale.ROOT)).toList();
        this.allowHttp = allowHttp;
        this.resolver = resolver;
    }

    public SsrfGuard(List<String> allowedHosts, boolean allowHttp) {
        this(allowedHosts, allowHttp, InetAddress::getAllByName);
    }

    /** Save-time validation. An unresolvable public-looking name is accepted; it is re-checked before sending. */
    public URI validateForSave(String raw) {
        URI uri = parse(raw);
        String host = host(uri);
        if (allowedHosts.contains(host)) {
            return uri;
        }
        try {
            checkAddresses(resolver.resolve(host));
        } catch (UnknownHostException e) {
            // Not resolvable now (e.g. DNS not yet configured on the ERP side) — checked again at send time.
        }
        return uri;
    }

    /** Send-time validation after DNS resolution (DNS rebinding: the answer may have changed since save). */
    public URI validateForSend(String raw) {
        URI uri = parse(raw);
        String host = host(uri);
        if (allowedHosts.contains(host)) {
            return uri;
        }
        try {
            checkAddresses(resolver.resolve(host));
        } catch (UnknownHostException e) {
            throw forbidden("Host " + host + " nie jest rozwiązywalny.");
        }
        return uri;
    }

    private URI parse(String raw) {
        URI uri;
        try {
            uri = URI.create(raw == null ? "" : raw.trim());
        } catch (IllegalArgumentException e) {
            throw forbidden("Nieprawidłowy adres URL.");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!"https".equals(scheme) && !(allowHttp && "http".equals(scheme))) {
            throw forbidden("Dozwolone są tylko adresy https://.");
        }
        if (uri.getHost() == null || uri.getHost().isBlank()) {
            throw forbidden("Adres URL nie zawiera hosta.");
        }
        if (uri.getUserInfo() != null) {
            throw forbidden("Adres URL nie może zawierać danych logowania.");
        }
        String host = host(uri);
        if (allowedHosts.contains(host)) {
            return uri;
        }
        if (host.equals("localhost") || host.endsWith(".localhost") || host.endsWith(".local")
                || host.endsWith(".internal") || host.endsWith(".svc") || host.endsWith(".cluster.local")
                || !host.contains(".") && !host.contains(":")) {
            throw forbidden("Adres wewnętrzny jest niedozwolony.");
        }
        return uri;
    }

    private static String host(URI uri) {
        String host = uri.getHost().toLowerCase(Locale.ROOT);
        return host.startsWith("[") && host.endsWith("]") ? host.substring(1, host.length() - 1) : host;
    }

    private static void checkAddresses(InetAddress[] addresses) {
        for (InetAddress address : addresses) {
            if (isForbidden(address)) {
                throw forbidden("Adres " + address.getHostAddress() + " jest prywatny lub lokalny.");
            }
        }
    }

    /** Loopback, private (10/8, 172.16/12, 192.168/16), link-local 169.254/16, CGNAT, ULA fc00::/7, any, multicast. */
    public static boolean isForbidden(InetAddress a) {
        if (a.isAnyLocalAddress() || a.isLoopbackAddress() || a.isLinkLocalAddress() || a.isSiteLocalAddress()
                || a.isMulticastAddress()) {
            return true;
        }
        byte[] b = a.getAddress();
        if (a instanceof Inet4Address) {
            int first = b[0] & 0xFF;
            int second = b[1] & 0xFF;
            return first == 0 || first == 127 || (first == 100 && second >= 64 && second <= 127)
                    || (first == 192 && second == 0 && (b[2] & 0xFF) == 0) || first >= 240;
        }
        if (a instanceof Inet6Address) {
            if ((b[0] & 0xFE) == 0xFC) {
                return true;
            }
            boolean v4Mapped = true;
            for (int i = 0; i < 10; i++) {
                v4Mapped &= b[i] == 0;
            }
            if (v4Mapped && (b[10] & 0xFF) == 0xFF && (b[11] & 0xFF) == 0xFF) {
                try {
                    return isForbidden(InetAddress.getByAddress(new byte[]{b[12], b[13], b[14], b[15]}));
                } catch (UnknownHostException e) {
                    return true;
                }
            }
        }
        return false;
    }

    private static ValidationException forbidden(String detail) {
        return new ValidationException(CODE, detail);
    }
}
