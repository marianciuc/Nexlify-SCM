package com.marianciuc.nexifly.rfq.web;

import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.commons.context.TenantContext;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.rfq.domain.Rfq;
import com.marianciuc.nexifly.rfq.service.BuyerRfqService;
import com.marianciuc.nexifly.rfq.service.SellerRfqService;
import com.marianciuc.nexifly.rfq.store.RfqStore;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * {@code /api/v1/rfq/**} (frontend map §9). Buyer operations: COMPANY_ADMIN / PURCHASER of the author company;
 * seller operations: COMPANY_ADMIN / SALES_MANAGER (note 03 §5.1). Foreign tenders → 404.
 * Literal segments (/summary, /sellers, /seller, /board/open, /bids/mine, /counters/mine) win over /{id}.
 */
@RestController
@RequestMapping("/api/v1/rfq")
public class RfqController {

    static final String BUYER = "hasAnyRole('COMPANY_ADMIN','PURCHASER')";
    static final String SELLER = "hasAnyRole('COMPANY_ADMIN','SALES_MANAGER')";
    static final String ANY = "hasAnyRole('COMPANY_ADMIN','PURCHASER','SALES_MANAGER')";

    private final BuyerRfqService buyer;
    private final SellerRfqService seller;
    private final RfqStore store;

    public RfqController(BuyerRfqService buyer, SellerRfqService seller, RfqStore store) {
        this.buyer = buyer;
        this.seller = seller;
        this.store = store;
    }

    // ================================================================== buyer

    @GetMapping
    @PreAuthorize(BUYER)
    public PageResponse<Dto.BuyerRfq> list(@RequestParam(defaultValue = "0") int page,
                                           @RequestParam(defaultValue = "50") int size) {
        return page(buyer.list(TenantContext.requireCompanyId()), page, size);
    }

    @PostMapping
    @PreAuthorize(BUYER)
    public Dto.BuyerRfq createDraft(@RequestBody Dto.SaveRfqDraftPayload payload) {
        return buyer.saveDraft(user(), null, payload);
    }

    @PutMapping("/{id}")
    @PreAuthorize(BUYER)
    public Dto.BuyerRfq updateDraft(@PathVariable String id, @RequestBody Dto.SaveRfqDraftPayload payload) {
        return buyer.saveDraft(user(), resolve(id).getId(), payload);
    }

    @GetMapping("/summary")
    @PreAuthorize(BUYER)
    public Dto.BuyerRfqSummary summary() {
        return buyer.summary(TenantContext.requireCompanyId());
    }

    @GetMapping("/sellers")
    @PreAuthorize(BUYER)
    public List<Dto.RfqSellerCandidate> sellers() {
        return buyer.sellerCandidates(TenantContext.requireCompanyId());
    }

    /** Buyer projection for the author, seller projection for a seller who may see the tender (§14.1). */
    @GetMapping("/{idOrNumber}")
    @PreAuthorize(ANY)
    public Object get(@PathVariable String idOrNumber) {
        CurrentUser user = user();
        Rfq rfq = resolve(idOrNumber);
        boolean buyerRole = user.hasRole("COMPANY_ADMIN") || user.hasRole("PURCHASER");
        if (rfq.getBuyerCompanyId().equals(user.companyId())) {
            if (!buyerRole) {
                throw new NotFoundException("RFQ not found");
            }
            return buyer.get(rfq);
        }
        if (!user.hasRole("COMPANY_ADMIN") && !user.hasRole("SALES_MANAGER")) {
            throw new NotFoundException("RFQ not found");
        }
        return seller.get(rfq, user.companyId());
    }

    @PostMapping("/{id}/publish")
    @PreAuthorize(BUYER)
    public Dto.BuyerRfq publish(@PathVariable String id) {
        return buyer.publish(user(), resolve(id).getId());
    }

    @PostMapping("/{id}/cancel")
    @PreAuthorize(BUYER)
    public Dto.BuyerRfq cancel(@PathVariable String id, @RequestBody(required = false) Dto.CancelRfqPayload payload) {
        return buyer.cancel(TenantContext.requireCompanyId(), resolve(id).getId(), payload);
    }

    @PostMapping("/{rfqId}/questions/{questionId}/answer")
    @PreAuthorize(BUYER)
    public Dto.BuyerRfq answerQuestion(@PathVariable String rfqId, @PathVariable String questionId,
                                       @RequestBody Dto.AnswerQuestionPayload payload) {
        return buyer.answerQuestion(TenantContext.requireCompanyId(), resolve(rfqId).getId(), questionId,
                payload.answer());
    }

    @PatchMapping("/{rfqId}/evaluation")
    @PreAuthorize(BUYER)
    public Dto.BuyerRfq evaluation(@PathVariable String rfqId, @RequestBody JsonNode patch) {
        return buyer.patchEvaluation(TenantContext.requireCompanyId(), resolve(rfqId).getId(), patch);
    }

    @PostMapping("/{rfqId}/counters")
    @PreAuthorize(BUYER)
    public Dto.BuyerRfq sendCounter(@PathVariable String rfqId, @RequestBody Dto.SendCounterPayload payload) {
        return buyer.sendCounter(TenantContext.requireCompanyId(), resolve(rfqId).getId(), payload);
    }

    @PostMapping("/{rfqId}/award/quote")
    @PreAuthorize(BUYER)
    public List<Dto.DeliveryRequoteRow> requote(@PathVariable String rfqId, @RequestBody Dto.RequotePayload payload) {
        return buyer.requote(TenantContext.requireCompanyId(), resolve(rfqId).getId(), payload.plan());
    }

    @PostMapping("/{rfqId}/award/quote/accept")
    @PreAuthorize(BUYER)
    public Dto.BuyerRfq acceptRequote(@PathVariable String rfqId, @RequestBody Dto.AcceptRequotePayload payload) {
        return buyer.acceptRequote(TenantContext.requireCompanyId(), resolve(rfqId).getId(), payload.rows());
    }

    @PostMapping("/{rfqId}/award")
    @PreAuthorize(BUYER)
    public Dto.AwardRfqResult award(@PathVariable String rfqId, @RequestBody Dto.AwardRfqPayload payload) {
        return buyer.award(user(), resolve(rfqId).getId(), payload);
    }

    @GetMapping("/{rfqId}/award/orders")
    @PreAuthorize(BUYER)
    public List<Dto.PurchaseOrder> awardOrders(@PathVariable String rfqId) {
        return buyer.awardOrders(TenantContext.requireCompanyId(), resolve(rfqId).getId());
    }

    // ================================================================== seller

    @GetMapping("/board/open")
    @PreAuthorize(SELLER)
    public PageResponse<Dto.SellerRfq> board(@RequestParam(defaultValue = "0") int page,
                                             @RequestParam(defaultValue = "20") int size) {
        return page(seller.board(TenantContext.requireCompanyId()), page, size);
    }

    @GetMapping("/seller")
    @PreAuthorize(SELLER)
    public PageResponse<Dto.SellerRfq> sellerRfqs(@RequestParam(defaultValue = "0") int page,
                                                  @RequestParam(defaultValue = "50") int size) {
        return page(seller.all(TenantContext.requireCompanyId()), page, size);
    }

    @GetMapping("/seller/summary")
    @PreAuthorize(SELLER)
    public Dto.SellerRfqBoardSummary sellerSummary() {
        return seller.summary(TenantContext.requireCompanyId());
    }

    @PostMapping("/{rfqId}/questions")
    @PreAuthorize(SELLER)
    public ResponseEntity<Void> ask(@PathVariable String rfqId, @RequestBody Dto.AskQuestionPayload payload) {
        seller.askQuestion(TenantContext.requireCompanyId(), resolve(rfqId).getId(), payload.text(), payload.lineId());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{rfqId}/bids")
    @PreAuthorize(SELLER)
    public Dto.SellerBid saveBid(@PathVariable String rfqId, @RequestBody Dto.SaveBidPayload payload) {
        return seller.saveBid(user(), resolve(rfqId).getId(), payload);
    }

    @GetMapping("/bids/mine")
    @PreAuthorize(SELLER)
    public List<Dto.SellerBid> myBids() {
        return seller.myBids(TenantContext.requireCompanyId());
    }

    @PostMapping("/bids/{bidId}/withdraw")
    @PreAuthorize(SELLER)
    public ResponseEntity<Void> withdraw(@PathVariable String bidId) {
        seller.withdraw(TenantContext.requireCompanyId(), uuid(bidId));
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/counters/mine")
    @PreAuthorize(SELLER)
    public List<Dto.CounterOffer> myCounters() {
        return seller.myCounters(TenantContext.requireCompanyId());
    }

    @GetMapping("/counters/{counterId}")
    @PreAuthorize(SELLER)
    public Dto.CounterOfferView counter(@PathVariable String counterId) {
        return seller.counter(TenantContext.requireCompanyId(), uuid(counterId));
    }

    @PostMapping("/counters/{counterId}/answer")
    @PreAuthorize(SELLER)
    public ResponseEntity<Void> answerCounter(@PathVariable String counterId,
                                              @RequestBody Dto.AnswerCounterPayload payload) {
        seller.answerCounter(TenantContext.requireCompanyId(), uuid(counterId), payload);
        return ResponseEntity.noContent().build();
    }

    // ================================================================== helpers

    /** Tender by id (UUID) or human number ({@code ZO/2026/11/0018}, also {@code ZO-2026-11-0018}). */
    Rfq resolve(String idOrNumber) {
        UUID id = uuidOrNull(idOrNumber);
        Optional<Rfq> rfq = id != null ? store.findRfq(id)
                : store.findRfqByNumber(idOrNumber.trim().replace('-', '/'));
        return rfq.orElseThrow(() -> new NotFoundException("RFQ not found"));
    }

    private static CurrentUser user() {
        CurrentUser user = TenantContext.require();
        TenantContext.requireCompanyId();
        return user;
    }

    private static UUID uuid(String value) {
        UUID id = uuidOrNull(value);
        if (id == null) {
            throw new NotFoundException("Resource not found");
        }
        return id;
    }

    private static UUID uuidOrNull(String value) {
        try {
            return value == null ? null : UUID.fromString(value);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** Commons page envelope {@code {content, page, size, totalElements, totalPages}} without Spring Data. */
    public record PageResponse<T>(List<T> content, int page, int size, long totalElements, int totalPages) {
    }

    static <T> PageResponse<T> page(List<T> all, int page, int size) {
        int safeSize = Math.max(1, Math.min(200, size));
        int from = Math.max(0, page) * safeSize;
        List<T> content = from >= all.size() ? List.of() : all.subList(from, Math.min(all.size(), from + safeSize));
        return new PageResponse<>(content, Math.max(0, page), safeSize, all.size(),
                (all.size() + safeSize - 1) / safeSize);
    }
}
