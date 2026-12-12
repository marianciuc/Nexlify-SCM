package com.marianciuc.nexifly.inventory.trade.sales;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

/** Request/response shapes of the sales orders. */
public final class SalesOrderDtos {

    private SalesOrderDtos() {
    }

    /**
     * {@code paymentTermDays} null = the counterparty's; {@code dueDate} null = order date + payment term;
     * {@code orderDate} null = today. The lines replace the stored ones.
     */
    public record SalesOrderInput(UUID counterpartyId, UUID warehouseId, LocalDate orderDate, LocalDate dueDate,
                                  Integer paymentTermDays, String customerRef, String note, List<LineInput> lines,
                                  DeliveryInput delivery) {
    }

    /**
     * Delivery of the order (WS-6): {@code mode} PICKUP (absent) | OWN_FLEET. OWN_FLEET needs the company's TRANSPORT
     * module; to confirm it needs street, postal code, city, lat and lng. The window defaults to 08:00-16:00.
     */
    public record DeliveryInput(String mode, String street, String postalCode, String city, Double lat, Double lng,
                                LocalDate date, LocalTime windowFrom, LocalTime windowTo, String note) {
    }

    /** {@code status}: NONE | REQUESTED | READY | PLANNED | IN_TRANSIT | DELIVERED | FAILED | CANCELLED. */
    public record DeliveryView(String mode, String street, String postalCode, String city, Double lat, Double lng,
                               String date, String windowFrom, String windowTo, String note, String status,
                               String shipmentNumber, String deliveredAt) {
    }

    /**
     * {@code unit} blank = the base unit of the product. {@code netPrice} (per line unit) is a manual price and makes the
     * source MANUAL; absent, the price comes from the price resolver. {@code discountPct} is the line discount (0..100),
     * absent = 0.
     */
    public record LineInput(UUID productId, String unit, Integer quantity, BigDecimal netPrice, BigDecimal discountPct) {
    }

    /**
     * {@code unitCost}, {@code marginPct} and {@code belowCost} are for cost roles only. The availability fields are
     * quantities in base units (null once the order is closed, issued or cancelled).
     */
    public record LineView(String id, int lineNo, String productId, String sku, String name, String unit, int quantity,
                           int baseQuantity, int issuedBase, int invoicedBase, BigDecimal netPrice,
                           BigDecimal discountPct,
                           String priceSource, String vatRate, BigDecimal lineNet, BigDecimal lineVat,
                           BigDecimal lineGross, BigDecimal unitCost, BigDecimal marginPct, Boolean belowCost,
                           Long availableNow, Long availableAfterOtherOrders, Boolean shortage) {
    }

    /** A stock document (WZ) issued for the order. */
    public record DocRef(String id, String number, String type, String status) {
    }

    /** {@code advanceGross}: gross of the live advances (WS-4 §5.9), a trade price key (cut for the warehouse operator). */
    public record SalesOrderView(String id, String number, String status, String counterpartyId,
                                 String counterpartyName, String warehouseId, String warehouseCode,
                                 LocalDate orderDate, LocalDate dueDate, int paymentTermDays, String customerRef,
                                 String note, BigDecimal totalNet, BigDecimal totalVat, BigDecimal totalGross,
                                 String invoiceStatus, BigDecimal advanceGross, List<LineView> lines,
                                 List<DocRef> documents, DeliveryView delivery) {
    }

    /** A row of the order list. */
    public record SalesOrderSummary(String id, String number, String status, String counterpartyId,
                                    String counterpartyName, String warehouseId, LocalDate orderDate,
                                    LocalDate dueDate, BigDecimal totalNet, BigDecimal totalGross,
                                    String invoiceStatus, int lineCount, String deliveryMode,
                                    String deliveryStatus) {
    }
}
