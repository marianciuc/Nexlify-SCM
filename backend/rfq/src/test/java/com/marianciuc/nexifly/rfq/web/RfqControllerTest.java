package com.marianciuc.nexifly.rfq.web;

import com.marianciuc.nexifly.commons.autoconfigure.NexlifyJwtAutoConfiguration;
import com.marianciuc.nexifly.commons.autoconfigure.NexlifySecurityAutoConfiguration;
import com.marianciuc.nexifly.commons.autoconfigure.NexlifyWebAutoConfiguration;
import com.marianciuc.nexifly.commons.test.TestJwtDecoderAutoConfiguration;
import com.marianciuc.nexifly.commons.test.TestJwts;
import com.marianciuc.nexifly.rfq.config.SecurityConfig;
import com.marianciuc.nexifly.rfq.domain.Bid;
import com.marianciuc.nexifly.rfq.domain.Rfq;
import com.marianciuc.nexifly.rfq.service.BuyerRfqService;
import com.marianciuc.nexifly.rfq.service.SellerRfqService;
import com.marianciuc.nexifly.rfq.store.RfqStore;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Shape checks against buyer-types.ts / seller-types.ts and role checks (note 03 §5.1). */
@WebMvcTest(controllers = {RfqController.class, com.marianciuc.nexifly.rfq.closing.RfqCloseController.class})
@Import(SecurityConfig.class)
@ImportAutoConfiguration({TestJwtDecoderAutoConfiguration.class, NexlifyJwtAutoConfiguration.class,
        NexlifySecurityAutoConfiguration.class, NexlifyWebAutoConfiguration.class})
class RfqControllerTest {

    static final UUID BUYER = UUID.fromString("00000000-0000-0000-0000-000000000010");
    static final UUID SELLER = UUID.fromString("00000000-0000-0000-0000-000000000020");
    static final Instant AT = Instant.parse("2026-11-26T10:00:00Z");

    @Autowired
    MockMvc mvc;
    @MockitoBean
    BuyerRfqService buyer;
    @MockitoBean
    SellerRfqService seller;
    @MockitoBean
    RfqStore store;

    static MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder r, UUID tenant, String roles, String caps) {
        return r.header("Authorization", TestJwts.bearer(UUID.randomUUID().toString(), tenant.toString(), roles, caps));
    }

    Rfq rfq() {
        Rfq r = new Rfq();
        r.setId(UUID.randomUUID());
        r.setNumber("ZO/2026/11/0018");
        r.setBuyerCompanyId(BUYER);
        return r;
    }

    Dto.BuyerRfq buyerRfq(Rfq r) {
        Rfq.RfqLine line = new Rfq.RfqLine();
        line.setId("L1");
        line.setName("Folia");
        line.setQuantity(BigDecimal.valueOf(400));
        line.setTargetPrice("17.50");
        line.setMarket(new Rfq.Market(2, "17.60"));
        Bid.Delivery d = new Bid.Delivery(3, 524, "312.00", 9, "28.08", "8:00–12:00", "43.92", "384.00", "230.40",
                Map.of("L1", "153.60"));
        Dto.BuyerBid bid = new Dto.BuyerBid("b1", r.getId().toString(), SELLER.toString(), "Agro-Pol", "Szczecin", 92,
                96.5, 0.8, 3, AT, AT, "SUBMITTED", List.of(new Dto.BuyerBidLine("L1", "17.00", BigDecimal.valueOf(400),
                null, null, 40)), d, false, false);
        return new Dto.BuyerRfq(r.getId().toString(), r.getNumber(), "CLOSED", AT, AT, "Opakowania", AT, "PLN",
                "CATEGORIES", false, true, true, true, false, "Opakowania", "loc-main", AT, List.of(line),
                List.of(SELLER.toString()), 14, List.of(), List.of(bid), null, Rfq.Weights.defaults(), List.of(),
                "Total", null, null, null, null);
    }

    @Test
    void buyerGetsBuyerProjectionByNumber() throws Exception {
        Rfq r = rfq();
        when(store.findRfqByNumber("ZO/2026/11/0018")).thenReturn(Optional.of(r));
        when(buyer.get(r)).thenReturn(buyerRfq(r));
        mvc.perform(as(get("/api/v1/rfq/ZO-2026-11-0018"), BUYER, "PURCHASER", "BUY"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.number").value("ZO/2026/11/0018"))
                .andExpect(jsonPath("$.status").value("CLOSED"))
                .andExpect(jsonPath("$.deadline").value("2026-11-26T10:00:00Z"))
                .andExpect(jsonPath("$.lines[0].targetPrice").value("17.50"))
                .andExpect(jsonPath("$.lines[0].market.offers").value(2))
                .andExpect(jsonPath("$.bids[0].lines[0].unitPrice").value("17.00"))
                .andExpect(jsonPath("$.bids[0].lines[0].moq").value(40))
                .andExpect(jsonPath("$.bids[0].delivery.perLine.L1").value("153.60"))
                .andExpect(jsonPath("$.bids[0].expired").value(false))
                .andExpect(jsonPath("$.weights.price").value(0.6))
                .andExpect(jsonPath("$.counter").isEmpty())
                .andExpect(jsonPath("$.award").isEmpty())
                .andExpect(jsonPath("$.plan").isEmpty());
    }

    @Test
    void sellerGetsSellerProjectionOfTheSamePath() throws Exception {
        Rfq r = rfq();
        when(store.findRfq(r.getId())).thenReturn(Optional.of(r));
        when(seller.get(r, SELLER)).thenReturn(new Dto.SellerRfq(r.getId().toString(), r.getNumber(), "Opakowania",
                "Hurtownia Bałtyk", "Hurtownia Bałtyk sp. z o.o.", "Gdynia", "Gdynia (Magazyn główny)", "INVITATION",
                "PUBLISHED", "Opakowania", AT, "PLN", true, true, true, 1, false,
                List.of(new Dto.SellerRfqLine("L1", "Folia", BigDecimal.valueOf(400), "szt.", AT, false, "o1", null)),
                List.of()));
        mvc.perform(as(get("/api/v1/rfq/" + r.getId()), SELLER, "SALES_MANAGER", "SELL"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.scope").value("INVITATION"))
                .andExpect(jsonPath("$.negotiationRounds").value(1))
                .andExpect(jsonPath("$.lines[0].matchedOfferId").value("o1"))
                .andExpect(jsonPath("$.lines[0].targetPrice").isEmpty())
                .andExpect(jsonPath("$.bids").doesNotExist());
    }

    @Test
    void boardIsAPageEnvelope() throws Exception {
        when(seller.board(SELLER)).thenReturn(List.of());
        mvc.perform(as(get("/api/v1/rfq/board/open").param("page", "0").param("size", "20"), SELLER, "SALES_MANAGER", "SELL"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").isArray())
                .andExpect(jsonPath("$.totalElements").value(0))
                .andExpect(jsonPath("$.size").value(20));
    }

    @Test
    void summariesAndBareArrays() throws Exception {
        when(buyer.summary(BUYER)).thenReturn(new Dto.BuyerRfqSummary(7, 3.5, -4.2));
        mvc.perform(as(get("/api/v1/rfq/summary"), BUYER, "PURCHASER", "BUY"))
                .andExpect(jsonPath("$.offers30d").value(7))
                .andExpect(jsonPath("$.savingsVsTargetPct").value(-4.2));
        when(seller.summary(SELLER)).thenReturn(new Dto.SellerRfqBoardSummary(3, 50.0, 2, "3440.00"));
        mvc.perform(as(get("/api/v1/rfq/seller/summary"), SELLER, "SALES_MANAGER", "SELL"))
                .andExpect(jsonPath("$.wonValue").value("3440.00"));
        when(seller.myCounters(SELLER)).thenReturn(List.of());
        mvc.perform(as(get("/api/v1/rfq/counters/mine"), SELLER, "SALES_MANAGER", "SELL"))
                .andExpect(status().isOk()).andExpect(jsonPath("$").isArray());
    }

    @Test
    void awardReturnsRfqAndOrders() throws Exception {
        Rfq r = rfq();
        when(store.findRfq(r.getId())).thenReturn(Optional.of(r));
        Dto.PurchaseOrder order = new Dto.PurchaseOrder("o1", "", r.getId().toString(), "SUBMITTED", false,
                new Dto.SellerSummary(SELLER.toString(), "Agro-Pol", "Szczecin", "851", 92),
                AT, "Hurtownia Bałtyk", new Dto.DeliveryLocation("loc-main", "Magazyn", "ul. Hutnicza 12", "Gdynia", true),
                new Dto.Window(AT, AT), List.of(new Dto.PurchaseOrderLine("of1", "p1", "Folia", "", BigDecimal.TEN,
                "szt.", "17.00", "przetarg", "170.00")), "170.00", "20.00", "43.70", "233.70", "0.00", AT,
                List.of(), List.of(new Dto.OrderHistoryEntry("SUBMITTED", AT, "Hurtownia Bałtyk")));
        when(buyer.award(any(), eq(r.getId()), any())).thenReturn(new Dto.AwardRfqResult(buyerRfq(r), List.of(order)));
        mvc.perform(as(post("/api/v1/rfq/" + r.getId() + "/award"), BUYER, "PURCHASER", "BUY")
                        .contentType("application/json")
                        .content("{\"rfqId\":\"x\",\"plan\":[{\"rfqLineId\":\"L1\",\"sellerId\":\"s\",\"quantity\":10,\"mappedProductId\":null}],\"mode\":\"Total\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rfq.number").value("ZO/2026/11/0018"))
                .andExpect(jsonPath("$.orders[0].lines[0].priceSource").value("przetarg"))
                .andExpect(jsonPath("$.orders[0].seller.score").value(92.0))
                .andExpect(jsonPath("$.orders[0].location.hasGeo").value(true))
                .andExpect(jsonPath("$.orders[0].totalGross").value("233.70"));
    }

    @Test
    void buyerClosesEarlySellerMayNot() throws Exception {
        Rfq r = rfq();
        when(store.findRfq(r.getId())).thenReturn(Optional.of(r));
        r.setStatus(Rfq.CLOSED);
        when(buyer.closeEarly(BUYER, r.getId())).thenReturn(r);
        when(buyer.get(r)).thenReturn(buyerRfq(r));
        mvc.perform(as(post("/api/v1/rfq/" + r.getId() + "/close"), BUYER, "PURCHASER", "BUY"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CLOSED"));
        mvc.perform(as(post("/api/v1/rfq/" + r.getId() + "/close"), SELLER, "SALES_MANAGER", "SELL"))
                .andExpect(status().isForbidden());
        mvc.perform(as(post("/api/v1/rfq/ZO-2026-11-0018/close"), BUYER, "PURCHASER", "BUY"))
                .andExpect(status().isNotFound());
    }

    @Test
    void rolesAndTenants() throws Exception {
        mvc.perform(as(get("/api/v1/rfq/summary"), SELLER, "SALES_MANAGER", "SELL"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN_ROLE"));
        mvc.perform(as(get("/api/v1/rfq/bids/mine"), BUYER, "PURCHASER", "BUY")).andExpect(status().isForbidden());
        mvc.perform(as(get("/api/v1/rfq/board/open"), BUYER, "WAREHOUSE_OPERATOR", "SELL")).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/rfq")).andExpect(status().isUnauthorized());
        when(store.findRfqByNumber(any())).thenReturn(Optional.empty());
        mvc.perform(as(get("/api/v1/rfq/ZO-1"), BUYER, "PURCHASER", "BUY"))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
        // a purchaser of another company asking for a tender → 404, never the buyer projection
        Rfq foreign = rfq();
        foreign.setBuyerCompanyId(UUID.randomUUID());
        when(store.findRfq(foreign.getId())).thenReturn(Optional.of(foreign));
        mvc.perform(as(get("/api/v1/rfq/" + foreign.getId()), BUYER, "PURCHASER", "BUY")).andExpect(status().isNotFound());
    }

    /** ADR-005: identity only from a verified Keycloak JWT; client identity headers are ignored. */
    @Test
    void tokensAreVerified() throws Exception {
        mvc.perform(get("/api/v1/rfq/summary")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/rfq/summary").header("Authorization", TestJwts.builder().companyId(BUYER)
                .roles("PURCHASER").capabilities("BUY").signedWithForeignKey().bearer()))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/rfq/summary").header("Authorization", TestJwts.builder().companyId(BUYER)
                .roles("PURCHASER").capabilities("BUY").expired().bearer()))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/rfq/summary").header("Authorization", TestJwts.builder().companyId(BUYER)
                .roles("PURCHASER").capabilities("BUY").issuer("http://evil.example/realms/nexlify").bearer()))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/rfq/summary").header("X-User-Id", UUID.randomUUID().toString())
                        .header("X-Tenant-Id", BUYER.toString()).header("X-User-Roles", "PURCHASER")
                        .header("X-Company-Capabilities", "BUY"))
                .andExpect(status().isUnauthorized());
        // valid seller token + forged role header stays a seller
        mvc.perform(as(get("/api/v1/rfq/summary"), SELLER, "SALES_MANAGER", "SELL").header("X-User-Roles", "PURCHASER"))
                .andExpect(status().isForbidden());
    }
}
