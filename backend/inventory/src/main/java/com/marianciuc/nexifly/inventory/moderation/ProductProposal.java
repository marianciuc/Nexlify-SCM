package com.marianciuc.nexifly.inventory.moderation;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.marianciuc.nexifly.inventory.common.JsonText;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.Getter;
import lombok.Setter;
import tools.jackson.core.type.TypeReference;

/**
 * Product proposal (vault 33 §3.2 {@code ProductProposal}). {@code source = OFFER} marks the record written when a
 * seller attaches an offer to an existing master product (always LINKED; hidden from the moderation queue).
 */
@Entity
@Table(name = "product_proposals")
@Getter
@Setter
public class ProductProposal {

    public static final String SOURCE_PROPOSAL = "PROPOSAL";
    public static final String SOURCE_OFFER = "OFFER";

    /** Seller history row ({@code catalog/seller-types.ts:ProposalHistoryEntry}). */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record HistoryEntry(String at, String event, String note) {
    }

    public record Candidate(String productId, double similarity) {
    }

    public record PhotoRef(String fileName, String sizeMb) {
    }

    private static final TypeReference<List<HistoryEntry>> HISTORY = new TypeReference<>() {
    };
    private static final TypeReference<List<Candidate>> CANDIDATES = new TypeReference<>() {
    };
    private static final TypeReference<List<PhotoRef>> PHOTOS = new TypeReference<>() {
    };

    @Id
    private UUID id;
    @Column(name = "proposer_company_id")
    private UUID proposerCompanyId;
    @Column(name = "proposer_user_id")
    private UUID proposerUserId;
    private String source = SOURCE_PROPOSAL;
    private String status;
    private String name;
    private String gtin;
    private String brand = "";
    @Column(name = "category_id")
    private String categoryId;
    private String unit = "szt.";
    @Column(name = "pallet_qty")
    private int palletQty;
    @Column(name = "sds_attached")
    private boolean sdsAttached;
    @Column(name = "volume_l")
    private String volumeL;
    private String ph;
    @Column(name = "weight_kg")
    private String weightKg;
    @Column(name = "photos")
    private String photosJson = "[]";
    private String payload;
    @Column(name = "match_score")
    private BigDecimal matchScore = BigDecimal.ZERO;
    @Column(name = "candidates")
    private String candidatesJson = "[]";
    @Column(name = "master_product_id")
    private UUID masterProductId;
    @Column(name = "resulting_master_id")
    private UUID resultingMasterId;
    @Column(name = "offer_id")
    private UUID offerId;
    @Column(name = "history")
    private String historyJson = "[]";
    @Column(name = "submitted_at")
    private Instant submittedAt;
    @Column(name = "sla_due_at")
    private Instant slaDueAt;
    @Column(name = "decided_at")
    private Instant decidedAt;
    @Column(name = "decided_by")
    private String decidedBy;
    @Column(name = "reject_reason")
    private String rejectReason;
    @Column(name = "reject_comment")
    private String rejectComment;
    @Column(name = "created_at")
    private Instant createdAt;
    @Column(name = "updated_at")
    private Instant updatedAt;
    @Version
    private long version;

    public List<HistoryEntry> history() {
        return JsonText.read(historyJson, HISTORY, List.of());
    }

    public void addHistory(Instant at, String event, String note) {
        List<HistoryEntry> list = new ArrayList<>(history());
        list.add(new HistoryEntry(at.toString(), event, note == null || note.isBlank() ? null : note));
        this.historyJson = JsonText.write(list);
    }

    public List<Candidate> candidates() {
        return JsonText.read(candidatesJson, CANDIDATES, List.of());
    }

    public void candidates(List<Candidate> candidates) {
        this.candidatesJson = JsonText.write(candidates == null ? List.of() : candidates);
    }

    public List<PhotoRef> photos() {
        return JsonText.read(photosJson, PHOTOS, List.of());
    }

    public void photos(List<PhotoRef> photos) {
        this.photosJson = JsonText.write(photos == null ? List.of() : photos);
    }

    public boolean isOpen() {
        return ProposalStatus.IN_REVIEW.name().equals(status) || ProposalStatus.PROVISIONAL_CREATED.name().equals(status);
    }
}
