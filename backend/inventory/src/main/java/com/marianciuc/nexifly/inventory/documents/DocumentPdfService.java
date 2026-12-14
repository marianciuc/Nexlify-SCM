package com.marianciuc.nexifly.inventory.documents;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.time.NexlifyTime;
import com.marianciuc.nexifly.inventory.common.Caller;
import com.marianciuc.nexifly.inventory.common.CostVisibility;
import com.marianciuc.nexifly.inventory.common.Dec;
import com.marianciuc.nexifly.inventory.common.Ids;
import com.marianciuc.nexifly.inventory.common.JsonText;
import com.marianciuc.nexifly.inventory.documents.DocumentDtos.StockDocCost;
import com.marianciuc.nexifly.inventory.documents.StockDocumentPdfRenderer.PdfCost;
import com.marianciuc.nexifly.inventory.documents.StockDocumentPdfRenderer.PdfDocument;
import com.marianciuc.nexifly.inventory.documents.StockDocumentPdfRenderer.PdfLine;
import com.marianciuc.nexifly.inventory.documents.StockRefs.ProductInfo;
import com.marianciuc.nexifly.inventory.stock.Batch;
import com.marianciuc.nexifly.inventory.stock.BatchMovement;
import com.marianciuc.nexifly.inventory.stock.BatchMovementRepository;
import com.marianciuc.nexifly.inventory.stock.BatchRepository;
import com.marianciuc.nexifly.inventory.stock.Warehouse;

import tools.jackson.core.type.TypeReference;

/**
 * {@code GET /api/v1/inventory/documents/{id}/pdf} (vault note 34 §4, §9). The reference is the document UUID or its
 * number ({@code PZ/SZC1/2026/11/0042}, URL-encoded). A WZ booked by the reservation saga on pickup exists only as
 * batch-card lines (no {@code stock_documents} row); its PDF is assembled from those lines. Foreign / unknown → 404.
 */
@Service
public class DocumentPdfService {

    /** Rendered PDF with its download name. */
    public record Pdf(String fileName, byte[] content) {
    }

    private static final TypeReference<List<StockDocCost>> COSTS = new TypeReference<>() {
    };

    private final StockDocumentRepository docs;
    private final StockDocumentLineRepository lines;
    private final BatchMovementRepository movements;
    private final BatchRepository batches;
    private final StockRefs refs;
    private final StockDocumentPdfRenderer renderer;

    public DocumentPdfService(StockDocumentRepository docs, StockDocumentLineRepository lines,
                              BatchMovementRepository movements, BatchRepository batches, StockRefs refs,
                              StockDocumentPdfRenderer renderer) {
        this.docs = docs;
        this.lines = lines;
        this.movements = movements;
        this.batches = batches;
        this.refs = refs;
        this.renderer = renderer;
    }

    @Transactional(readOnly = true)
    public Pdf pdf(String idOrNumber) {
        UUID company = Caller.companyId();
        Map<UUID, Warehouse> wh = refs.warehouses(company);
        boolean showCost = CostVisibility.canSeeCost();
        UUID id = Ids.uuidOrNull(idOrNumber);
        Optional<StockDocument> doc = id != null ? docs.findByIdAndOwnerCompanyId(id, company)
                : docs.findByOwnerCompanyIdAndNumber(company, idOrNumber);
        PdfDocument model = doc.map(d -> fromDocument(d, wh, showCost))
                .or(() -> id == null ? fromCard(company, idOrNumber, wh, showCost) : Optional.empty())
                .orElseThrow(() -> new NotFoundException("Stock document not found"));
        String name = (model.number() == null || model.number().isBlank() ? model.type() + "-szkic"
                : model.number().replace('/', '-')) + ".pdf";
        return new Pdf(name, renderer.render(model));
    }

    /**
     * The cost printed next to the quantity: per entered unit for a line entered in an additional unit (the entered
     * price of a receipt, the batch cost times units-per-entered-unit for an issue), per base unit otherwise.
     */
    private static String printedCost(StockDocumentLine l) {
        if (l.getEnteredUnit() == null) {
            return Dec.money(l.getUnitCost());
        }
        if (l.getEnteredPrice() != null) {
            return Dec.money(l.getEnteredPrice());
        }
        Integer entered = l.getEnteredQuantity();
        if (entered == null || entered <= 0 || l.getPrice() == null) {
            return Dec.money(l.getUnitCost());
        }
        return Dec.money(l.getPrice().multiply(BigDecimal.valueOf(l.getQuantity()))
                .divide(BigDecimal.valueOf(entered), 4, java.math.RoundingMode.HALF_UP));
    }

    PdfDocument fromDocument(StockDocument d, Map<UUID, Warehouse> wh, boolean showCost) {
        Warehouse w = wh.get(d.getWarehouseId());
        Warehouse t = d.getTargetWarehouseId() == null ? null : wh.get(d.getTargetWarehouseId());
        List<StockDocumentLine> docLines = lines.findByDocumentIdOrderByLineNo(d.getId());
        Map<String, String> unitLabels = docLines.stream().anyMatch(l -> l.getEnteredUnit() != null)
                ? refs.unitLabels() : Map.of();
        // a line entered in an additional unit prints what was typed (3 karton at the entered price); other lines print the base quantity and unit cost
        List<PdfLine> rows = docLines.stream()
                .map(l -> new PdfLine(l.getProductName(), blank(l.getGtin()), l.getBatchNo(),
                        l.getExpiresAt() == null ? null : l.getExpiresAt().toString(),
                        l.getEnteredUnit() == null ? l.getQuantity() : l.getEnteredQuantity(),
                        l.getEnteredUnit() == null ? l.getUnit()
                                : unitLabels.getOrDefault(l.getEnteredUnit(), l.getEnteredUnit()),
                        printedCost(l),
                        Dec.money(l.getValue())))
                .toList();
        List<PdfCost> costs = JsonText.read(d.getCostsJson(), COSTS, List.of()).stream()
                .map(c -> new PdfCost(c.kind(), c.note(), c.amount(), c.key())).toList();
        return new PdfDocument(d.getNumber(), d.getType(), d.getStatus(),
                d.getDocDate() == null ? null : d.getDocDate().toString(), label(w),
                w == null ? null : blank(w.getAddress()), t == null ? null : label(t),
                blank(d.getSupplierName() != null ? d.getSupplierName() : d.getCounterparty()),
                blank(d.getSupplierDocNo()), d.getReason() == null ? null : blank(StockDocumentService.reasonText(d.getReason())), blank(d.getRefDocNo()),
                blank(d.getOrderNo() != null ? d.getOrderNo() : d.getTradeOrderNo()), d.getCreatedBy(), d.getPostedAt() == null ? null : d.getPostedAt().toString(),
                d.getPostedBy(), rows, costs, Dec.money(d.getValue()), showCost);
    }

    /** WZ (or any booking) known only from the batch cards of the company's batches. */
    Optional<PdfDocument> fromCard(UUID company, String number, Map<UUID, Warehouse> wh, boolean showCost) {
        // a relocation is a card line, not a document
        List<BatchMovement> card = movements.findByDocumentNoOrderByAtAsc(number).stream()
                .filter(m -> !"RELOCATE".equals(m.getDocumentType())).toList();
        if (card.isEmpty()) {
            return Optional.empty();
        }
        Map<UUID, Batch> owned = batches.findAllById(card.stream().map(BatchMovement::getBatchId).distinct().toList())
                .stream().filter(b -> company.equals(b.getSellerCompanyId()))
                .collect(Collectors.toMap(Batch::getId, Function.identity()));
        List<BatchMovement> mine = card.stream().filter(m -> owned.containsKey(m.getBatchId())).toList();
        if (mine.isEmpty()) {
            return Optional.empty();
        }
        Map<UUID, ProductInfo> products = refs.products(owned.values().stream().map(Batch::getOfferId)
                .collect(Collectors.toSet()));
        BigDecimal total = BigDecimal.ZERO;
        List<PdfLine> rows = new ArrayList<>();
        for (BatchMovement m : mine) {
            Batch b = owned.get(m.getBatchId());
            ProductInfo p = products.get(b.getOfferId());
            int qty = Math.abs(m.getQuantity());
            BigDecimal value = m.getUnitCost().multiply(BigDecimal.valueOf(qty));
            total = total.add(value);
            rows.add(new PdfLine(p == null ? "" : p.name(), p == null ? null : p.gtin(), b.getBatchNo(),
                    b.getExpiresAt() == null ? null : b.getExpiresAt().toString(), qty,
                    p == null ? "szt." : p.baseUnitLabel(), Dec.money(m.getUnitCost()), Dec.money(value)));
        }
        BatchMovement first = mine.getFirst();
        Warehouse w = wh.get(owned.get(first.getBatchId()).getWarehouseId());
        String counterparty = first.getBuyerName() != null ? first.getBuyerName() : blank(first.getTargetShort());
        return Optional.of(new PdfDocument(number, first.getDocumentType(), "POSTED",
                first.getAt().atZone(NexlifyTime.ZONE).toLocalDate().toString(),
                label(w), w == null ? null : blank(w.getAddress()), null, counterparty, null, null, null,
                first.getOrderNo(), "SYSTEM", first.getAt().toString(), "SYSTEM", rows, List.of(), Dec.money(total),
                showCost));
    }

    private static String label(Warehouse w) {
        return w == null ? "" : w.getCode() + " · " + w.getName();
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s;
    }
}
