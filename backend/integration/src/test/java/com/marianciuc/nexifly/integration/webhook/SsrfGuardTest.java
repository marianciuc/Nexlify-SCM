package com.marianciuc.nexifly.integration.webhook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.marianciuc.nexifly.commons.error.ValidationException;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** T-INT-05: private / loopback / link-local targets are refused with 422 WEBHOOK_URL_FORBIDDEN. */
class SsrfGuardTest {

    /** Literal IPs resolve without DNS; names resolve to a public documentation address. */
    private static InetAddress[] fakeDns(String host) throws UnknownHostException {
        if (host.matches("[0-9.]+") || host.contains(":")) {
            return InetAddress.getAllByName(host);
        }
        if (host.equals("rebind.example.com")) {
            return new InetAddress[]{InetAddress.getByName("10.1.2.3")};
        }
        if (host.equals("nxdomain.example.com")) {
            throw new UnknownHostException(host);
        }
        return new InetAddress[]{InetAddress.getByName("93.184.216.34")};
    }

    private final SsrfGuard guard = new SsrfGuard(List.of("mock-erp"), false, SsrfGuardTest::fakeDns);

    @ParameterizedTest
    @ValueSource(strings = {
            "https://10.0.0.5/hook", "https://127.0.0.1/hook", "https://169.254.169.254/latest/meta-data",
            "https://192.168.1.10/x", "https://172.16.0.1/x", "https://[::1]/x", "https://[fd00::1]/x",
            "https://0.0.0.0/x", "https://100.64.0.1/x", "https://[::ffff:10.0.0.1]/x",
            "http://erp.example.com/hook", "ftp://erp.example.com/x", "https://localhost/x",
            "https://vault.internal/x", "https://printer.local/x", "https://intranet/x",
            "https://user:pw@erp.example.com/x", "not a url", "https://rebind.example.com/x"})
    void rejectsForbiddenTargets(String url) {
        assertThatThrownBy(() -> guard.validateForSave(url))
                .isInstanceOf(ValidationException.class)
                .satisfies(e -> assertThat(((ValidationException) e).getCode()).isEqualTo(SsrfGuard.CODE));
    }

    @Test
    void acceptsPublicHttps() {
        assertThatCode(() -> guard.validateForSave("https://erp.example.com/hooks/nexlify")).doesNotThrowAnyException();
        assertThatCode(() -> guard.validateForSend("https://erp.example.com/hooks/nexlify")).doesNotThrowAnyException();
    }

    @Test
    void unresolvableHostIsAcceptedOnSaveButRefusedOnSend() {
        assertThatCode(() -> guard.validateForSave("https://nxdomain.example.com/x")).doesNotThrowAnyException();
        assertThatThrownBy(() -> guard.validateForSend("https://nxdomain.example.com/x"))
                .isInstanceOf(ValidationException.class);
    }

    @Test
    void allowListedDemoHostBypassesTheCheck() {
        SsrfGuard demo = new SsrfGuard(List.of("mock-erp"), true, SsrfGuardTest::fakeDns);
        assertThatCode(() -> demo.validateForSend("http://mock-erp:8080/hook")).doesNotThrowAnyException();
    }
}
