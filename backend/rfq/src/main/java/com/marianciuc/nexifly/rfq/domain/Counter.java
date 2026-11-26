package com.marianciuc.nexifly.rfq.domain;

import lombok.Data;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** The single counter-offer round of a tender (note 23 §4.4, I10). */
@Data
public class Counter {
    public static final String OPEN = "OPEN";
    public static final String ANSWERED = "ANSWERED";
    public static final String EXPIRED = "EXPIRED";

    private UUID id;
    private UUID rfqId;
    private UUID bidId;
    private UUID sellerCompanyId;
    private String status = OPEN;
    private Instant createdAt;
    private Instant dueAt;
    private List<Line> lines = new ArrayList<>();
    private String comment = "";
    private double policyMinMarginPct = 8;
    /** Revenue / cost of the bid lines the counter does not touch (seller's margin of the whole offer). */
    private String otherRevenue = "0.00";
    private String otherCost = "0.00";
    private List<Answer> answers;
    private String answerComment;
    private Instant answeredAt;

    public boolean openAt(Instant now) {
        return OPEN.equals(status) && dueAt.isAfter(now);
    }

    /** {@code CounterLine}: offer price vs the buyer's requested price; unit cost is never shown to the buyer. */
    public record Line(String rfqLineId, String name, String myPrice, String buyerPrice, BigDecimal quantity,
                       String unitCost) {
    }

    /** {@code CounterLineAnswer}: ACCEPT | NEW_PRICE | REJECT. */
    public record Answer(String rfqLineId, String answer, String newPrice) {
    }
}
