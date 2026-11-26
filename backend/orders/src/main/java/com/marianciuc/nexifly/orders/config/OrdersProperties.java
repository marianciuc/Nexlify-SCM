package com.marianciuc.nexifly.orders.config;

import java.math.BigDecimal;
import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Saga, checkout and integration parameters (application.yaml {@code nexlify.orders.*}). */
@ConfigurationProperties(prefix = "nexlify.orders")
public record OrdersProperties(
        int paymentWindowHours,
        Duration reservationTimeout,
        Duration invoicingTimeout,
        Duration compensationTimeout,
        Duration closingTimeout,
        Duration riskReviewTimeout,
        Duration disputeWindow,
        int maxCommandAttempts,
        Duration quoteValidity,
        BigDecimal quoteChangeTolerancePct,
        BigDecimal commissionRatePct,
        BigDecimal commissionMinPerOrder,
        String inventoryUrl,
        String logisticsUrl,
        String usersUrl,
        boolean logisticsQuotesEnabled,
        Duration httpTimeout) {

    public OrdersProperties {
        if (paymentWindowHours <= 0) paymentWindowHours = 48;
        if (reservationTimeout == null) reservationTimeout = Duration.ofMinutes(5);
        if (invoicingTimeout == null) invoicingTimeout = Duration.ofMinutes(5);
        if (compensationTimeout == null) compensationTimeout = Duration.ofMinutes(10);
        if (closingTimeout == null) closingTimeout = Duration.ofHours(72);
        if (riskReviewTimeout == null) riskReviewTimeout = Duration.ofHours(24);
        if (disputeWindow == null) disputeWindow = Duration.ofHours(72);
        if (maxCommandAttempts <= 0) maxCommandAttempts = 3;
        if (quoteValidity == null) quoteValidity = Duration.ofMinutes(30);
        if (quoteChangeTolerancePct == null) quoteChangeTolerancePct = new BigDecimal("5");
        if (commissionRatePct == null) commissionRatePct = new BigDecimal("3");
        if (commissionMinPerOrder == null) commissionMinPerOrder = new BigDecimal("1.00");
        if (httpTimeout == null) httpTimeout = Duration.ofSeconds(2);
    }
}
