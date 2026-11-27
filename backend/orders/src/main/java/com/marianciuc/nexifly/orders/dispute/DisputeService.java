package com.marianciuc.nexifly.orders.dispute;

import static com.marianciuc.nexifly.orders.web.Views.money;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.YearMonth;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.marianciuc.nexifly.commons.error.BadRequestException;
import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.commons.context.TenantGuard;
import com.marianciuc.nexifly.commons.time.NexlifyTime;
import com.marianciuc.nexifly.orders.config.OrdersProperties;
import com.marianciuc.nexifly.orders.domain.OrderErrors;
import com.marianciuc.nexifly.orders.domain.OrderStatus;
import com.marianciuc.nexifly.orders.domain.SagaStep;
import com.marianciuc.nexifly.orders.domain.entity.DisputeEn;
import com.marianciuc.nexifly.orders.domain.entity.DisputeMessageEn;
import com.marianciuc.nexifly.orders.domain.entity.OrderEn;
import com.marianciuc.nexifly.orders.domain.entity.OrderInvoiceEn;
import com.marianciuc.nexifly.orders.domain.entity.OrderLineEn;
import com.marianciuc.nexifly.orders.saga.SagaMessages;
import com.marianciuc.nexifly.orders.order.OrderService;
import com.marianciuc.nexifly.orders.order.OrderViewMapper;
import com.marianciuc.nexifly.orders.pricing.PricingService;
import com.marianciuc.nexifly.orders.repository.DisputeMessageRepository;
import com.marianciuc.nexifly.orders.repository.DisputeRepository;
import com.marianciuc.nexifly.orders.repository.OrderInvoiceRepository;
import com.marianciuc.nexifly.orders.repository.OrderRepository;
import com.marianciuc.nexifly.orders.saga.OrderSagaOrchestrator;
import com.marianciuc.nexifly.orders.web.Views;

/**
 * Disputes (flow 42, note 08 §6): one per order, buyer window 72 h after delivery, moderator decides
 * ACCEPT → COMPLETED, CREDIT → IssueCreditNote + COMPLETED, REFUND → IssueCreditNote(100 %) + RefundPayment +
 * CANCELLED.
 */
@Service
public class DisputeService {

    private static final Duration SLA = Duration.ofHours(48);

    private final DisputeRepository disputes;
    private final DisputeMessageRepository messagesRepo;
    private final OrderRepository orders;
    private final OrderInvoiceRepository invoices;
    private final OrderSagaOrchestrator saga;
    private final SagaMessages messages;
    private final OrderViewMapper views;
    private final TenantGuard guard;
    private final OrdersProperties props;
    private final Clock clock;

    public DisputeService(DisputeRepository disputes, DisputeMessageRepository messagesRepo, OrderRepository orders,
                          OrderInvoiceRepository invoices, OrderSagaOrchestrator saga, SagaMessages messages,
                          OrderViewMapper views, TenantGuard guard, OrdersProperties props, Clock clock) {
        this.disputes = disputes;
        this.messagesRepo = messagesRepo;
        this.orders = orders;
        this.invoices = invoices;
        this.saga = saga;
        this.messages = messages;
        this.views = views;
        this.guard = guard;
        this.props = props;
        this.clock = clock;
    }

    public record OpenDisputeInput(String orderId, String reason, String offerId, Integer quantity, String description,
                                   List<String> attachments) {
    }

    // ------------------------------------------------------------------------------- buyer: open (T13)

    @Transactional
    public Views.PurchaseOrder open(CurrentUser user, UUID orderId, OpenDisputeInput in) {
        OrderEn order = guard.requireOwned(orders.findById(orderId), OrderEn::getBuyerCompanyId);
        if (disputes.findByOrderId(orderId).isPresent()) {
            throw OrderErrors.conflict(OrderErrors.DISPUTE_EXISTS, "The order already has a dispute");
        }
        Instant now = clock.instant();
        if (order.getStatus() == OrderStatus.COMPLETED || (order.getStatus() == OrderStatus.DELIVERED
                && order.getDeliveredAt() != null && order.getDeliveredAt().plus(props.disputeWindow()).isBefore(now))) {
            throw OrderErrors.conflict(OrderErrors.DISPUTE_WINDOW_CLOSED, "Dispute window (72 h) is closed");
        }
        if (order.getStatus() != OrderStatus.DELIVERED) {
            throw OrderErrors.conflict(OrderErrors.ORDER_INVALID_TRANSITION,
                    "Dispute can be opened only for a delivered order (" + order.getStatus() + ")");
        }
        OrderLineEn line = order.getLines().stream().filter(l -> l.getOfferId().equals(in.offerId())).findFirst()
                .orElse(order.getLines().getFirst());
        int qty = in.quantity() == null || in.quantity() <= 0 ? 1 : Math.min(in.quantity(), line.getQuantity());
        BigDecimal net = line.getUnitPriceNet().multiply(BigDecimal.valueOf(qty)).setScale(2, RoundingMode.HALF_UP);
        BigDecimal claimGross = net.add(PricingService.vat(net, line.getVatRate()));

        DisputeEn d = new DisputeEn();
        d.setId(UUID.randomUUID());
        d.setNumber(saga.nextDisputeNumber(now));
        d.setOrderId(orderId);
        d.setOpenedBy("BUYER");
        d.setReason(in.reason() == null ? "other" : in.reason());
        d.setOfferId(line.getOfferId());
        d.setQuantity(qty);
        d.setDescription(in.description() == null ? "" : in.description());
        d.setClaimGross(claimGross);
        d.setPhotos(in.attachments() == null ? 0 : in.attachments().size());
        d.setStatus(DisputeEn.OPEN);
        d.setOpenedAt(now);
        d.setUpdatedAt(now);
        disputes.save(d);
        saga.transition(order, order.markDisputed(now, OrderService.isPlatform(user) ? "PLATFORM" : by(user),
                order.getPlacedBy(), d.getReason()));
        saga.saga(order).moveTo(SagaStep.DISPUTED, null, now);
        messages.orderDisputed(order, d);
        return views.purchase(order);
    }

    // ---------------------------------------------------------------------- seller: statement

    @Transactional
    public void sellerResponse(CurrentUser user, UUID orderId, String position, String comment, List<String> attachments) {
        OrderEn order = guard.requireOwned(orders.findById(orderId), OrderEn::getSellerCompanyId);
        DisputeEn d = disputes.findByOrderId(order.getId()).orElseThrow(OrderErrors::orderNotFound);
        if (!d.isOpen()) throw OrderErrors.conflict(OrderErrors.DISPUTE_NOT_OPEN, "Dispute is not open");
        Instant now = clock.instant();
        d.setSellerPosition(position == null ? "reject" : position);
        d.setSellerComment(comment == null ? "" : comment);
        d.setSellerAttachments(attachments == null ? 0 : attachments.size());
        d.setSellerRespondedAt(now);
        d.setStatus(DisputeEn.UNDER_REVIEW);
        d.setUpdatedAt(now);
        addMessage(d, order.getSellerName(), "seller", comment == null ? "" : comment, now);
    }

    // ---------------------------------------------------------------------- reads

    @Transactional(readOnly = true)
    public List<Views.Dispute> adminList(UUID buyerCompanyId, UUID sellerCompanyId, UUID orderId) {
        return disputes.findAllByOrderByOpenedAtDesc().stream()
                .map(d -> new Object[] {d, orders.findById(d.getOrderId()).orElse(null)})
                .filter(x -> x[1] != null)
                .filter(x -> buyerCompanyId == null || ((OrderEn) x[1]).getBuyerCompanyId().equals(buyerCompanyId))
                .filter(x -> sellerCompanyId == null || ((OrderEn) x[1]).getSellerCompanyId().equals(sellerCompanyId))
                .filter(x -> orderId == null || ((OrderEn) x[1]).getId().equals(orderId))
                .map(x -> admin((DisputeEn) x[0], (OrderEn) x[1]))
                .toList();
    }

    @Transactional(readOnly = true)
    public List<Views.BuyerDispute> buyerList(CurrentUser user) {
        return orders.findByBuyerCompanyIdOrderByPlacedAtDesc(user.companyId()).stream()
                .flatMap(o -> disputes.findByOrderId(o.getId()).stream().map(d -> buyer(d, o)))
                .sorted(Comparator.comparing(Views.BuyerDispute::openedAt).reversed())
                .toList();
    }

    @Transactional(readOnly = true)
    public Views.Dispute adminGet(String id) {
        DisputeEn d = find(id);
        return admin(d, orders.findById(d.getOrderId()).orElseThrow(OrderErrors::orderNotFound));
    }

    @Transactional(readOnly = true)
    public Views.BuyerDisputeDetail buyerGet(String id) {
        DisputeEn d = find(id);
        OrderEn o = guard.requireEitherSide(orders.findById(d.getOrderId()), OrderEn::getBuyerCompanyId,
                OrderEn::getSellerCompanyId);
        return new Views.BuyerDisputeDetail(buyer(d, o), views.purchase(o));
    }

    @Transactional(readOnly = true)
    public Views.DisputeStats stats() {
        Instant now = clock.instant();
        List<DisputeEn> all = disputes.findAll();
        List<DisputeEn> open = all.stream().filter(DisputeEn::isOpen).toList();
        int overdue = (int) open.stream().filter(d -> d.getOpenedAt().plus(SLA).isBefore(now)).count();
        BigDecimal amountOpen = open.stream().map(DisputeEn::getClaimGross).reduce(BigDecimal.ZERO, BigDecimal::add);
        YearMonth month = YearMonth.from(now.atZone(NexlifyTime.ZONE));
        YearMonth prev = month.minusMonths(1);
        List<DisputeEn> resolvedThisMonth = all.stream().filter(d -> d.getResolvedAt() != null
                && YearMonth.from(d.getResolvedAt().atZone(NexlifyTime.ZONE)).equals(month)).toList();
        List<DisputeEn> resolvedPrev = all.stream().filter(d -> d.getResolvedAt() != null
                && YearMonth.from(d.getResolvedAt().atZone(NexlifyTime.ZONE)).equals(prev)).toList();
        double avg = avgHours(resolvedThisMonth);
        double avgPrev = avgHours(resolvedPrev);
        List<DisputeEn> credits = resolvedThisMonth.stream()
                .filter(d -> "CREDIT".equals(d.getDecision()) || "REFUND".equals(d.getDecision())).toList();
        BigDecimal creditsAmount = credits.stream().map(d -> d.getDecidedAmountGross() == null ? BigDecimal.ZERO
                : d.getDecidedAmountGross()).reduce(BigDecimal.ZERO, BigDecimal::add);
        return new Views.DisputeStats(open.size(), overdue, avg, resolvedPrev.isEmpty() ? 0 : avg - avgPrev,
                money(amountOpen), credits.size(), money(creditsAmount));
    }

    // ---------------------------------------------------------------------- moderator

    @Transactional
    public Views.Dispute assign(String id, String assignee) {
        DisputeEn d = find(id);
        if (!d.isOpen()) throw OrderErrors.conflict(OrderErrors.DISPUTE_NOT_OPEN, "Dispute is not open");
        d.setAssignee(assignee);
        d.setStatus(DisputeEn.UNDER_REVIEW);
        d.setUpdatedAt(clock.instant());
        return admin(d, orders.findById(d.getOrderId()).orElseThrow(OrderErrors::orderNotFound));
    }

    /** T14 / T15. */
    @Transactional
    public Views.Dispute resolve(CurrentUser user, String id, String decision, String amount, String justification) {
        DisputeEn d = find(id);
        if (!d.isOpen()) throw OrderErrors.conflict(OrderErrors.DISPUTE_NOT_OPEN, "Dispute is already resolved");
        OrderEn order = orders.findById(d.getOrderId()).orElseThrow(OrderErrors::orderNotFound);
        String dec = decision == null ? "" : decision.toUpperCase();
        BigDecimal value = amount == null || amount.isBlank() ? BigDecimal.ZERO
                : new BigDecimal(amount).setScale(2, RoundingMode.HALF_UP);
        Instant now = clock.instant();
        String by = OrderService.isPlatform(user) ? "Moderator" : by(user);
        switch (dec) {
            case "ACCEPT" -> {
                value = BigDecimal.ZERO.setScale(2);
                d.setStatus("RESOLVED_ACCEPTED");
                if (order.getStatus() == OrderStatus.DISPUTED) saga.complete(order, by(user), "Spór oddalony");
            }
            case "CREDIT" -> {
                if (value.signum() <= 0) {
                    throw new BadRequestException("Credit amount must be positive");
                }
                if (value.compareTo(order.getTotalGross()) > 0) {
                    throw OrderErrors.unprocessable(OrderErrors.CREDIT_EXCEEDS_INVOICE, "Credit exceeds the invoice");
                }
                d.setStatus("RESOLVED_CREDIT");
                messages.issueCreditNote(order, value, "DISPUTE_CREDIT", d);
                if (order.getStatus() == OrderStatus.DISPUTED) saga.complete(order, by(user), "Korekta faktury");
            }
            case "REFUND" -> {
                value = order.getTotalGross();
                d.setStatus("RESOLVED_REFUND");
                messages.issueCreditNote(order, value, "DISPUTE_REFUND", d);
                if (order.getPaidGross().signum() > 0) {
                    messages.refundPayment(order, order.getPaidGross(), "DISPUTE_REFUND");
                }
                if (order.getStatus() == OrderStatus.DISPUTED) {
                    saga.cancel(order, "MODERATOR", justification, by(user), "PLATFORM", "Zwrot (spór)", false);
                }
            }
            default -> throw new BadRequestException("decision must be ACCEPT, CREDIT or REFUND");
        }
        d.setDecision(dec);
        d.setDecidedAmountGross(value);
        d.setJustification(justification == null ? "" : justification);
        d.setDecidedBy(by);
        d.setResolvedAt(now);
        d.setUpdatedAt(now);
        messages.disputeResolved(order, d);
        return admin(d, order);
    }

    @Transactional
    public Views.DisputeMessage addMessage(CurrentUser user, String id, String text) {
        DisputeEn d = find(id);
        OrderEn order = orders.findById(d.getOrderId()).orElseThrow(OrderErrors::orderNotFound);
        String role;
        String author;
        if (OrderService.isPlatform(user)) {
            role = "moderator";
            author = "Moderator";
        } else if (order.getBuyerCompanyId().equals(user.companyId())) {
            role = "buyer";
            author = order.getPlacedBy().isBlank() ? order.getBuyerName() : order.getPlacedBy();
        } else if (order.getSellerCompanyId().equals(user.companyId())) {
            role = "seller";
            author = order.getSellerName();
        } else {
            throw OrderErrors.orderNotFound();
        }
        DisputeMessageEn m = addMessage(d, author, role, text == null ? "" : text, clock.instant());
        return new Views.DisputeMessage(m.getId().toString(), m.getAuthor(), m.getRole(), m.getCreatedAt(), m.getText());
    }

    // ---------------------------------------------------------------------- projections

    private Views.Dispute admin(DisputeEn d, OrderEn o) {
        OrderLineEn line = claimLine(d, o);
        OrderInvoiceEn goods = invoices.findByOrderIdOrderByKindAsc(o.getId()).stream()
                .filter(i -> "GOODS".equals(i.getKind())).findFirst().orElse(null);
        int qty = d.getQuantity() > 0 ? d.getQuantity() : (line == null ? 0 : line.getQuantity());
        Views.DisputeInvoiceLine invLine = line == null ? new Views.DisputeInvoiceLine("", 0, "0.00", 23, "0.00", "0.00", "0.00")
                : invoiceLine(line, qty);
        Views.DisputeResolution resolution = d.getDecision() == null ? null : new Views.DisputeResolution(d.getDecision(),
                money(d.getDecidedAmountGross()), d.getJustification() == null ? "" : d.getJustification(),
                d.getCreditNoteNumber(), d.getResolvedAt(), d.getDecidedBy());
        return new Views.Dispute(d.getNumber(), d.getNumber(), o.getId().toString(), o.getOrderNumber(),
                new Views.DisputeParty(o.getBuyerCompanyId().toString(), o.getBuyerName()),
                new Views.DisputeParty(o.getSellerCompanyId().toString(), o.getSellerName()),
                d.getReason(), d.getStatus(), d.getDescription(), qty, money(d.getClaimGross()), d.getPhotos(),
                d.getSellerComment(), proposal(d.getSellerPosition()), null,
                new Views.DisputeInvoice(goods == null ? "" : goods.getNumber(), money(o.getTotalGross()), invLine),
                null, d.getOpenedAt(), d.getOpenedAt().plus(SLA), o.getPaymentDueAt(), d.getAssignee(), resolution);
    }

    private Views.BuyerDispute buyer(DisputeEn d, OrderEn o) {
        OrderLineEn line = claimLine(d, o);
        List<Views.DisputeMessage> msgs = messagesRepo.findByDisputeIdOrderByCreatedAtAsc(d.getId()).stream()
                .map(m -> new Views.DisputeMessage(m.getId().toString(), m.getAuthor(), m.getRole(), m.getCreatedAt(), m.getText()))
                .toList();
        return new Views.BuyerDispute(d.getNumber(), d.getNumber(), d.getStatus(), d.getReason(), o.getId().toString(),
                o.getOrderNumber(), true, o.getSellerName(), line == null ? "" : line.getProductName(),
                d.getQuantity(), line == null ? "szt." : line.getUnit(), money(d.getClaimGross()),
                d.getDecidedAmountGross() == null ? null : money(d.getDecidedAmountGross()), d.getCreditNoteNumber(),
                d.getOpenedAt(), d.getUpdatedAt(), d.getPhotos(), d.getDescription(), d.getResolvedAt(),
                d.getAssignee() != null ? d.getAssignee() : d.getDecidedBy(), d.getSellerComment(), null, msgs);
    }

    private static Views.DisputeInvoiceLine invoiceLine(OrderLineEn l, int qty) {
        BigDecimal net = l.getUnitPriceNet().multiply(BigDecimal.valueOf(qty)).setScale(2, RoundingMode.HALF_UP);
        BigDecimal vat = PricingService.vat(net, l.getVatRate());
        return new Views.DisputeInvoiceLine(l.getProductName(), qty, money(l.getUnitPriceNet()),
                l.getVatRate().doubleValue(), money(net), money(vat), money(net.add(vat)));
    }

    private static OrderLineEn claimLine(DisputeEn d, OrderEn o) {
        return o.getLines().stream().filter(l -> l.getOfferId().equals(d.getOfferId())).findFirst()
                .orElse(o.getLines().isEmpty() ? null : o.getLines().getFirst());
    }

    private static String proposal(String position) {
        if (position == null) return null;
        return switch (position) {
            case "credit" -> "CREDIT";
            case "reject" -> "ACCEPT";
            default -> null;
        };
    }

    private DisputeMessageEn addMessage(DisputeEn d, String author, String role, String text, Instant at) {
        DisputeMessageEn m = new DisputeMessageEn();
        m.setId(UUID.randomUUID());
        m.setDisputeId(d.getId());
        m.setAuthor(author == null ? "" : author);
        m.setRole(role);
        m.setText(text);
        m.setCreatedAt(at);
        return messagesRepo.save(m);
    }

    /** id = dispute number (SPR/…) or UUID. */
    private DisputeEn find(String id) {
        try {
            return disputes.findById(UUID.fromString(id)).orElseThrow(OrderErrors::orderNotFound);
        } catch (IllegalArgumentException notUuid) {
            return disputes.findByNumber(id).orElseThrow(OrderErrors::orderNotFound);
        }
    }

    private static double avgHours(List<DisputeEn> resolved) {
        return resolved.isEmpty() ? 0 : Math.round(resolved.stream()
                .mapToLong(d -> Duration.between(d.getOpenedAt(), d.getResolvedAt()).toMinutes()).average()
                .orElse(0) / 6.0) / 10.0;
    }

    private static String by(CurrentUser user) {
        return user.userId() == null ? "SYSTEM" : user.userId().toString();
    }
}
