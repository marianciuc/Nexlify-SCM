package com.marianciuc.nexifly.inventory.pricing;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.inventory.common.JsonText;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import tools.jackson.core.type.TypeReference;

/** Seller price list (SCR-204): per-offer net prices for a group of buyers in a period. */
@Entity
@Table(name = "price_lists")
@Getter
@Setter
public class PriceList {

    private static final TypeReference<List<String>> STRINGS = new TypeReference<>() {
    };

    @Embeddable
    @Getter
    @Setter
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Item {
        @Column(name = "offer_id")
        private UUID offerId;
        @Column(name = "net_price")
        private BigDecimal netPrice;
    }

    @Id
    private UUID id;
    @Column(name = "seller_company_id")
    private UUID sellerCompanyId;
    private String name;
    @Column(name = "buyers")
    private String buyersJson = "[]";
    @Column(name = "valid_from")
    private LocalDate validFrom;
    @Column(name = "valid_to")
    private LocalDate validTo;
    private boolean draft;
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "price_list_items", joinColumns = @JoinColumn(name = "price_list_id"))
    @OrderColumn(name = "position")
    private List<Item> items = new ArrayList<>();
    @Column(name = "created_at")
    private Instant createdAt;
    @Column(name = "updated_at")
    private Instant updatedAt;
    @Version
    private long version;

    public List<String> buyers() {
        return JsonText.read(buyersJson, STRINGS, List.of());
    }

    public void buyers(List<String> buyers) {
        this.buyersJson = JsonText.write(buyers == null ? List.of() : buyers);
    }
}
