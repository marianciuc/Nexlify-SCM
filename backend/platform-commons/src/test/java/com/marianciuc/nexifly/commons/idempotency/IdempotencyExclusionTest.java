package com.marianciuc.nexifly.commons.idempotency;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/** Paths an endpoint declares idempotent by design are not deduplicated (nor their 4xx stored); others are. */
class IdempotencyExclusionTest {

    private final IdempotencyProperties props = new IdempotencyProperties(true, Duration.ofHours(1),
            Duration.ofMinutes(1), 255, List.of("/api/v1/x/apply"));

    @Test
    void excludedPathReachesTheEndpointEveryTimeEvenAfterAStored4xxWouldHaveBeenReplayed() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        // a store is NOT shared between filter instances above, so use one filter for both calls
        IdempotencyStore store = new InMemoryIdempotencyStore();
        IdempotencyKeyFilter filter = new IdempotencyKeyFilter(store, props, request -> Optional.of("user-1"));
        for (int answer : new int[] {422, 200}) {
            MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/x/apply");
            request.setContent(("{\"n\":" + answer + "}").getBytes());
            request.setContentType("application/json");
            request.addHeader("Idempotency-Key", "k1");
            MockHttpServletResponse response = new MockHttpServletResponse();
            filter.doFilter(request, response, new MockFilterChain() {
                @Override
                public void doFilter(jakarta.servlet.ServletRequest req, jakarta.servlet.ServletResponse res) {
                    calls.incrementAndGet();
                    ((jakarta.servlet.http.HttpServletResponse) res).setStatus(answer);
                }
            });
            assertThat(response.getStatus()).isEqualTo(answer);
        }
        assertThat(calls).hasValue(2); // different bodies would otherwise be 422 IDEMPOTENCY_KEY_REUSED
    }

    @Test
    void otherPathsStayDeduplicated() throws Exception {
        IdempotencyStore store = new InMemoryIdempotencyStore();
        IdempotencyKeyFilter filter = new IdempotencyKeyFilter(store, props, request -> Optional.of("user-1"));
        AtomicInteger calls = new AtomicInteger();
        int[] codes = new int[2];
        for (int i = 0; i < 2; i++) {
            MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/y/other");
            request.setContent("{}".getBytes());
            request.setContentType("application/json");
            request.addHeader("Idempotency-Key", "k1");
            MockHttpServletResponse response = new MockHttpServletResponse();
            filter.doFilter(request, response, new MockFilterChain() {
                @Override
                public void doFilter(jakarta.servlet.ServletRequest req, jakarta.servlet.ServletResponse res) {
                    calls.incrementAndGet();
                    ((jakarta.servlet.http.HttpServletResponse) res).setStatus(422);
                }
            });
            codes[i] = response.getStatus();
        }
        assertThat(calls).hasValue(1); // the stored 422 is replayed
        assertThat(codes).containsExactly(422, 422);
    }

    @Test
    void prefixMatchNeedsASlashBoundary() {
        assertThat(props.excludes("/api/v1/x/apply")).isTrue();
        assertThat(props.excludes("/api/v1/x/apply/1")).isTrue();
        assertThat(props.excludes("/api/v1/x/applyOther")).isFalse();
        assertThat(props.excludes("/api/v1/x")).isFalse();
    }
}
