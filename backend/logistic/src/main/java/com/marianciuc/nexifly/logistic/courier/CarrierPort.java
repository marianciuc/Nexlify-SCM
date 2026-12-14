package com.marianciuc.nexifly.logistic.courier;

/** Port to one external carrier (WS-7 spec §5.2): create a shipment, read its status, get the label, cancel. */
public interface CarrierPort {

    /** Value stored in {@code courier_shipments.provider}: FAKE or INPOST. */
    String code();

    /** Registers the parcel; the tracking number may still be missing (ShipX answers asynchronously). */
    ProviderParcel createShipment(ParcelRequest request);

    ProviderParcel getStatus(String providerShipmentId);

    /** The label in the requested format; {@code NOT_READY} while the carrier has not confirmed the shipment. */
    byte[] getLabel(String providerShipmentId, LabelFormat format);

    /** Cancels a shipment that has not been handed over; {@code REJECTED} when the carrier refuses. */
    void cancel(String providerShipmentId);

    enum LabelFormat {
        PDF("application/pdf", "pdf"), ZPL("application/octet-stream", "zpl"), EPL("application/octet-stream", "epl");

        private final String contentType;
        private final String extension;

        LabelFormat(String contentType, String extension) {
            this.contentType = contentType;
            this.extension = extension;
        }

        public String contentType() {
            return contentType;
        }

        public String extension() {
            return extension;
        }
    }

    enum ServiceType { LOCKER, COURIER }

    record Receiver(String companyName, String firstName, String lastName, String email, String phone) {
    }

    record Address(String street, String buildingNumber, String city, String postCode) {
    }

    /** {@code lockerCode} for LOCKER, {@code address} for COURIER; the other is null. */
    record ParcelRequest(ServiceType service, String size, int weightGrams, Receiver receiver, String lockerCode,
                         Address address, String reference, String comments) {
    }

    /** {@code rawStatus} is the carrier's own status name; {@code trackingNumber} is null until assigned. */
    record ProviderParcel(String providerId, String rawStatus, String trackingNumber) {
    }
}
