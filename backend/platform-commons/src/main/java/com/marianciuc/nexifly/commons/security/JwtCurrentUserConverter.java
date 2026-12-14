package com.marianciuc.nexifly.commons.security;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import com.marianciuc.nexifly.commons.context.CurrentUser;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;

/**
 * Verified Keycloak access JWT → {@link GatewayAuthenticationToken} with a {@link CurrentUser} principal and
 * {@code ROLE_<role>} authorities. Identity comes only from claims (ADR-005): {@code user_id} (required UUID),
 * {@code company_id} (UUID), {@code realm_access.roles}, {@code capabilities}, {@code email}. Keycloak's own
 * lower-case realm roles ({@code offline_access}, {@code default-roles-nexlify}, …) are ignored; Nexlify roles are
 * upper-case identifiers (note 27 §6). A token without a valid {@code user_id} is rejected (401).
 */
public class JwtCurrentUserConverter implements Converter<Jwt, GatewayAuthenticationToken> {

    private static final Pattern NEXLIFY_ROLE = Pattern.compile("[A-Z][A-Z0-9_]*");

    @Override
    public GatewayAuthenticationToken convert(Jwt jwt) {
        CurrentUser user = toUser(jwt);
        List<GrantedAuthority> authorities = user.roles().stream()
                .<GrantedAuthority>map(r -> new SimpleGrantedAuthority("ROLE_" + r))
                .toList();
        return new GatewayAuthenticationToken(user, authorities, jwt);
    }

    /** Claims → {@link CurrentUser}; also used where a JWT is authenticated outside the filter chain (STOMP). */
    public static CurrentUser toUser(Jwt jwt) {
        UUID userId = uuid(jwt.getClaimAsString(NexlifyClaims.USER_ID));
        if (userId == null) {
            throw new InvalidBearerTokenException("Access token carries no valid " + NexlifyClaims.USER_ID + " claim");
        }
        UUID companyId = uuid(jwt.getClaimAsString(NexlifyClaims.COMPANY_ID));
        return new CurrentUser(userId, companyId, roles(jwt), strings(jwt.getClaims().get(NexlifyClaims.CAPABILITIES)),
                jwt.getClaimAsString(NexlifyClaims.EMAIL));
    }

    private static Set<String> roles(Jwt jwt) {
        Object realmAccess = jwt.getClaims().get(NexlifyClaims.REALM_ACCESS);
        if (!(realmAccess instanceof Map<?, ?> map)) {
            return Set.of();
        }
        Set<String> roles = new LinkedHashSet<>();
        for (String role : strings(map.get(NexlifyClaims.ROLES))) {
            String r = role.startsWith("ROLE_") ? role.substring(5) : role;
            if (NEXLIFY_ROLE.matcher(r).matches()) {
                roles.add(r);
            }
        }
        return roles;
    }

    /** A multivalued claim: JSON array, or one (possibly comma-separated) string. */
    private static Set<String> strings(Object value) {
        Set<String> out = new LinkedHashSet<>();
        if (value instanceof Collection<?> values) {
            values.forEach(v -> addCsv(out, String.valueOf(v)));
        } else if (value instanceof String s) {
            addCsv(out, s);
        }
        return out;
    }

    private static void addCsv(Set<String> out, String raw) {
        for (String part : raw.split(",")) {
            String p = part.trim();
            if (!p.isEmpty()) {
                out.add(p);
            }
        }
    }

    private static UUID uuid(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(raw.trim());
        } catch (IllegalArgumentException e) {
            throw new InvalidBearerTokenException("Malformed id claim");
        }
    }
}
