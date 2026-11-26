package com.marianciuc.nexifly.orders.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.marianciuc.nexifly.orders.domain.OrderStatus;
import com.marianciuc.nexifly.orders.domain.entity.OrderEn;

public interface OrderRepository extends JpaRepository<OrderEn, UUID> {

    List<OrderEn> findByBuyerCompanyIdOrderByPlacedAtDesc(UUID buyerCompanyId);

    List<OrderEn> findBySellerCompanyIdOrderByPlacedAtDesc(UUID sellerCompanyId);

    List<OrderEn> findAllByOrderByPlacedAtDesc();

    List<OrderEn> findByCheckoutGroupIdOrderByOrderNumberAsc(UUID checkoutGroupId);

    Optional<OrderEn> findByOrderNumber(String orderNumber);

    Optional<OrderEn> findByRfqAwardId(UUID rfqAwardId);

    Optional<OrderEn> findByBuyerCompanyIdAndExternalRef(UUID buyerCompanyId, String externalRef);

    long countByBuyerCompanyIdAndStatusIn(UUID buyerCompanyId, Collection<OrderStatus> statuses);

    @Query(value = "SELECT nextval('orders.order_number_seq')", nativeQuery = true)
    long nextOrderNumber();

    @Query(value = "SELECT nextval('orders.dispute_number_seq')", nativeQuery = true)
    long nextDisputeNumber();
}
