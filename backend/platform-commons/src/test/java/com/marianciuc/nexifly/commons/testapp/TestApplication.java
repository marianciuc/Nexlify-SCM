package com.marianciuc.nexifly.commons.testapp;

import java.util.Map;
import java.util.UUID;

import com.marianciuc.nexifly.commons.context.TenantContext;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Minimal service used by the commons tests: permit-all chain like the current services. */
@SpringBootApplication
public class TestApplication {

    @Bean
    SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        return http.csrf(AbstractHttpConfigurer::disable)
                .authorizeHttpRequests(a -> a.anyRequest().permitAll())
                .build();
    }

    public record CreateRequest(@NotBlank String name, @Positive int qty) {
    }

    @RestController
    @RequestMapping("/test")
    static class TestController {

        @GetMapping("/missing")
        Map<String, String> missing() {
            throw new NotFoundException("ORDER_NOT_FOUND", "Order not found");
        }

        @GetMapping("/boom")
        Map<String, String> boom() {
            throw new IllegalStateException("secret internals");
        }

        @GetMapping("/stale")
        Map<String, String> stale() {
            throw new org.springframework.dao.OptimisticLockingFailureException("Row was updated by another transaction");
        }

        @GetMapping("/bad-date")
        Map<String, String> badDate() {
            throw new com.marianciuc.nexifly.commons.error.BadRequestException("from must be YYYY-MM-DD");
        }

        @GetMapping("/with-property")
        Map<String, String> withProperty() {
            throw new com.marianciuc.nexifly.commons.error.DomainException("PLAN_LIMIT_EXCEEDED",
                    org.springframework.http.HttpStatus.PAYMENT_REQUIRED, "Plan limit reached").withProperty("limit", "USERS");
        }

        @PostMapping("/create")
        Map<String, String> create(@Valid @RequestBody CreateRequest request) {
            return Map.of("name", request.name());
        }

        @GetMapping("/whoami")
        Map<String, Object> whoami() {
            var auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
            return Map.of("name", auth == null ? "none" : auth.getName(),
                    "authorities", auth == null ? java.util.List.of()
                            : auth.getAuthorities().stream().map(Object::toString).toList());
        }

        @GetMapping("/purchaser")
        @PreAuthorize("hasRole('PURCHASER')")
        Map<String, UUID> purchaser() {
            return Map.of("companyId", TenantContext.requireCompanyId());
        }
    }
}
