package com.marianciuc.nexifly.orders.repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.marianciuc.nexifly.orders.domain.OrderStatus;
import com.marianciuc.nexifly.orders.domain.entity.OrderEn;

public interface OrderRepository extends JpaRepository<OrderEn, UUID> {

    List<OrderEn> findByBuyerCompanyIdOrderByPlacedAtDesc(UUID buyerCompanyId);

    List<OrderEn> findBySellerCompanyIdOrderByPlacedAtDesc(UUID sellerCompanyId);

    List<OrderEn> findAllByOrderByPlacedAtDesc();

    // Bounded list pages for GET /orders (PERF-API, NFR-001): newest first inside a placedAt window, no count query
    // (List + Pageable → LIMIT/OFFSET only). Indexes: (buyer|seller_company_id, placed_at DESC) and
    // (…, status, placed_at DESC), V14.

    @Query("select o from OrderEn o where o.buyerCompanyId = :company and o.status in :statuses "
            + "and o.placedAt >= :from and o.placedAt < :to order by o.placedAt desc, o.id desc")
    List<OrderEn> pageForBuyer(@Param("company") UUID company, @Param("statuses") Collection<OrderStatus> statuses,
                               @Param("from") Instant from, @Param("to") Instant to, Pageable page);

    @Query("select o from OrderEn o where o.sellerCompanyId = :company and o.status in :statuses "
            + "and o.placedAt >= :from and o.placedAt < :to order by o.placedAt desc, o.id desc")
    List<OrderEn> pageForSeller(@Param("company") UUID company, @Param("statuses") Collection<OrderStatus> statuses,
                                @Param("from") Instant from, @Param("to") Instant to, Pageable page);

    @Query("select o from OrderEn o where o.status in :statuses "
            + "and o.placedAt >= :from and o.placedAt < :to order by o.placedAt desc, o.id desc")
    List<OrderEn> pageForPlatform(@Param("statuses") Collection<OrderStatus> statuses,
                                  @Param("from") Instant from, @Param("to") Instant to, Pageable page);

    List<OrderEn> findByCheckoutGroupIdOrderByOrderNumberAsc(UUID checkoutGroupId);

    Optional<OrderEn> findByOrderNumber(String orderNumber);

    Optional<OrderEn> findByRfqAwardId(UUID rfqAwardId);

    Optional<OrderEn> findByBuyerCompanyIdAndExternalRef(UUID buyerCompanyId, String externalRef);

    long countByBuyerCompanyIdAndStatusIn(UUID buyerCompanyId, Collection<OrderStatus> statuses);

    long countBySellerCompanyIdAndDeliveryModeAndStatusIn(UUID sellerCompanyId, String deliveryMode,
                                                          Collection<OrderStatus> statuses);

    @Query(value = "SELECT nextval('orders.order_number_seq')", nativeQuery = true)
    long nextOrderNumber();

    @Query(value = "SELECT nextval('orders.dispute_number_seq')", nativeQuery = true)
    long nextDisputeNumber();
}
