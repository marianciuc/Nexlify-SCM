package com.marianciuc.nexifly.inventory.transfer;

import com.fasterxml.jackson.annotation.JsonInclude;

/** Wire shapes of {@code frontend/src/api/warehouse/transfers.ts} and {@code rebalance.ts} (optional TS fields omitted when null). */
public final class TransferDtos {

    private TransferDtos() {
    }

    public record Vehicle(String plate, String type) {
    }

    /** {@code WarehouseTransfer}. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record WarehouseTransfer(
            String id,
            String number,
            String from,
            String to,
            String productName,
            int quantity,
            Integer receivedQuantity,
            String discrepancyNote,
            String status,
            String price,
            String unitCostBefore,
            String unitCostAfter,
            String neededBy,
            String createdAt,
            String createdBy,
            String tripNo,
            String tripNote,
            String runNo,
            String driverName,
            Vehicle vehicle,
            String scheduledAt,
            String issuedAt,
            String departedAt,
            String eta,
            String receivedAt,
            String mmOut,
            String mmIn,
            String failReason) {
    }

    /**
     * {@code CreateTransferInput}. {@code offerId} is an optional server-side extension (the UI identifies the
     * product by name within the source warehouse).
     */
    public record CreateTransferInput(String from, String to, String productName, Integer quantity, String neededBy,
                                      String price, String offerId) {
    }

    public record ReceiveTransferInput(Integer receivedQuantity, String note) {
    }

    /** Dispatch (MM−) input of the manual own-transport flow and of logistics ShipmentPickedUp. */
    public record DispatchTransferInput(String tripNo, String driverName, String vehiclePlate, String vehicleType,
                                        String eta) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record RebalanceSide(String warehouseCode, double coverDays, Integer onHand) {
    }

    /** {@code RebalanceProposal}. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record RebalanceProposalView(String id, String productName, RebalanceSide donor, RebalanceSide recipient,
                                        int quantity, Double coverAfterDays, String benefit, String price,
                                        String validUntil) {
    }

    /** {@code RebalanceThresholds} (GET response and PUT body). */
    public record RebalanceThresholds(Integer minCoverDays, Integer maxCoverDays, Integer targetCoverDays,
                                      Boolean autoPropose) {
    }

    public record RejectInput(String reason, String comment) {
    }
}
