package com.marianciuc.nexifly.orders.repository;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.marianciuc.nexifly.orders.domain.entity.DeliveryQuoteEn;

public interface DeliveryQuoteRepository extends JpaRepository<DeliveryQuoteEn, UUID> {
}
