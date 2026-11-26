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

/** Real Tomcat, no secret, opt-out (auto-enabled in Boot tests): unsigned headers are sent and trusted. */
@SpringBootTest(classes = TestApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class InternalRestClientsInsecureRoundTripTest extends ContainersSupport {

    @LocalServerPort
    int port;
    @Autowired
    InternalRestClients clients;

    @Test
    void unsignedSystemIdentityIsTrustedUnderOptOut() {
        assertThat(clients.interceptor().isSigning()).isFalse();
        Map<String, Object> me = clients.builder().baseUrl("http://localhost:" + port).build()
                .get().uri("/test/whoami").retrieve().body(new ParameterizedTypeReference<>() {
                });
        assertThat(me).containsEntry("name", InternalAuthInterceptor.SYSTEM_USER_ID);
        assertThat(me.get("authorities")).isEqualTo(java.util.List.of("ROLE_SYSTEM_INTERNAL"));
    }
}
