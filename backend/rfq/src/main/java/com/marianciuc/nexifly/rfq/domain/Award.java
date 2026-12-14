package com.marianciuc.nexifly.rfq.domain;

import lombok.Data;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * One award = one seller and one delivery address = one order (note 23 §6). {@code PENDING_ORDER} until orders
 * reports {@code OrderSubmitted{rfqAwardId}}; {@code FAILED} when the order is cancelled before fulfilment.
 */
@Data
public class Award {
    public static final String PENDING_ORDER = "PENDING_ORDER";
    public static final String ORDER_CREATED = "ORDER_CREATED";
    public static final String FAILED = "FAILED";

    private UUID id;
    private UUID rfqId;
    private UUID bidId;
    private UUID sellerCompanyId;
    private UUID buyerCompanyId;
    private UUID awardedBy;
    private String status = PENDING_ORDER;
    private UUID orderId;
    private String orderNumber;
    /** Last known {@code OrderStatus} of the order (SUBMITTED until orders reports progress). */
    private String orderStatus = "SUBMITTED";
    private boolean riskReview;
    private List<Line> lines = new ArrayList<>();
    private String goodsNet;
    private String deliveryNet;
    private Instant windowStart;
    private Instant windowEnd;
    private String cancelReason;
    private List<History> history = new ArrayList<>();
    private Instant createdAt;

    public record Line(String rfqLineId, String offerId, String masterProductId, String sku, String productName,
                       String gtin, String unit, BigDecimal quantity, String unitPrice, String lineNet,
                       String targetPrice) {
    }

    public record History(String status, Instant at, String note) {
    }
}
