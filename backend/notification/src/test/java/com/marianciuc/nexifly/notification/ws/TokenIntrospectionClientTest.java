package com.marianciuc.nexifly.notification.ws;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.ExpectedCount;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/** vault 31 §5: notification asks users and caches active answers for min(cache-ttl, exp − now). */
class TokenIntrospectionClientTest {

    static final Instant NOW = Instant.parse("2026-11-27T10:00:00Z");
    static final UUID USER = UUID.fromString("11111111-1111-1111-1111-111111111111");

    final MutableClock clock = new MutableClock(NOW);
    final RestClient.Builder builder = RestClient.builder().baseUrl("http://users:8081");
    final MockRestServiceServer users = MockRestServiceServer.bindTo(builder).build();

    TokenIntrospectionClient client(Duration ttl, int size) {
        return new TokenIntrospectionClient(builder.build(),
                new TokenIntrospectionProperties("http://users:8081/", ttl, size), clock);
    }

    static String active(long exp) {
        return """
                {"active":true,"sub":"%s","companyId":"00000000-0000-0000-0000-000000000010","roles":["PURCHASER"],
                 "exp":%d,"email":"kupiec@baltyk.pl","extra":1}""".formatted(USER, exp);
    }

    @Test
    void activeAnswerIsCachedForTheTtl() {
        TokenIntrospectionClient c = client(Duration.ofSeconds(15), 100);
        users.expect(ExpectedCount.times(2), requestTo("http://users:8081/internal/token/introspect"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().json("{\"token\":\"opq_acc_a\"}"))
                .andRespond(withSuccess(active(NOW.plusSeconds(300).getEpochSecond()), MediaType.APPLICATION_JSON));

        assertThat(c.introspect("opq_acc_a")).hasValueSatisfying(i -> {
            assertThat(i.sub()).isEqualTo(USER);
            assertThat(i.roles()).containsExactly("PURCHASER");
            assertThat(i.email()).isEqualTo("kupiec@baltyk.pl");
        });
        clock.advance(Duration.ofSeconds(10));
        assertThat(c.introspect("opq_acc_a")).isPresent();      // cached
        clock.advance(Duration.ofSeconds(6));
        assertThat(c.introspect("opq_acc_a")).isPresent();      // ttl over → second call
        users.verify();
    }

    @Test
    void cacheNeverOutlivesTheJwtAndInactiveOrFailedAnswersAreNotCached() {
        TokenIntrospectionClient c = client(Duration.ofSeconds(15), 100);
        users.expect(requestTo("http://users:8081/internal/token/introspect"))
                .andRespond(withSuccess(active(NOW.plusSeconds(2).getEpochSecond()), MediaType.APPLICATION_JSON));
        users.expect(requestTo("http://users:8081/internal/token/introspect"))
                .andRespond(withSuccess("{\"active\":false}", MediaType.APPLICATION_JSON));
        users.expect(requestTo("http://users:8081/internal/token/introspect"))
                .andRespond(withServerError());
        users.expect(requestTo("http://users:8081/internal/token/introspect"))
                .andRespond(withSuccess(active(NOW.minusSeconds(1).getEpochSecond()), MediaType.APPLICATION_JSON));

        assertThat(c.introspect("opq_acc_b")).isPresent();
        clock.advance(Duration.ofSeconds(3));                   // past exp → asks again: now revoked
        assertThat(c.introspect("opq_acc_b")).isEmpty();
        assertThat(c.introspect("opq_acc_b")).isEmpty();        // users down → rejected, not cached
        assertThat(c.introspect("opq_acc_b")).isPresent();      // active but already expired → not cached
        assertThat(c.cachedEntries()).isZero();
        users.verify();
    }

    @Test
    void fullCacheIsPurged() {
        TokenIntrospectionClient c = client(Duration.ofSeconds(15), 1);
        users.expect(ExpectedCount.times(2), requestTo("http://users:8081/internal/token/introspect"))
                .andRespond(withSuccess(active(NOW.plusSeconds(300).getEpochSecond()), MediaType.APPLICATION_JSON));
        c.introspect("opq_acc_1");
        c.introspect("opq_acc_2");
        assertThat(c.cachedEntries()).isEqualTo(1);
        users.verify();
    }

    @Test
    void propertiesHaveSafeDefaults() {
        TokenIntrospectionProperties p = new TokenIntrospectionProperties(null, null, null);
        assertThat(p.usersUrl()).isEqualTo("http://localhost:8081");
        assertThat(p.cacheTtl()).isEqualTo(Duration.ofSeconds(15));
        assertThat(p.cacheSize()).isEqualTo(10_000);
        assertThat(new TokenIntrospectionProperties("http://users:8081//", Duration.ofSeconds(-1), 0).usersUrl())
                .isEqualTo("http://users:8081");
    }

    static final class MutableClock extends Clock {
        private Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        void advance(Duration d) {
            now = now.plus(d);
        }

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
