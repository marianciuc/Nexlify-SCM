package com.marianciuc.nexifly.commons.http;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import com.marianciuc.nexifly.commons.testapp.ContainersSupport;
import com.marianciuc.nexifly.commons.testapp.TestApplication;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.ParameterizedTypeReference;

/** Real Tomcat with a secret: the interceptor's signature is accepted by the receiving filter. */
@SpringBootTest(classes = TestApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"nexlify.security.internal-secret=rt-secret", "nexlify.http.internal.read-timeout=10s"})
class InternalRestClientsSignedRoundTripTest extends ContainersSupport {

    @LocalServerPort
    int port;
    @Autowired
    InternalRestClients clients;

    @Test
    void systemIdentityIsSignedAndTrustedAsRoleSystemInternal() {
        assertThat(clients.interceptor().isSigning()).isTrue();
        Map<String, Object> me = clients.forService("http://localhost:" + port).get().uri("/test/whoami")
                .retrieve().body(new ParameterizedTypeReference<>() {
                });
        assertThat(me).containsEntry("name", InternalAuthInterceptor.SYSTEM_USER_ID);
        assertThat(me.get("authorities")).isEqualTo(java.util.List.of("ROLE_SYSTEM_INTERNAL"));
    }
}
