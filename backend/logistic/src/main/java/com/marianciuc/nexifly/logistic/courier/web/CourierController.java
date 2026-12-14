package com.marianciuc.nexifly.logistic.courier.web;

import java.time.YearMonth;
import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.commons.context.TenantContext;
import com.marianciuc.nexifly.logistic.common.LogisticsErrors;
import com.marianciuc.nexifly.logistic.common.Roles;
import com.marianciuc.nexifly.logistic.courier.CarrierPort;
import com.marianciuc.nexifly.logistic.courier.CarrierPort.Address;
import com.marianciuc.nexifly.logistic.courier.CarrierPort.Receiver;
import com.marianciuc.nexifly.logistic.courier.CourierService;
import com.marianciuc.nexifly.logistic.courier.CourierShipmentEn;
import com.marianciuc.nexifly.logistic.courier.CourierStatus;
import com.marianciuc.nexifly.logistic.courier.web.CourierDtos.ConfigView;
import com.marianciuc.nexifly.logistic.courier.web.CourierDtos.CourierView;
import com.marianciuc.nexifly.logistic.courier.web.CourierDtos.CreateRequest;
import com.marianciuc.nexifly.logistic.courier.web.CourierDtos.OrderParcelView;
import com.marianciuc.nexifly.logistic.courier.web.CourierDtos.SimulateRequest;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Courier delivery (WS-7). The seller endpoints act for the caller's company only (company from the token); an id of another
 * company answers 404. The order endpoint serves the seller and the buyer of an order.
 */
@RestController
@RequestMapping("/api/v1/logistics/courier")
public class CourierController {

    private static final String SELLER = Roles.COURIER;

    private final CourierService service;

    public CourierController(CourierService service) {
        this.service = service;
    }

    @GetMapping("/config")
    @PreAuthorize(SELLER)
    public ConfigView config() {
        company();
        CourierService.Config c = service.config();
        return new ConfigView(c.provider(), c.live(), c.simulation(), c.pricePerLabel(), "PLN",
                List.of("LOCKER", "COURIER"), List.of("A", "B", "C"));
    }

    @GetMapping("/shipments")
    @PreAuthorize(SELLER)
    public List<CourierView> list(@RequestParam(required = false) CourierStatus status,
                                  @RequestParam(required = false) UUID salesOrderId,
                                  @RequestParam(required = false) UUID orderId,
                                  @RequestParam(defaultValue = "50") int limit) {
        if (limit < 1 || limit > 100) {
            throw LogisticsErrors.unprocessable("COURIER_PARAM_INVALID", "limit must be 1..100");
        }
        UUID sourceId = salesOrderId;
        return service.list(company(), status, sourceId, orderId, limit).stream().map(c -> CourierView.of(c, null)).toList();
    }

    @PostMapping("/shipments")
    @PreAuthorize(SELLER)
    @ResponseStatus(HttpStatus.CREATED)
    public CourierView create(@Valid @RequestBody CreateRequest r) {
        CurrentUser user = TenantContext.require();
        Receiver receiver = new Receiver(r.receiver().companyName(), r.receiver().firstName().trim(),
                r.receiver().lastName().trim(), r.receiver().email().trim(), phone(r.receiver().phone()));
        Address address = r.address() == null ? null : new Address(r.address().street().trim(),
                r.address().buildingNumber().trim(), r.address().city().trim(), r.address().postCode());
        CourierShipmentEn c = service.create(company(), user.email(), new CourierService.Create(r.sourceType(),
                r.shipmentId(), r.salesOrderId(), r.sourceNumber(), r.service(), r.parcelSize(), r.weightGrams(), receiver,
                r.lockerCode(), address, r.reference(), r.comments()));
        return view(c);
    }

    @GetMapping("/shipments/{id}")
    @PreAuthorize(SELLER)
    public CourierView get(@PathVariable UUID id) {
        return view(service.get(company(), id));
    }

    @PostMapping("/shipments/{id}/refresh")
    @PreAuthorize(SELLER)
    public CourierView refresh(@PathVariable UUID id) {
        return view(service.refresh(company(), id));
    }

    @PostMapping("/shipments/{id}/cancel")
    @PreAuthorize(SELLER)
    public CourierView cancel(@PathVariable UUID id) {
        return view(service.cancel(company(), id));
    }

    @PostMapping("/shipments/{id}/simulate")
    @PreAuthorize(SELLER)
    public CourierView simulate(@PathVariable UUID id, @Valid @RequestBody SimulateRequest r) {
        return view(service.simulate(company(), id, r.status()));
    }

    @GetMapping("/shipments/{id}/label")
    @PreAuthorize(SELLER)
    public ResponseEntity<byte[]> label(@PathVariable UUID id, @RequestParam(defaultValue = "pdf") String format) {
        CarrierPort.LabelFormat f;
        try {
            f = CarrierPort.LabelFormat.valueOf(format.toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw LogisticsErrors.unprocessable("COURIER_PARAM_INVALID", "format must be pdf, zpl or epl");
        }
        CourierService.LabelFile file = service.label(company(), id, f);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(file.contentType()))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(file.filename()).build().toString())
                .cacheControl(CacheControl.noStore())
                .header("X-Content-Type-Options", "nosniff")
                .body(file.content());
    }

    @GetMapping("/usage")
    @PreAuthorize(SELLER)
    public CourierService.Usage usage(@RequestParam(required = false) String month) {
        YearMonth ym;
        try {
            ym = month == null ? YearMonth.now(java.time.ZoneId.of("Europe/Warsaw")) : YearMonth.parse(month);
        } catch (java.time.format.DateTimeParseException e) {
            throw LogisticsErrors.unprocessable("COURIER_PARAM_INVALID", "month must be YYYY-MM");
        }
        return service.usage(company(), ym);
    }

    /** Parcels of an order, for its seller and its buyer; nobody else sees any. */
    @GetMapping("/orders/{orderId}")
    @PreAuthorize("isAuthenticated()")
    public List<OrderParcelView> ofOrder(@PathVariable UUID orderId) {
        return service.forOrder(company(), orderId).stream()
                .map(c -> OrderParcelView.of(c, service.timeline(c.getId()))).toList();
    }

    private CourierView view(CourierShipmentEn c) {
        return CourierView.of(c, service.timeline(c.getId()));
    }

    private static UUID company() {
        UUID company = TenantContext.require().companyId();
        if (company == null) {
            throw LogisticsErrors.notFound("Company");
        }
        return company;
    }

    /** Nine digits, without the +48 prefix, spaces or dashes (ShipX expects a national number). */
    private static String phone(String raw) {
        String digits = raw.replaceAll("[^0-9]", "");
        if (digits.length() == 11 && digits.startsWith("48")) {
            digits = digits.substring(2);
        }
        if (digits.length() != 9) {
            throw LogisticsErrors.unprocessable("COURIER_PARAM_INVALID", "phone must have 9 digits");
        }
        return digits;
    }
}
