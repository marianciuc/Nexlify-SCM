package com.marianciuc.nexifly.inventory.fulfilment;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;

/** Wire shapes of {@code frontend/src/api/warehouse/types.ts} (fulfilment + loading) and the hook inputs. */
public final class FulfilmentDtos {

    private FulfilmentDtos() {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record BatchOption(String batchNo, String expiresAt, String location, int available, String blockedReason) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PickLine(String id, String productName, String shortName, String batchNo, String batchExpiresAt,
                           String location, int quantity, int picked, String status, boolean fefo,
                           String deviationReason, double weightKgPerUnit, List<BatchOption> batchOptions) {
    }

    public record HandlingUnitView(String sscc, String type, String contents, double weightKg) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record FulfillmentOrder(String id, String orderNumber, String buyerName, String warehouseCode,
                                   String deliveryStart, String deliveryEnd, String cutoffAt, String status,
                                   long weightKg, List<PickLine> lines, List<HandlingUnitView> units, String wzNumber,
                                   String wzStatus, String deliveryCity) {
    }

    public record PickInput(String orderId, String lineId, Integer quantity) {
    }

    public record BatchChangeInput(String orderId, String lineId, String batchNo, String reason) {
    }

    public record OrderInput(String orderId) {
    }
}
