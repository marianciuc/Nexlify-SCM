package com.marianciuc.nexifly.inventory.label;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.marianciuc.nexifly.commons.error.BadRequestException;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.inventory.common.Caller;
import com.marianciuc.nexifly.inventory.common.Ids;
import com.marianciuc.nexifly.inventory.documents.StockDocument;
import com.marianciuc.nexifly.inventory.documents.StockDocumentLine;
import com.marianciuc.nexifly.inventory.documents.StockDocumentLineRepository;
import com.marianciuc.nexifly.inventory.documents.StockDocumentRepository;
import com.marianciuc.nexifly.inventory.label.LabelDtos.BatchItem;
import com.marianciuc.nexifly.inventory.label.LabelDtos.BatchLabels;
import com.marianciuc.nexifly.inventory.label.LabelDtos.LocationItem;
import com.marianciuc.nexifly.inventory.label.LabelDtos.LocationLabels;
import com.marianciuc.nexifly.inventory.label.LabelDtos.ProductItem;
import com.marianciuc.nexifly.inventory.label.LabelDtos.ProductLabels;
import com.marianciuc.nexifly.inventory.label.LabelPdfRenderer.Format;
import com.marianciuc.nexifly.inventory.label.LabelPdfRenderer.Label;
import com.marianciuc.nexifly.inventory.location.LocationRepository;
import com.marianciuc.nexifly.inventory.location.WarehouseLocation;
import com.marianciuc.nexifly.inventory.location.WarehouseZone;
import com.marianciuc.nexifly.inventory.location.ZoneRepository;
import com.marianciuc.nexifly.inventory.product.Product;
import com.marianciuc.nexifly.inventory.product.ProductReads;
import com.marianciuc.nexifly.inventory.product.ProductRepository;
import com.marianciuc.nexifly.inventory.stock.Batch;
import com.marianciuc.nexifly.inventory.stock.BatchRepository;
import com.marianciuc.nexifly.inventory.stock.Warehouse;
import com.marianciuc.nexifly.inventory.stock.WarehouseRepository;

/**
 * Printable barcode labels for products, warehouse locations and batches. Every id must belong to the caller's
 * company (another company's id is 404 with the entity's own code). The label count is checked before anything is
 * rendered.
 */
@Service
public class LabelService {

    static final int MAX_LABELS = 2000;

    private final ProductRepository products;
    private final ProductReads productReads;
    private final LocationRepository locations;
    private final ZoneRepository zones;
    private final WarehouseRepository warehouses;
    private final BatchRepository batches;
    private final StockDocumentRepository documents;
    private final StockDocumentLineRepository lines;
    private final LabelPdfRenderer renderer;

    public LabelService(ProductRepository products, ProductReads productReads, LocationRepository locations,
                        ZoneRepository zones, WarehouseRepository warehouses, BatchRepository batches,
                        StockDocumentRepository documents, StockDocumentLineRepository lines,
                        LabelPdfRenderer renderer) {
        this.products = products;
        this.productReads = productReads;
        this.locations = locations;
        this.zones = zones;
        this.warehouses = warehouses;
        this.batches = batches;
        this.documents = documents;
        this.lines = lines;
        this.renderer = renderer;
    }

    @Transactional(readOnly = true)
    public byte[] productLabels(ProductLabels in) {
        UUID company = Caller.companyId();
        Format format = format(in == null ? null : in.format());
        List<Wanted> wanted = in != null && in.documentId() != null && !in.documentId().isBlank()
                ? fromDocument(company, in) : fromItems(in == null ? null : in.items());
        return renderer.render(format, expand(wanted, company));
    }

    @Transactional(readOnly = true)
    public byte[] locationLabels(LocationLabels in) {
        UUID company = Caller.companyId();
        Format format = format(in == null ? null : in.format());
        List<Wanted> wanted = new ArrayList<>();
        for (LocationItem item : requireItems(in == null ? null : in.items())) {
            wanted.add(new Wanted(id(item == null ? null : item.locationId()), copies(item.copies())));
        }
        checkTotal(wanted);
        Map<UUID, Warehouse> wh = new HashMap<>();
        Map<UUID, WarehouseZone> zoneById = new HashMap<>();
        List<Label> out = new ArrayList<>();
        for (Wanted w : wanted) {
            WarehouseLocation loc = locations.findById(w.id()).orElseThrow(LabelService::locationNotFound);
            Warehouse warehouse = wh.computeIfAbsent(loc.getWarehouseId(), id -> warehouses.findById(id).orElse(null));
            if (warehouse == null || !company.equals(warehouse.getOwnerCompanyId())) {
                throw locationNotFound();
            }
            WarehouseZone zone = loc.getZoneId() == null ? null
                    : zoneById.computeIfAbsent(loc.getZoneId(), id -> zones.findById(id).orElse(null));
            Label label = LabelPdfRenderer.location(loc.getCode(), warehouse.getCode() + " " + warehouse.getName(),
                    zone == null ? "" : zone.getCode().equals(zone.getName()) ? zone.getCode()
                            : zone.getCode() + " " + zone.getName());
            repeat(out, label, w.copies());
        }
        return renderer.render(format, out);
    }

    @Transactional(readOnly = true)
    public byte[] batchLabels(BatchLabels in) {
        UUID company = Caller.companyId();
        Format format = format(in == null ? null : in.format());
        List<Wanted> wanted = new ArrayList<>();
        for (BatchItem item : requireItems(in == null ? null : in.items())) {
            wanted.add(new Wanted(id(item == null ? null : item.batchId()), copies(item.copies())));
        }
        checkTotal(wanted);
        Map<UUID, Batch> found = batches.findAllById(wanted.stream().map(Wanted::id).collect(Collectors.toSet()))
                .stream().filter(b -> company.equals(b.getSellerCompanyId()))
                .collect(Collectors.toMap(Batch::getId, Function.identity()));
        Set<UUID> productIds = found.values().stream().map(Batch::getOfferId).collect(Collectors.toSet());
        Map<UUID, String> names = productReads.names(productIds);
        Map<UUID, Warehouse> wh = warehouses.findByIdIn(
                found.values().stream().map(Batch::getWarehouseId).collect(Collectors.toSet())).stream()
                .collect(Collectors.toMap(Warehouse::getId, Function.identity()));
        List<Label> out = new ArrayList<>();
        for (Wanted w : wanted) {
            Batch b = found.get(w.id());
            if (b == null) {
                throw new NotFoundException("Batch not found");
            }
            Warehouse warehouse = wh.get(b.getWarehouseId());
            Label label = LabelPdfRenderer.batch(b.getBatchNo(), names.getOrDefault(b.getOfferId(), ""),
                    warehouse == null ? "" : warehouse.getCode(),
                    b.getExpiresAt() == null ? null : b.getExpiresAt().toString(), b.getLocation());
            repeat(out, label, w.copies());
        }
        return renderer.render(format, out);
    }

    // ---------------------------------------------------------------------------------------------- products

    private List<Wanted> fromItems(List<ProductItem> items) {
        List<Wanted> wanted = new ArrayList<>();
        for (ProductItem item : requireItems(items)) {
            wanted.add(new Wanted(id(item == null ? null : item.productId()), copies(item.copies())));
        }
        return wanted;
    }

    private List<Wanted> fromDocument(UUID company, ProductLabels in) {
        boolean perUnit = switch (in.per() == null || in.per().isBlank() ? "LINE" : in.per().trim().toUpperCase()) {
            case "LINE" -> false;
            case "UNIT" -> true;
            default -> throw new BadRequestException("per must be LINE or UNIT");
        };
        StockDocument doc = documents.findByIdAndOwnerCompanyId(id(in.documentId()), company)
                .orElseThrow(() -> new NotFoundException("Stock document not found"));
        if (!"PZ".equals(doc.getType()) || !StockDocument.POSTED.equals(doc.getStatus())) {
            throw new BadRequestException("Labels by document are printed for a posted PZ only");
        }
        List<Wanted> wanted = new ArrayList<>();
        for (StockDocumentLine line : lines.findByDocumentIdOrderByLineNo(doc.getId())) {
            int n = perUnit ? line.getQuantity() : 1;
            if (n > 0 && line.getOfferId() != null) {
                wanted.add(new Wanted(line.getOfferId(), n));
            }
        }
        if (wanted.isEmpty()) {
            throw new BadRequestException("The document has no lines to label");
        }
        return wanted;
    }

    private List<Label> expand(List<Wanted> wanted, UUID company) {
        checkTotal(wanted);
        Map<UUID, Product> byId = new HashMap<>();
        for (Wanted w : wanted) {
            byId.computeIfAbsent(w.id(), id -> products.findByIdAndCompanyId(id, company)
                    .orElseThrow(() -> new NotFoundException("PRODUCT_NOT_FOUND", "Product not found")));
        }
        Map<UUID, String> units = productReads.unitLabels(byId.keySet());
        List<Label> out = new ArrayList<>();
        for (Wanted w : wanted) {
            Product p = byId.get(w.id());
            repeat(out, LabelPdfRenderer.product(p.getName(), p.getSku(),
                    units.getOrDefault(p.getId(), p.getBaseUnit()), p.getGtin()), w.copies());
        }
        return out;
    }

    // ------------------------------------------------------------------------------------------------ helpers

    private record Wanted(UUID id, int copies) {
    }

    private static void repeat(List<Label> out, Label label, int copies) {
        for (int i = 0; i < copies; i++) {
            out.add(label);
        }
    }

    private static Format format(String raw) {
        try {
            return Format.valueOf(raw == null ? "" : raw.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new BadRequestException("format must be A4_3X7 or SINGLE_60X40");
        }
    }

    private static <T> List<T> requireItems(List<T> items) {
        if (items == null || items.isEmpty() || items.contains(null)) {
            throw new BadRequestException("items must not be empty or contain null");
        }
        return items;
    }

    private static UUID id(String raw) {
        UUID id = Ids.uuidOrNull(raw);
        if (id == null) {
            throw new BadRequestException("id must be a UUID");
        }
        return id;
    }

    private static int copies(Integer raw) {
        int c = raw == null ? 1 : raw;
        if (c < 1) {
            throw new BadRequestException("copies must be at least 1");
        }
        return c;
    }

    private static void checkTotal(List<Wanted> wanted) {
        long total = 0;
        for (Wanted w : wanted) {
            total += w.copies();
            if (total > MAX_LABELS) {
                throw new BadRequestException("At most " + MAX_LABELS + " labels per request");
            }
        }
    }

    private static NotFoundException locationNotFound() {
        return new NotFoundException("LOCATION_NOT_FOUND", "Location not found");
    }
}
