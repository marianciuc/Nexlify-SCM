package com.marianciuc.nexifly.commons.security;

import java.text.ParseException;
import java.util.Map;

import com.nimbusds.jwt.JWTParser;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;

/**
 * Chooses the verifier by the (still unverified) {@code iss} of the token: the Keycloak decoder for everything, the
 * gateway's API-key decoder only for {@link NexlifyClaims#API_KEY_ISSUER}. The unverified issuer only selects a
 * decoder; each decoder verifies signature, expiry and its own required issuer, so a token cannot pick a weaker
 * verifier than its key allows. A token with an unknown or missing issuer goes to the Keycloak decoder and fails there.
 */
public class IssuerRoutingJwtDecoder implements JwtDecoder {

    private final JwtDecoder keycloak;
    private final Map<String, JwtDecoder> byIssuer;

    public IssuerRoutingJwtDecoder(JwtDecoder keycloak, Map<String, JwtDecoder> byIssuer) {
        this.keycloak = keycloak;
        this.byIssuer = Map.copyOf(byIssuer);
    }

    @Override
    public Jwt decode(String token) throws JwtException {
        String issuer;
        try {
            issuer = JWTParser.parse(token).getJWTClaimsSet().getIssuer();
        } catch (ParseException e) {
            throw new BadJwtException("Malformed JWT", e);
        }
        JwtDecoder decoder = issuer == null ? null : byIssuer.get(issuer);
        return (decoder != null ? decoder : keycloak).decode(token);
    }
}
