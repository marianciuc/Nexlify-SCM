package com.marianciuc.nexifly.inventory.pricing;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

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

/** Price contract (umowa cenowa, SCR-215/216) between the seller and one buyer company. */
@Entity
@Table(name = "price_contracts")
@Getter
@Setter
public class PriceContract {

    @Embeddable
    @Getter
    @Setter
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Line {
        @Column(name = "offer_id")
        private UUID offerId;
        @Column(name = "net_price")
        private BigDecimal netPrice;
        @Column(name = "min_qty")
        private int minQty;
    }

    /** event: created | lineAdded | updated | ended. */
    @Embeddable
    @Getter
    @Setter
    @NoArgsConstructor
    @AllArgsConstructor
    public static class HistoryEntry {
        private Instant at;
        @Column(name = "by_user")
        private String byUser;
        private String event;
        private String subject;
    }

    @Id
    private UUID id;
    @Column(name = "seller_company_id")
    private UUID sellerCompanyId;
    private String number;
    @Column(name = "buyer_name")
    private String buyerName;
    @Column(name = "buyer_company_id")
    private UUID buyerCompanyId;
    @Column(name = "valid_from")
    private LocalDate validFrom;
    @Column(name = "valid_to")
    private LocalDate validTo;
    private boolean ended;
    @Column(name = "signed_by")
    private String signedBy = "";
    private String terms = "";
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "price_contract_lines", joinColumns = @JoinColumn(name = "contract_id"))
    @OrderColumn(name = "position")
    private List<Line> lines = new ArrayList<>();
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "price_contract_history", joinColumns = @JoinColumn(name = "contract_id"))
    @OrderColumn(name = "position")
    private List<HistoryEntry> history = new ArrayList<>();
    @Column(name = "created_at")
    private Instant createdAt;
    @Column(name = "updated_at")
    private Instant updatedAt;
    @Version
    private long version;
}
