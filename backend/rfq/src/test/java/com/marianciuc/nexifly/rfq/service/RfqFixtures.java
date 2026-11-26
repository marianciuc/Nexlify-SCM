package com.marianciuc.nexifly.rfq.service;

import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.rfq.domain.Bid;
import com.marianciuc.nexifly.rfq.domain.DeliveryEstimator;
import com.marianciuc.nexifly.rfq.domain.Directory.Company;
import com.marianciuc.nexifly.rfq.domain.Rfq;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

final class RfqFixtures {
    static final Instant NOW = Instant.parse("2026-11-26T10:00:00Z");
    static final UUID BUYER = UUID.fromString("00000000-0000-0000-0000-000000000010");
    static final UUID A = UUID.fromString("00000000-0000-0000-0000-000000000020");
    static final UUID B = UUID.fromString("00000000-0000-0000-0000-000000000030");

    static CurrentUser buyerUser() {
        return new CurrentUser(UUID.randomUUID(), BUYER, Set.of("PURCHASER"), Set.of("BUY"));
    }

    static Company seller(UUID id, String name, boolean blocked) {
        return new Company(id, name, name, "Szczecin", "123", false, true, true, blocked, 90.0, 95.0, 1.0, 2.0,
                true, List.of("Opakowania"), null, null, null, null);
    }

    static Rfq closedRfq(boolean awardPerLine) {
        Rfq r = new Rfq();
        r.setId(UUID.randomUUID());
        r.setNumber("ZO/2026/11/0018");
        r.setBuyerCompanyId(BUYER);
        r.setStatus(Rfq.CLOSED);
        r.setTitle("Opakowania");
        r.setDeadline(NOW.minus(Duration.ofHours(1)));
        r.setDeliveryBy(NOW.plus(Duration.ofDays(7)));
        r.setCreatedAt(NOW.minus(Duration.ofDays(5)));
        r.setAwardPerLine(awardPerLine);
        r.setLines(new ArrayList<>(List.of(line("L1", "CATALOG", 400, "17.50"), line("L2", "CATALOG", 100, "12.00"),
                line("L3", "DESCRIPTIVE", 30, "150.00"))));
        return r;
    }

    static Rfq.RfqLine line(String id, String source, int qty, String target) {
        Rfq.RfqLine l = new Rfq.RfqLine();
        l.setId(id);
        l.setName("Line " + id);
        l.setSource(source);
        l.setMasterProductId("CATALOG".equals(source) ? UUID.randomUUID().toString() : null);
        l.setQuantity(BigDecimal.valueOf(qty));
        l.setTargetPrice(target);
        return l;
    }

    static Bid bid(Rfq rfq, UUID seller, String status, Object... lines) {
        Bid b = new Bid();
        b.setId(UUID.randomUUID());
        b.setRfqId(rfq.getId());
        b.setSellerCompanyId(seller);
        b.setStatus(status);
        b.setSubmittedAt(NOW.minus(Duration.ofDays(2)));
        b.setValidUntil(NOW.plus(Duration.ofDays(7)));
        for (int i = 0; i < lines.length; i += 3) {
            Bid.Line l = new Bid.Line();
            l.setRfqLineId((String) lines[i]);
            l.setUnitPrice((String) lines[i + 1]);
            l.setQuantity(BigDecimal.valueOf((Integer) lines[i + 2]));
            l.setOfferId(UUID.randomUUID().toString());
            l.setLeadTimeDays(2);
            b.getLines().add(l);
        }
        b.setDelivery(DeliveryEstimator.quote("Szczecin", "Gdynia", b.getLines().stream()
                .map(l -> new DeliveryEstimator.LineValue(l.getRfqLineId(), 100_000)).toList()));
        return b;
    }

    static Rfq.PlanLine plan(String line, UUID seller, int qty, String mapped) {
        return new Rfq.PlanLine(line, seller.toString(), BigDecimal.valueOf(qty), mapped);
    }

    private RfqFixtures() {
    }
}
